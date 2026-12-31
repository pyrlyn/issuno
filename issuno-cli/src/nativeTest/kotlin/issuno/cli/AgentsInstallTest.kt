package issuno.cli

import issuno.core.IssunoException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.decodeHex
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `agents install` against real files: what it shows, what it writes and what it leaves alone. */
class AgentsInstallTest {
    private val fs = FileSystem.SYSTEM
    private val tmp: Path = (FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "issuno-agents-${Random.nextLong().toULong().toString(36)}")
    private val root = tmp / "project"

    private fun cli(vararg args: String): Pair<Int, String> {
        val out = StringBuilder()
        val code = runCli(args.toList(), State(fs, root, actor = { "agent:test" }), { out.appendLine(it) }, { out.appendLine(it) })
        return code to out.toString().trim()
    }

    private fun json(vararg args: String): Pair<Int, JsonObject> = cli(*args, "--json").let { (code, out) -> code to Json.parseToJsonElement(out).jsonObject }
    private fun actions(doc: JsonObject) = doc["files"]!!.jsonArray.associate { it.jsonObject["path"]!!.jsonPrimitive.content to it.jsonObject["action"]!!.jsonPrimitive.content }
    private fun errorCode(doc: JsonObject) = doc["error"]!!.jsonObject["code"]!!.jsonPrimitive.content
    private fun read(name: String) = fs.read(root / name) { readUtf8() }
    private fun write(name: String, text: String) {
        fs.createDirectories((root / name).parent!!)
        fs.write(root / name) { writeUtf8(text) }
    }

    @BeforeTest
    fun setUp() {
        fs.createDirectories(root)
        assertEquals(0, cli("init").first)
    }

    @AfterTest
    fun cleanup() = fs.deleteRecursively(tmp)

    @Test
    fun previewShowsEveryFileAndWritesNothing() {
        val before = fs.listRecursively(root).toSet()
        val (code, text) = cli("agents", "install")
        assertEquals(0, code)
        for (path in listOf("CLAUDE.md", ".mcp.json", "AGENTS.md", ".codex/config.toml")) assertTrue("create $path" in text.lines(), text)
        assertTrue("+ [mcp_servers.issuno]" in text.lines(), text)
        assertTrue("--yes" in text.lines().last(), "says how to write")
        val (_, doc) = json("agents", "install")
        assertEquals("false", doc["applied"]!!.jsonPrimitive.content)
        assertEquals(before, fs.listRecursively(root).toSet(), "a preview writes nothing")
    }

    @Test
    fun writesBothAgentsAndThenHasNothingToDo() {
        val (code, doc) = json("agents", "install", "--yes")
        assertEquals(0, code)
        assertEquals("true", doc["applied"]!!.jsonPrimitive.content)
        val server = Json.parseToJsonElement(read(".mcp.json")).jsonObject["mcpServers"]!!.jsonObject["issuno"]!!
        assertEquals(Json.parseToJsonElement("""{"command":"issuno","args":["mcp"]}"""), server)
        assertEquals("[mcp_servers.issuno]\ncommand = \"issuno\"\nargs = [\"mcp\"]\n", read(".codex/config.toml"))
        for (name in listOf("CLAUDE.md", "AGENTS.md")) assertEquals(AgentsInstall.BLOCK + "\n", read(name))

        val (again, second) = json("agents", "install", "--yes")
        assertEquals(2, again, "nothing to do")
        assertEquals(setOf("unchanged", "kept"), actions(second).values.toSet())
        assertEquals("false", second["applied"]!!.jsonPrimitive.content)
    }

    @Test
    fun onlyTheNamedAgentIsConnected() {
        val (_, doc) = json("agents", "install", "codex", "--yes")
        assertEquals(setOf("AGENTS.md", ".codex/config.toml"), actions(doc).keys)
        assertFalse(fs.exists(root / "CLAUDE.md"))
        assertFalse(fs.exists(root / ".mcp.json"))
        assertEquals(64, cli("agents", "install", "nobody").first)
    }

