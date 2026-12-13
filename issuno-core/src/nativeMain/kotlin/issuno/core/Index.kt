package issuno.core

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import okio.ByteString.Companion.toByteString
import okio.ByteString
import okio.FileNotFoundException
import okio.FileSystem
import okio.IOException

/** A listed item file disappeared before it could be read: the listing is stale and should be taken again. */
class Vanished(path: String) : RuntimeException("$path vanished while reading")

/** One item file as found on disk, before or after parsing. */
class Scanned(val path: String, val summary: Summary?, val error: ParseError?, val body: String)

/**
 * The disposable SQLite index (SPEC 4.5): rows derived from item files, refreshed incrementally by
 * modification time, size and content hash. It stores nothing unique; deleting it loses nothing.
 */
class Index private constructor(private val db: Sqlite) : AutoCloseable {

    /**
     * Brings the index in line with [files] (keyed by path relative to `.issuno/`) and returns every row.
     * A listed file that is gone when it is read (renamed or deleted by a concurrent writer) throws
     * [Vanished], unless [skipVanished], which treats it as deleted.
     */
    fun sync(fs: FileSystem, files: Map<String, ItemFile>, wallMillis: Long, skipVanished: Boolean = false): List<Scanned> = db.transaction {
        val known = db.query("SELECT path, mtime, size, indexed_at, hash FROM files") {
            it.str(0)!! to FileRow(it.long(1), it.long(2), it.long(3), it.str(4)!!)
        }.toMap()
        for ((rel, f) in files) {
            val mtime = f.mtimeMillis
            val size = f.size
            val row = known[rel]
            // Trust the row only when the file was not modified within the racy window of the last indexing.
            if (row != null && row.mtime == mtime && row.size == size && mtime < row.indexedAt - RACY_MS) continue
            val bytes = readOrNull(fs, f, skipVanished) ?: run {
                remove(rel)
                continue
            }
            val hash = bytes.sha256().hex()
            if (row != null && row.hash == hash) {
                db.update("UPDATE files SET mtime=?, size=?, indexed_at=? WHERE path=?", mtime, size, wallMillis, rel)
                continue
            }
            put(scan(rel, bytes.utf8()), mtime, size, wallMillis, hash)
        }
        for (gone in known.keys - files.keys) remove(gone)
        rows()
    }

    fun put(s: Scanned, mtime: Long, size: Long, wallMillis: Long, hash: String) {
        remove(s.path)
        db.update(
            "INSERT INTO files(path, mtime, size, indexed_at, hash, error_code, error) VALUES (?,?,?,?,?,?,?)",
            s.path, mtime, size, wallMillis, hash, s.error?.code, s.error?.message,
        )
        val x = s.summary ?: return
        val rowid = db.query("SELECT rowid FROM files WHERE path=?", s.path) { it.long(0) }.single()
        db.update(
            "INSERT INTO items(path, id, title, type, status, priority, tag, parent, labels, assignees, deps, defer_until, lease_until, created, updated, draft) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            x.path, x.id, x.title, x.type, x.status, x.priority, x.tag, x.parent, enc(x.labels), enc(x.assignees),
            enc(x.deps.map { "${it.type}\u0000${it.id}" }), x.deferUntil, x.leaseUntil, x.created, x.updated, x.draft,
        )
        // The FTS row shares the rowid of its files row: FTS5 finds rows quickly only by rowid, and deleting
        // by an UNINDEXED column scans the whole table on every change (quadratic on a cold reindex).
        db.update("INSERT INTO fts(rowid, title, body) VALUES (?,?,?)", rowid, x.title, s.body)
    }

    fun remove(path: String) {
        val rowid = db.query("SELECT rowid FROM files WHERE path=?", path) { it.long(0) }.singleOrNull() ?: return
        db.update("DELETE FROM fts WHERE rowid=?", rowid)
        db.update("DELETE FROM items WHERE path=?", path)
        db.update("DELETE FROM files WHERE rowid=?", rowid)
    }

    private fun rows(): List<Scanned> {
        val errors = db.query("SELECT path, error_code, error FROM files WHERE error IS NOT NULL ORDER BY path") {
            Scanned(it.str(0)!!, null, ParseError(it.str(0)!!, it.str(1) ?: "PARSE_ERROR", it.str(2)!!), "")
        }
        val items = db.query("SELECT path, id, title, type, status, priority, tag, parent, labels, assignees, deps, defer_until, lease_until, created, updated, draft FROM items ORDER BY path") { r ->
            val s = Summary(
                path = r.str(0)!!, id = r.str(1)!!, title = r.str(2) ?: "", type = r.str(3) ?: "task",
                status = r.str(4) ?: "", priority = r.str(5) ?: "P2", tag = r.str(6), parent = r.str(7),
                labels = dec(r.str(8)), assignees = dec(r.str(9)),
                deps = dec(r.str(10)).map { Dep(it.substringBefore('\u0000'), it.substringAfter('\u0000')) },
                deferUntil = r.str(11), leaseUntil = r.str(12), created = r.str(13), updated = r.str(14), draft = r.long(15) != 0L,
            )
            Scanned(s.path, s, null, "")
        }
        return items + errors
    }

