package issuno.cli

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** End-to-end CLI tests: real file system and SQLite, fixed clock and actor (SPEC 4.22). */
class CliTest {
    private val fs = FileSystem.SYSTEM
    private val root: Path = (FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "issuno-cli-${Random.nextLong().toULong().toString(36)}").also { fs.createDirectories(it) }
    private var now = Instant.parse("2026-12-13T10:00:00Z")

    class Run(val code: Int, val out: String, val err: String) {
        val json: JsonObject get() = Json.parseToJsonElement(out).jsonObject
    }

    private fun cli(vararg args: String): Run {
        val out = StringBuilder()
        val err = StringBuilder()
        val code = runCli(args.toList(), State(fs, root, clock = { now }, actor = { "agent:test" }), { out.appendLine(it) }, { err.appendLine(it) })
        return Run(code, out.toString().trim(), err.toString().trim())
    }

    private fun id(r: Run): String = r.json["item"]!!.jsonObject["id"]!!.jsonPrimitive.content
    private fun ids(r: Run): List<String> = r.json["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }

    @AfterTest
    fun cleanup() = fs.deleteRecursively(root)

    @Test
    fun fullSliceWithExitCodesAndJson() {
        assertEquals(6, cli("list").code, "not initialized -> precondition")
        assertEquals(0, cli("init").code)
        assertEquals(2, cli("init").code, "already initialized -> nothing to do")
        assertEquals(2, cli("ready").code, "empty ready -> nothing to do")

        val a = id(cli("new", "Design schema", "-p", "P1", "--ac", "Tables listed", "--json"))
        val b = id(cli("new", "Implement API", "--dep", a, "--label", "api", "--json"))
        val c = id(cli("--json", "new", "Write docs", "--dep", "related:$a"))

        val ready = cli("ready", "--json")
        assertEquals(0, ready.code)
        assertEquals("issuno.ready/1", ready.json["schema"]!!.jsonPrimitive.content)
        assertEquals(listOf(a, c), ids(ready), "P1 first, then by creation; related does not block")

        val blocked = cli("blocked", "--json")
        assertEquals(listOf(b), ids(blocked))
        val reason = blocked.json["items"]!!.jsonArray[0].jsonObject["reasons"]!!.jsonArray[0].jsonObject
        assertEquals("DEP_OPEN", reason["code"]!!.jsonPrimitive.content)
        assertTrue(reason["hint"]!!.jsonPrimitive.content.contains("dep rm"))

        val cycle = cli("dep", "add", a, b, "--json")
        assertEquals(3, cycle.code)
        assertEquals("DEP_CYCLE", cycle.json["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)

        assertEquals(0, cli("move", b, "--status", "in_progress").code)
        assertEquals(emptyList(), ids(cli("list", "--ready", "--json")).filter { it == b }, "active is not ready")
        assertEquals(listOf(b), ids(cli("blocked", "--json")), "but still blocked by its dependency")

        now = Instant.parse("2026-12-13T11:00:00Z")
        assertEquals(0, cli("ac", "check", a, "1").code)
        assertEquals(0, cli("note", a, "schema reviewed").code)
        assertEquals(0, cli("comment", a, "LGTM").code)
        val closed = cli("close", a, "--reason", "merged", "--json")
        assertEquals("done", closed.json["item"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        val again = cli("close", a, "--json")
        assertEquals(0, again.code)
        assertEquals("no change", again.json["note"]!!.jsonPrimitive.content)
        assertEquals(2, cli("blocked").code, "closing the blocker releases the dependent")

        assertEquals(0, cli("reopen", a).code)
        assertEquals(listOf(b), ids(cli("blocked", "--json")))

        val shown = cli("show", a, "--json").json["item"]!!.jsonObject
        assertEquals("schema reviewed", shown["sections"]!!.jsonObject["notes"]!!.jsonPrimitive.content.substringAfter("— "))
        assertEquals(true, shown["acceptance"]!!.jsonArray[0].jsonObject["checked"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(listOf(b), (shown["dependents"] as JsonArray).filter { it.jsonObject["type"]!!.jsonPrimitive.content == "blocks" }.map { it.jsonObject["id"]!!.jsonPrimitive.content })

        assertEquals(0, cli("validate").code)
        assertEquals(4, cli("show", "is-nope").code)
        assertEquals(64, cli("frobnicate").code)
        assertEquals(64, cli("new").code, "missing argument -> usage")
        assertEquals(3, cli("new", "x", "--status", "doing").code)
    }

    @Test
    fun emptyNotesAndCommentsAreRefused() {
        cli("init")
        val a = id(cli("new", "Task", "--json"))
        for ((command, code) in listOf("note" to "NOTE_EMPTY", "comment" to "COMMENT_EMPTY")) {
            for (text in listOf("", " \n ")) {
                val r = cli(command, a, text, "--json")
                assertEquals(3, r.code, "$command '$text'")
                assertEquals(code, r.json["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
            }
        }
        val item = cli("show", a, "--json").json["item"]!!.jsonObject
        assertTrue("notes" !in item["sections"]!!.jsonObject, "nothing was written")
    }

    @Test
    fun readyClaimTakesTheBestItemOnce() {
        cli("init")
        assertEquals(2, cli("ready", "--claim").code, "nothing to claim -> nothing to do")
        val a = id(cli("new", "First", "-p", "P1", "--json"))
        val b = id(cli("new", "Second", "--json"))
        val claimed = cli("ready", "--claim", "--json").json["item"]!!.jsonObject
        assertEquals(a, claimed["id"]!!.jsonPrimitive.content)
        assertEquals("in_progress", claimed["status"]!!.jsonPrimitive.content)
        assertEquals("agent:test", claimed["assignees"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(listOf(b), ids(cli("ready", "--json")), "a claimed item is no longer ready")
        val again = cli("ready", "--claim", "--id", a, "--json")
        assertEquals(0, again.code)
        assertEquals("already claimed by agent:test", again.json["note"]!!.jsonPrimitive.content)
        val other = cli("ready", "--claim", "--id", a, "--agent", "agent:other", "--json")
        assertEquals(5, other.code, "someone else's claim is a conflict")
        assertEquals("NOT_READY", other.json["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals(b, cli("ready", "--claim", "--agent", "agent:other", "--json").json["item"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(64, cli("ready", "--agent", "x").code, "--agent needs --claim")
        assertEquals(6, cli("mcp", "--transport", "http").code, "HTTP transport arrives with the web server")
    }

    @Test
    fun repeatedListingIsIdentical() {
        cli("init")
        repeat(12) { cli("new", "item $it", "-p", "P${it % 4}") }
        val first = cli("list", "--json").out
        repeat(3) { assertEquals(first, cli("list", "--json").out) }
        assertEquals(first, cli("list", "--json").out.also { cli("reindex") })
    }

    @Test
    fun errorsAreJsonOnStdoutWithJsonFlag() {
        cli("init")
        val r = cli("show", "missing", "--json")
        assertEquals(4, r.code)
        assertEquals("", r.err)
        assertEquals("issuno.error/1", r.json["schema"]!!.jsonPrimitive.content)
        assertEquals("ITEM_NOT_FOUND", r.json["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        val plain = cli("show", "missing")
        assertEquals("", plain.out, "without --json, errors go to stderr only")
        assertTrue(plain.err.startsWith("error: "))
    }

    @Test
    fun validateExitsInvalidOnBrokenData() {
        cli("init")
        val a = id(cli("new", "A", "--json"))
        val file = fs.list(root / ".issuno" / "items").first { it.name.startsWith(a) }
        fs.copy(file, root / ".issuno" / "items" / "$a - copy.md")
        val v = cli("validate", "--json")
        assertEquals(3, v.code)
        assertEquals("DUPLICATE_ID", v.json["issues"]!!.jsonArray[0].jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals(5, cli("show", a).code, "ambiguous id -> conflict")
    }

    private fun itemBytes(): Map<String, String> = listOf("items", "drafts").flatMap { sub ->
        val d = root / ".issuno" / sub
        if (fs.exists(d)) fs.list(d).filter { it.name.endsWith(".md") }.map { "$sub/${it.name}" to fs.read(it) { readUtf8() } } else emptyList()
    }.toMap()

    /**
     * SPEC 4.21: when the index cannot be opened or rebuilt, read-only commands scan the Markdown files and
     * must answer exactly as with the index; a missing index is never a reason to rewrite or lose items.
     */
    @Test
    fun readsWithoutAUsableIndexMatchTheIndexedResults() {
        cli("init")
        now = Instant.parse("2026-12-13T09:00:00Z")
        val a = id(cli("new", "Design schema", "-p", "P1", "--ac", "Tables listed", "-d", "tables and keys", "--json"))
        val b = id(cli("new", "Implement API", "--dep", a, "-l", "api", "--json"))
        val epic = id(cli("new", "Epic", "-t", "epic", "--json"))
        val child = id(cli("sub", "add", epic, "Part one", "--json"))
        val done = id(cli("new", "Old work", "--json"))
        cli("close", done)
        cli("new", "Later", "-s", "deferred", "--dep", "related:$b")
        cli("comment", a, "first\nsecond line")
        fs.write(root / ".issuno" / "items" / "broken.md") { writeUtf8("no frontmatter") }
        now = Instant.parse("2026-12-13T10:00:00Z")
        val queries = listOf(
            listOf("list", "--json", "--all"), listOf("list", "--json"), listOf("ready", "--json"), listOf("blocked", "--json"),
            listOf("next", "--json"), listOf("validate", "--json"), listOf("list", "--plain", "--all"), listOf("blocked"),
            listOf("show", a, "--json"), listOf("show", child, "--json"), listOf("show", epic), listOf("dep", "tree", b, "--json"),
            listOf("graph", "--format", "mermaid"), listOf("tag", "list", "--json"), listOf("search", "tables", "--json"),
        )
        val indexed = queries.map { cli(*it.toTypedArray()) }
        val files = itemBytes()
        val cache = root / ".issuno" / ".cache"
        val breakages = listOf<Pair<String, () -> Unit>>(
            "index.db is a non-empty directory" to {
                fs.deleteRecursively(cache)
                fs.createDirectories(cache / "index.db" / "x")
            },
            ".cache is a regular file" to {
                fs.deleteRecursively(cache)
                fs.write(cache) { writeUtf8("not a directory") }
            },
        )
        for ((how, breakIndex) in breakages) {
            breakIndex()
            queries.forEachIndexed { i, q ->
                val r = cli(*q.toTypedArray())
                assertEquals(indexed[i].code, r.code, "$how: exit code of $q")
                assertEquals(indexed[i].out, r.out, "$how: output of $q")
            }
            assertEquals(files, itemBytes(), "$how: reads changed no item file")
        }
    }

    /** Writes without an index stay correct; without a lock directory they fail cleanly and change nothing. */
    @Test
    fun writesWithoutAUsableIndexAreCorrectOrRefused() {
        cli("init")
        val a = id(cli("new", "A", "-l", "x", "--json"))
        val cache = root / ".issuno" / ".cache"
        fs.deleteRecursively(cache)
        fs.createDirectories(cache / "index.db" / "x")
        val b = id(cli("new", "B", "--dep", a, "--json"))
        assertEquals(0, cli("edit", a, "--add-label", "y").code)
        assertEquals(listOf(b), ids(cli("blocked", "--json")))
        assertEquals(listOf("x", "y"), cli("show", a, "--json").json["item"]!!.jsonObject["labels"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(2, itemBytes().size)

        val before = itemBytes()
        fs.deleteRecursively(cache)
        fs.write(cache) { writeUtf8("not a directory") }
        val refused = cli("new", "C", "--json")
        assertEquals(6, refused.code, refused.out)
        assertEquals("LOCK_UNAVAILABLE", refused.json["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals(6, cli("edit", a, "--add-label", "z").code)
        assertEquals(before, itemBytes(), "a refused write leaves every item as it was")
    }

    @Test
    fun timingsGoToStderrAndLeaveStdoutUnchanged() {
        cli("init")
        val a = id(cli("new", "A", "--json"))
        cli("new", "B", "--dep", a)
        for (args in listOf(listOf("list", "--json"), listOf("ready"), listOf("show", a, "--json"))) {
            val plain = cli(*args.toTypedArray())
            val timed = cli(*(args + "--timings").toTypedArray())
            assertEquals(plain.code, timed.code)
            assertEquals(plain.out, timed.out, "stdout of $args")
            val line = timed.err.lines().single { it.startsWith("timings: ") }
            for (phase in listOf("scan ", "index ", "query ", "render ", "output ", "total ")) assertTrue(phase in line, "$phase in $line")
        }
    }

    @Test
    fun globalFlagsMayFollowTheSubcommand() {
        assertEquals(listOf("--json", "--root", "x", "list", "--", "--json"), hoistGlobalFlags(listOf("list", "--json", "--root", "x", "--", "--json")))
    }

    @Test
    fun negativeReadyLimitIsAnInvalidArgument() {
        cli("init")
        cli("new", "A")
        val r = cli("ready", "-n", "-1", "--json")
        assertEquals(3, r.code)
        assertEquals("LIMIT_INVALID", r.json["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals(0, cli("ready", "-n", "1").code)
    }

    @Test
    fun setAndAppendTogetherAreRejected() {
        cli("init")
        val a = id(cli("new", "A", "--json"))
        val r = cli("edit", a, "--section", "plan", "--set", "x", "--append", "y", "--json")
        assertEquals(3, r.code)
        assertEquals("SECTION_TEXT_CONFLICT", r.json["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals(0, cli("edit", a, "--section", "plan", "--append", "y").code)
    }

    @Test
    fun mcpRefusesToStartWithAMisspelledDenyList() {
        cli("init")
        val config = root / ".issuno" / "config.yml"
        val text = fs.read(config) { readUtf8() }
        fs.write(config) { writeUtf8(text + "mcp:\n  deny: [item_updat]\n") }
        assertEquals(3, cli("mcp").code)
    }

    @Test
    fun setOrAppendWithoutSectionIsRejected() {
        cli("init")
        val a = id(cli("new", "A", "--json"))
        assertEquals(3, cli("edit", a, "--set", "x").code)
        assertEquals(3, cli("edit", a, "--append", "x").code)
    }

    @Test
    fun sectionTextKeepsInlineMarkersAndRefusesMarkerLines() {
        cli("init")
        val a = id(cli("new", "A", "--json"))
        val text = "hello <!-- /issuno:description --> world"
        assertEquals(0, cli("edit", a, "--section", "description", "--set", text).code)
        val item = cli("show", a, "--json").json["item"]!!.jsonObject
        val shown = item["sections"]!!.jsonObject["description"]!!.jsonPrimitive.content
        assertEquals("hello <!-- /issuno:description --> world", shown)
        val marker = cli("edit", a, "--section", "notes", "--set", "x\n<!-- /issuno:notes -->\ny")
        assertEquals(3, marker.code)
    }
}
