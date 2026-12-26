package issuno.core

import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Sink
import okio.Source
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

internal fun tempDir(): Path {
    val p = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "issuno-test-${Random.nextLong().toULong().toString(36)}"
    FileSystem.SYSTEM.createDirectories(p)
    return p
}

class WorkspaceTest {
    private val fs = FileSystem.SYSTEM
    private val dirs = mutableListOf<Path>()
    private val opened = mutableListOf<Workspace>()
    private var clock = Instant.parse("2026-12-13T10:00:00Z")

    private fun ws(root: Path = tempDir().also { dirs += it }, init: Boolean = true, mode: IdMode = IdMode.HASH): Workspace {
        val w = Workspace(fs, root, clock = { clock }, actorProvider = { "alice" }).also { opened += it }
        if (init) w.init("demo", "is", mode)
        return w
    }

    @AfterTest
    fun cleanup() {
        // Windows refuses to delete a directory while the SQLite index inside it is still open.
        opened.forEach { it.close() }
        dirs.forEach { fs.deleteRecursively(it) }
    }

    @Test
    fun verticalSliceThroughTheApi() {
        val w = ws()
        val a = w.create(NewItem("Design schema", priority = "P1", acceptance = listOf("Tables listed"))).summary
        val b = w.create(NewItem("Implement API", deps = listOf(Dep("blocks", a.id)))).summary
        var g = w.graph()
        assertEquals(listOf(a.id), g.ready().map { it.id })
        assertEquals(listOf(b.id), g.blocked().map { it.id })
        assertEquals("DEP_CYCLE", assertFailsWith<IssunoException> { w.depAdd(a.id, b.id, "blocks") }.code)

        clock = Instant.parse("2026-12-13T11:00:00Z")
        w.acSet(a.id, listOf(1), "check")
        w.close(a.id, "merged")
        g = w.graph()
        assertEquals(listOf(b.id), g.ready().map { it.id }, "closing the blocker makes the dependent ready")
        assertEquals("no change", w.close(a.id, null).note, "close is idempotent")

        w.reopen(a.id)
        g = w.graph()
        assertEquals(listOf(b.id), g.blocked().map { it.id })
        val doc = w.load(g.one(a.id)!!)
        assertEquals(null, doc.str("close_reason"))
        assertEquals("2026-12-13T11:00:00Z", (doc.fields["field_updated_at"] as YMap).entries["status"]?.scalarText)
    }

    @Test
    fun aReplacedItemDirectoryIsAnErrorNotAnEmptyWorkspace() {
        val w = ws()
        val id = w.create(NewItem("Still present")).summary.id
        assertTrue(w.graph().one(id) != null)
        val items = w.dir / "items"
        val moved = w.dir / "items-saved"
        fs.atomicMove(items, moved)
        fs.write(items) { writeUtf8("not a directory") }
        val failure = assertFailsWith<IssunoException> { w.graph() }
        assertEquals("ITEM_SCAN_FAILED", failure.code)
        fs.delete(items)
        fs.atomicMove(moved, items)
        assertTrue(w.graph().one(id) != null)
    }

    @Test
    fun unchangedEditsDoNotRewriteTheFile() {
        val w = ws()
        val a = w.create(NewItem("Stable", labels = listOf("b", "a"))).summary
        val file = w.dir / a.path
        val before = fs.read(file) { readUtf8() }
        clock = Instant.parse("2026-12-14T00:00:00Z")
        assertEquals("no change", w.edit(a.id, title = "Stable", addLabels = listOf("a")).note)
        assertEquals(before, fs.read(file) { readUtf8() })
        assertTrue(before.contains("labels: [a, b]"))
    }

    @Test
    fun titleChangeRenamesTheFileButKeepsTheId() {
        val w = ws()
        val a = w.create(NewItem("Old title")).summary
        val c = w.edit(a.id, title = "New: title")
        assertEquals(a.id, c.summary.id)
        assertEquals("items/${a.id} - New title.md", c.summary.path)
        assertFalse(fs.exists(w.dir / a.path))
    }