    @Test
    fun theUsersOwnContentSurvives() {
        write("CLAUDE.md", "# Mine\r\n\r\nKeep this.")
        write("AGENTS.md", "above\n\n${AgentsInstall.BEGIN}\nold text\n${AgentsInstall.END}\nbelow\n")
        write(".mcp.json", """{"other": 1, "mcpServers": {"db": {"command": "db", "env": {"N": 1.5}}}}""")
        write(".codex/config.toml", "model = \"m\"\n\n[mcp_servers.db]\ncommand = \"db\"\n")
        val (_, preview) = json("agents", "install")
        val agentsMd = preview["files"]!!.jsonArray.map { it.jsonObject }.single { it["path"]!!.jsonPrimitive.content == "AGENTS.md" }
        assertEquals(listOf("old text"), agentsMd["removed"]!!.jsonArray.map { it.jsonPrimitive.content }, "only the changed lines are shown")

        assertEquals(0, cli("agents", "install", "--yes").first)
        assertEquals("# Mine\r\n\r\nKeep this.\r\n\r\n" + AgentsInstall.BLOCK.replace("\n", "\r\n") + "\r\n", read("CLAUDE.md"))
        assertEquals("above\n\n${AgentsInstall.BLOCK}\nbelow\n", read("AGENTS.md"))
        val mcp = Json.parseToJsonElement(read(".mcp.json")).jsonObject
        assertEquals(listOf("other", "mcpServers"), mcp.keys.toList())
        assertEquals("""{"command":"db","env":{"N":1.5}}""", mcp["mcpServers"]!!.jsonObject["db"].toString())
        assertTrue(read(".codex/config.toml").startsWith("model = \"m\"\n\n[mcp_servers.db]\ncommand = \"db\"\n\n[mcp_servers.issuno]\n"))
        assertEquals(2, cli("agents", "install", "--yes").first, "a second run changes nothing, CRLF included")
    }

    @Test
    fun anEntryTheUserChangedIsKept() {
        val mine = """{"mcpServers": {"issuno": {"command": "/opt/issuno", "args": ["mcp", "--read-only"]}}}"""
        write(".mcp.json", mine)
        for (toml in listOf(
            "[mcp_servers.issuno]\ncommand = \"/opt/issuno\"\n",
            "[ mcp_servers . \"issuno\" ] # mine\ncommand = \"/opt/issuno\"\n",
            "[mcp_servers]\nissuno = { command = \"/opt/issuno\" }\n",
            "[mcp_servers]\nissuno.command = \"/opt/issuno\"\n",
            "mcp_servers.issuno.command = \"/opt/issuno\"\n",
        )) {
            write(".codex/config.toml", toml)
            val (_, doc) = json("agents", "install", "--yes")
            assertEquals("kept", actions(doc)[".mcp.json"])
            assertEquals("kept", actions(doc)[".codex/config.toml"], toml)
            assertEquals(toml, read(".codex/config.toml"))
        }
        assertEquals(mine, read(".mcp.json"))
    }

    @Test
    fun aFileItCannotChangeSafelyStopsTheWholeRun() {
        fun refused(code: String, name: String, text: String) {
            write(name, text)
            val (exit, doc) = json("agents", "install", "--yes")
            assertEquals(6, exit, name)
            assertEquals(code, errorCode(doc))
            assertEquals(text, read(name))
            assertFalse(fs.exists(root / "AGENTS.md") && name != "AGENTS.md", "no file is written when one is refused")
            fs.delete(root / name)
        }
        refused("AGENTS_CONFIG_INVALID", ".mcp.json", "{ // comment\n}")
        refused("AGENTS_CONFIG_INVALID", ".mcp.json", "[]")
        refused("AGENTS_CONFIG_INVALID", ".mcp.json", """{"mcpServers": []}""")
        refused("AGENTS_CONFIG_INVALID", ".codex/config.toml", "mcp_servers = { db = { command = \"db\" } }\n")
        refused("AGENTS_BLOCK_BROKEN", "CLAUDE.md", "${AgentsInstall.BEGIN}\nno end\n")
        refused("AGENTS_BLOCK_BROKEN", "CLAUDE.md", "${AgentsInstall.END}\n${AgentsInstall.BEGIN}\n")

        fs.write(root / "CLAUDE.md") { write("ff00".decodeHex()) }
        assertEquals("AGENTS_FILE_UNREADABLE", errorCode(json("agents", "install", "--yes").second))
        assertEquals("ff00".decodeHex(), fs.read(root / "CLAUDE.md") { readByteString() })
    }

    @Test
    fun linksAreFollowedInsideTheProjectOnly() {
        write("AGENTS.md", "rules\n")
        try {
            fs.createSymlink(root / "CLAUDE.md", root / "AGENTS.md")
        } catch (e: IOException) {
            return // no permission to create links (Windows without developer mode)
        }
        assertEquals(0, cli("agents", "install", "--yes").first)
        assertEquals("rules\n\n${AgentsInstall.BLOCK}\n", read("AGENTS.md"), "one file, one block")
        assertTrue(fs.metadata(root / "CLAUDE.md").symlinkTarget != null, "the link stays a link")

        val outside = tmp / "outside"
        fs.createDirectories(outside)
        fs.delete(root / ".codex" / "config.toml")
        fs.delete(root / ".codex")
        fs.createSymlink(root / ".codex", outside)
        val e = assertFailsWith<IssunoException> { AgentsInstall(fs, root).plan(listOf(Agent.CODEX)) }
        assertEquals("AGENTS_FILE_OUTSIDE", e.code)
        assertTrue(fs.list(outside).isEmpty())
    }
}