    /** Full-text search (FTS5). Each word is quoted so user input cannot use FTS query syntax. */
    fun search(text: String): List<String> {
        val q = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") { "\"" + it.replace("\"", "\"\"") + "\"" }
        if (q.isEmpty()) return emptyList()
        return db.query("SELECT files.path FROM fts JOIN files ON files.rowid = fts.rowid WHERE fts MATCH ? ORDER BY fts.rank, files.path", q) { it.str(0)!! }
    }

    override fun close() = db.close()

    private class FileRow(val mtime: Long, val size: Long, val indexedAt: Long, val hash: String)

    companion object {
        /** Bumped whenever the table layout changes; the index is rebuilt, never migrated (SPEC 4.18). */
        const val SCHEMA = "4"
        private const val RACY_MS = 2000L
        private val listSer = ListSerializer(String.serializer())

        private fun enc(l: List<String>) = JsonOut.json.encodeToString(listSer, l)
        private fun dec(s: String?) = if (s.isNullOrEmpty()) emptyList() else JsonOut.json.decodeFromString(listSer, s)

        fun scan(rel: String, text: String): Scanned {
            val draft = rel.startsWith("drafts/")
            return try {
                val doc = ItemFormat.parse(text)
                Scanned(rel, doc.summary(rel, draft), null, doc.bodyText())
            } catch (e: IssunoException) {
                Scanned(rel, null, ParseError(rel, e.code, "$rel: ${e.message}"), "")
            }
        }

        /** Opens (creating or rebuilding as needed) the index at [path]; ":memory:" for an in-memory one. */
        fun open(path: String, deleteFile: (() -> Unit)?): Index {
            fun attempt(): Index {
                val db = Sqlite(path)
                try {
                    db.exec("PRAGMA journal_mode=WAL")
                    db.exec("CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
                    val v = db.query("SELECT v FROM meta WHERE k='schema'") { it.str(0) }.firstOrNull()
                    if (v != SCHEMA) {
                        db.exec("DROP TABLE IF EXISTS files; DROP TABLE IF EXISTS items; DROP TABLE IF EXISTS fts")
                        db.exec(
                            """
                            CREATE TABLE files(rowid INTEGER PRIMARY KEY, path TEXT NOT NULL UNIQUE, mtime INTEGER, size INTEGER, indexed_at INTEGER, hash TEXT, error_code TEXT, error TEXT);
                            CREATE TABLE items(path TEXT PRIMARY KEY, id TEXT NOT NULL, title TEXT, type TEXT, status TEXT, priority TEXT, tag TEXT, parent TEXT, labels TEXT, assignees TEXT, deps TEXT, defer_until TEXT, lease_until TEXT, created TEXT, updated TEXT, draft INTEGER);
                            CREATE INDEX items_id ON items(id);
                            CREATE VIRTUAL TABLE fts USING fts5(title, body);
                            INSERT OR REPLACE INTO meta(k, v) VALUES ('schema', '$SCHEMA');
                            """.trimIndent(),
                        )
                    }
                    return Index(db)
                } catch (e: Throwable) {
                    db.close()
                    throw e
                }
            }
            return try {
                attempt()
            } catch (e: SqliteException) {
                // Corrupt or foreign file: it is disposable, so rebuild it once.
                deleteFile ?: throw e
                deleteFile()
                attempt()
            }
        }

        internal fun sha(bytes: ByteArray) = bytes.toByteString().sha256().hex()

        /** Content of [f], or null if it vanished since it was listed and [skipVanished]; else throws [Vanished]. */
        fun readOrNull(fs: FileSystem, f: ItemFile, skipVanished: Boolean): ByteString? = try {
            fs.read(f.path) { readByteString() }
        } catch (e: FileNotFoundException) {
            if (skipVanished) null else throw Vanished(f.path.toString())
        } catch (e: IOException) {
            // Windows reports a file another process is renaming or deleting as access denied, not as
            // missing. Retry with a fresh listing; on the last attempt drop it only if it is really gone.
            if (!skipVanished) throw Vanished(f.path.toString())
            if (runCatching { fs.exists(f.path) }.getOrDefault(true)) throw e
            null
        }
    }
}