    @Test
    fun titleChangeOnlyInCaseKeepsTheFile() {
        // On case-insensitive file systems (macOS, Windows) the old and new names are the same file.
        val w = ws()
        val a = w.create(NewItem("fix the parser")).summary
        val c = w.edit(a.id, title = "Fix the parser")
        assertEquals("items/${a.id} - Fix the parser.md", c.summary.path)
        assertTrue(fs.exists(w.dir / c.summary.path))
        val names = fs.list(w.dir / "items").map { it.name }.filter { it.endsWith(".md") }
        assertEquals(listOf("${a.id} - Fix the parser.md"), names)
        assertEquals("Fix the parser", w.graph().one(a.id)!!.title)
    }

    @Test
    fun indexPicksUpExternalEditsAndSurvivesCorruption() {
        val w = ws()
        val a = w.create(NewItem("Original")).summary
        w.graph()
        val file = w.dir / a.path
        // Same size, same second: only the content hash can tell.
        val edited = fs.read(file) { readUtf8() }.replace("title: Original", "title: Modified")
        fs.write(file) { writeUtf8(edited) }
        assertEquals("Modified", w.graph().one(a.id)!!.title)
        w.close()

        fs.write(w.dir / ".cache" / "index.db") { writeUtf8("this is not a database") }
        val w2 = ws(w.root, init = false)
        assertEquals("Modified", w2.graph().one(a.id)!!.title, "a corrupt index is rebuilt from the files")
        w2.close()
    }

    @Test
    fun interruptedWritesLeaveTheOldFileIntact() {
        val w = ws()
        val a = w.create(NewItem("Kept")).summary
        val file = w.dir / a.path
        val before = fs.read(file) { readUtf8() }
        // A crash after writing the temporary file but before the rename leaves a stray .tmp file.
        fs.write(w.dir / "items" / ".${file.name}.123.tmp") { writeUtf8("---\nid: is-partial") }
        val g = w.graph()
        assertEquals(listOf(a.id), g.items.map { it.id })
        assertTrue(g.validate().none { it.severity == "error" })
        assertEquals(before, fs.read(file) { readUtf8() })
        // A file written without an index update (crash between the two) is seen on the next read.
        val other = w.dir / "items" / "is-zz9 - Written by hand.md"
        fs.write(other) { writeUtf8("---\nid: is-zz9\ntitle: Written by hand\ntype: task\nstatus: backlog\npriority: P2\n---\n") }
        assertEquals(setOf(a.id, "is-zz9"), w.graph().items.map { it.id }.toSet())
    }

    /** A writer renames a file after a reader listed it: the reader lists again instead of failing. */
    @Test
    fun aFileRenamedWhileReadingIsFoundUnderItsNewName() {
        val w = ws()
        val a = w.create(NewItem("Before")).summary
        w.create(NewItem("Other"))
        w.close()
        val old = w.dir / a.path
        val new = w.dir / "items" / "${a.id} - After.md"
        val racing = object : ForwardingFileSystem(fs) {
            var armed = true
            override fun source(file: Path): Source {
                if (armed && file == old) {
                    armed = false
                    delegate.atomicMove(old, new)
                }
                return super.source(file)
            }
        }
        fs.deleteRecursively(w.dir / ".cache")
        val r = Workspace(racing, w.root, clock = { clock }, actorProvider = { "alice" }).also { opened += it }
        val g = r.graph()
        assertFalse(racing.armed, "the rename happened during the read")
        assertEquals(2, g.items.size)
        assertEquals("items/${a.id} - After.md", g.one(a.id)!!.path)
    }

    @Test
    fun duplicateIdsAreAmbiguousAndReported() {
        val w = ws()
        val a = w.create(NewItem("Original")).summary
        fs.copy(w.dir / a.path, w.dir / "items" / "${a.id} - Copy.md")
        val e = assertFailsWith<IssunoException> { w.resolve(a.id) }
        assertEquals(Exit.CONFLICT, e.exit)
        assertEquals("ID_AMBIGUOUS", e.code)
        assertTrue(w.graph().validate().any { it.code == "DUPLICATE_ID" })
    }

