package issuno.core

import issuno.sqlite.sqlite3
import issuno.sqlite.sqlite3_bind_int64
import issuno.sqlite.sqlite3_bind_null
import issuno.sqlite.sqlite3_bind_text
import issuno.sqlite.sqlite3_busy_timeout
import issuno.sqlite.sqlite3_close_v2
import issuno.sqlite.sqlite3_column_count
import issuno.sqlite.sqlite3_column_int64
import issuno.sqlite.sqlite3_column_text
import issuno.sqlite.sqlite3_column_type
import issuno.sqlite.sqlite3_errmsg
import issuno.sqlite.sqlite3_exec
import issuno.sqlite.sqlite3_finalize
import issuno.sqlite.sqlite3_libversion
import issuno.sqlite.sqlite3_open_v2
import issuno.sqlite.sqlite3_prepare_v2
import issuno.sqlite.sqlite3_step
import cnames.structs.sqlite3_stmt
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value

class SqliteException(message: String) : RuntimeException(message)

/** Minimal binding over the bundled SQLite amalgamation. Not thread-safe; one per process use. */
@OptIn(ExperimentalForeignApi::class)
class Sqlite(path: String) : AutoCloseable {
    private val db: CPointer<sqlite3>

    init {
        db = memScoped {
            val pp = alloc<CPointerVar<sqlite3>>()
            val rc = sqlite3_open_v2(path, pp.ptr, OPEN_READWRITE or OPEN_CREATE, null)
            val handle = pp.value
            if (rc != OK || handle == null) {
                val msg = handle?.let { sqlite3_errmsg(it)?.toKString() } ?: "cannot open"
                handle?.let { sqlite3_close_v2(it) }
                throw SqliteException("open $path: $msg")
            }
            handle
        }
        sqlite3_busy_timeout(db, 5000)
    }

    fun exec(sql: String) {
        val rc = sqlite3_exec(db, sql, null, null, null)
        if (rc != OK) throw SqliteException("$sql: ${sqlite3_errmsg(db)?.toKString()}")
    }

    fun update(sql: String, vararg args: Any?) {
        withStmt(sql, args) { st -> step(st) }
    }

    fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> = withStmt(sql, args) { st ->
        val out = mutableListOf<T>()
        val row = Row(st)
        while (step(st)) out += map(row)
        out
    }

    inline fun <T> transaction(block: () -> T): T {
        exec("BEGIN IMMEDIATE")
        try {
            val r = block()
            exec("COMMIT")
            return r
        } catch (e: Throwable) {
            runCatching { exec("ROLLBACK") }
            throw e
        }
    }

    private fun <T> withStmt(sql: String, args: Array<out Any?>, block: (CPointer<sqlite3_stmt>) -> T): T {
        val st = memScoped {
            val pp = alloc<CPointerVar<sqlite3_stmt>>()
            val rc = sqlite3_prepare_v2(db, sql, -1, pp.ptr, null)
            if (rc != OK) throw SqliteException("prepare: ${sqlite3_errmsg(db)?.toKString()}")
            pp.value ?: throw SqliteException("prepare: empty statement")
        }
        try {
            args.forEachIndexed { i, a ->
                val rc = when (a) {
                    null -> sqlite3_bind_null(st, i + 1)
                    is String -> sqlite3_bind_text(st, i + 1, a, -1, TRANSIENT)
                    is Long -> sqlite3_bind_int64(st, i + 1, a)
                    is Int -> sqlite3_bind_int64(st, i + 1, a.toLong())
                    is Boolean -> sqlite3_bind_int64(st, i + 1, if (a) 1 else 0)
                    else -> throw IllegalArgumentException("unsupported bind type ${a::class}")
                }
                if (rc != OK) throw SqliteException("bind: ${sqlite3_errmsg(db)?.toKString()}")
            }
            return block(st)
        } finally {
            sqlite3_finalize(st)
        }
    }

    private fun step(st: CPointer<sqlite3_stmt>): Boolean = when (val rc = sqlite3_step(st)) {
        ROW -> true
        DONE -> false
        else -> throw SqliteException("step ($rc): ${sqlite3_errmsg(db)?.toKString()}")
    }

    class Row internal constructor(private val st: CPointer<sqlite3_stmt>) {
        val size: Int get() = sqlite3_column_count(st)
        fun isNull(i: Int): Boolean = sqlite3_column_type(st, i) == NULL_TYPE
        fun long(i: Int): Long = sqlite3_column_int64(st, i)
        fun str(i: Int): String? = if (isNull(i)) null else sqlite3_column_text(st, i)?.reinterpret<ByteVar>()?.toKString()
    }

    override fun close() {
        sqlite3_close_v2(db)
    }

    companion object {
        private const val OK = 0
        private const val ROW = 100
        private const val DONE = 101
        private const val NULL_TYPE = 5
        private const val OPEN_READWRITE = 0x2
        private const val OPEN_CREATE = 0x4
        private val TRANSIENT = (-1L).toCPointer<CFunction<(COpaquePointer?) -> Unit>>()

        val version: String get() = sqlite3_libversion()?.toKString() ?: "?"
    }
}