    @Test
    fun malformedFilesAreReportedNotFatal() {
        val w = ws()
        w.create(NewItem("Good"))
        fs.write(w.dir / "items" / "broken.md") { writeUtf8("no frontmatter here") }
        val g = w.graph()
        assertEquals(1, g.items.size)
        assertEquals("FRONTMATTER_MISSING", g.validate().single { it.severity == "error" }.code)
    }

    @Test
    fun parentClosesOnlyAfterItsChildren() {
        val w = ws()
        val epic = w.create(NewItem("Epic", type = "epic")).summary
        val sub = w.create(NewItem("Part", parent = epic.id, subtask = true)).summary
        assertEquals("${epic.id}.1", sub.id)
        assertEquals("OPEN_CHILDREN", assertFailsWith<IssunoException> { w.close(epic.id, null) }.code)
        w.close(sub.id, null)
        w.close(epic.id, null)
        assertEquals(Category.DONE, w.config.category(w.graph().one(epic.id)!!.status))
    }

    @Test
    fun acceptanceNumbersAreStable() {
        val w = ws()
        val a = w.create(NewItem("AC", acceptance = listOf("one", "two", "three"))).summary
        w.acSet(a.id, listOf(2), "rm")
        w.acAdd(a.id, "four")
        val ac = w.load(w.graph().one(a.id)!!).acceptance()
        assertEquals(listOf(1, 3, 4), ac.map { it.number })
        assertEquals("AC_NOT_FOUND", assertFailsWith<IssunoException> { w.acSet(a.id, listOf(2), "check") }.code)
    }

    @Test
    fun counterModeIssuesSequentialIds() {
        val w = ws(mode = IdMode.COUNTER)
        assertEquals(listOf("is-1", "is-2", "is-3"), (1..3).map { w.create(NewItem("n$it")).summary.id })
        assertFalse(fs.exists(w.dir / ".cache" / "locks" / "id.lock"), "the lock is released")
    }

    @Test
    fun exclusiveLockIsPresenceOnlyAndDoesNotOverwriteAnExistingLock() {
        val w = ws()
        val lock = w.dir / ".cache" / "locks" / "id.lock"
        fs.createDirectories(lock.parent!!)
        assertTrue(tryCreateLock(fs, lock))
        assertEquals(0L, fs.metadata(lock).size)
        assertFalse(tryCreateLock(fs, lock))
        assertEquals(0L, fs.metadata(lock).size)
        fs.delete(lock)
        assertTrue(tryCreateLock(fs, lock))
    }

    @Test
    fun lockCreationIoFailureIsNotReportedAsContention() {
        val w = ws()
        val lock = w.dir / ".cache" / "locks" / "id.lock"
        val denied = object : ForwardingFileSystem(fs) {
            override fun sink(file: Path, mustCreate: Boolean): Sink {
                if (file == lock) throw IOException("injected creation failure")
                return super.sink(file, mustCreate)
            }
        }
        val other = Workspace(denied, w.root, clock = { clock }, actorProvider = { "alice" }).also { opened += it }
        val failure = assertFailsWith<IssunoException> { other.create(NewItem("Must not be created")) }
        assertEquals("LOCK_UNAVAILABLE", failure.code)
        assertEquals(Exit.PRECONDITION, failure.exit)
        assertFalse(fs.exists(lock))
        assertTrue(w.graph().items.isEmpty())
    }

    @Test
    fun createKeepsIdLockThroughPublicationAndReleasesItOnFailure() {
        val w = ws(mode = IdMode.COUNTER)
        val lock = w.dir / ".cache" / "locks" / "id.lock"
        val observed = mutableListOf<Boolean>()
        val other = Workspace(fs, w.root, clock = {
            observed += fs.exists(lock)
            clock
        }).also { opened += it }

        val item = other.create(NewItem("Published")).summary
        assertEquals("is-1", item.id)
        assertTrue(observed.isNotEmpty() && observed.all { it }, "all reads while creating run under the lock")
        assertFalse(fs.exists(lock))
        assertFailsWith<IssunoException> { other.create(NewItem("")) }
        assertFalse(fs.exists(lock), "invalid input also releases the lock")
    }

    @Test
    fun editRejectsAnExistingCycleInTheProposedParentChain() {
        val w = ws()
        val a = w.create(NewItem("A")).summary
        val b = w.create(NewItem("B", parent = a.id)).summary
        val child = w.create(NewItem("Child")).summary
        // Simulate a cycle imported from another worktree.
        val doc = w.load(a)
        doc.setStr("parent", b.id)
        w.atomicWrite(w.dir / a.path, ItemFormat.write(doc))

        val error = assertFailsWith<IssunoException> { w.edit(child.id, parent = a.id) }
        assertEquals("PARENT_CYCLE", error.code)
        assertEquals(null, w.load(child).str("parent"))
    }

    @Test
    fun orderingIsIdenticalAcrossRuns() {
        val w = ws()
        repeat(15) { w.create(NewItem("item $it", priority = PRIORITIES[it % 3])) }
        val first = w.graph().ready().map { it.id }
        w.close()
        val again = ws(w.root, init = false)
        assertEquals(first, again.graph().ready().map { it.id })
        again.close()
    }

    @Test
    fun searchUsesTheFullTextIndex() {
        val w = ws()
        val a = w.create(NewItem("Login form", description = "Handles password reset")).summary
        w.create(NewItem("Unrelated"))
        assertEquals(listOf(a.id), w.search("password").second.map { it.id })
        // FTS query syntax in user input is treated as words, never as operators.
        assertEquals(emptyList(), w.search("\"password\" OR nothing*").second.map { it.id })
    }

    @Test
    fun fullTextIndexFollowsEditsRenamesAndDeletions() {
        val w = ws()
        val a = w.create(NewItem("Login form", description = "Handles password reset")).summary
        val b = w.create(NewItem("Signup form", description = "Collects a password too")).summary
        assertEquals(setOf(a.id, b.id), w.search("password").second.map { it.id }.toSet())
        // A title change renames the file: the row of the old path must not linger in the index.
        w.edit(a.id, title = "Sign-in page", section = "description", setText = "Handles magic links")
        assertEquals(listOf(b.id), w.search("password").second.map { it.id })
        assertEquals(listOf(a.id), w.search("magic").second.map { it.id })
        assertEquals(emptyList(), w.search("login").second.map { it.id })
        fs.delete(w.dir / w.graph().one(b.id)!!.path)
        assertEquals(emptyList(), w.search("password").second.map { it.id })
        w.close()
        assertEquals(listOf(a.id), ws(w.root, init = false).search("magic").second.map { it.id }, "the index on disk agrees")
    }

    @Test
    fun uninitializedAndNewerSchemaAreRefused() {
        val w = ws(init = false)
        assertEquals("NOT_INITIALIZED", assertFailsWith<IssunoException> { w.graph() }.code)
        val v = ws()
        val cfg = v.dir / "config.yml"
        val newer = fs.read(cfg) { readUtf8() }.replace("schema_version: 1", "schema_version: 99")
        fs.write(cfg) { writeUtf8(newer) }
        val v2 = ws(v.root, init = false)
        assertEquals(Exit.PRECONDITION, assertFailsWith<IssunoException> { v2.graph() }.exit)
    }

    @Test
    fun unknownReferencesAreRejectedOnCreate() {
        val w = ws()
        assertEquals("ITEM_NOT_FOUND", assertFailsWith<IssunoException> { w.create(NewItem("x", deps = listOf(Dep("blocks", "is-nope")))) }.code)
        assertEquals("STATUS_INVALID", assertFailsWith<IssunoException> { w.create(NewItem("x", status = "doing")) }.code)
        assertNotEquals(0, w.create(NewItem("ok")).summary.id.length)
    }
}
