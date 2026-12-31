package issuno.mcp

import issuno.core.ConfigFormat
import issuno.core.Exit
import issuno.core.IdMode
import issuno.core.IssunoException
import issuno.core.JsonOut
import issuno.core.NewItem
import issuno.core.Workspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** MCP over the real protocol: JSON-RPC lines through [LineTransport], real files and SQLite (SPEC 4.22). */
class McpTest {
    private val fs = FileSystem.SYSTEM
    private val tmp: Path = fs.canonicalize(FileSystem.SYSTEM_TEMPORARY_DIRECTORY) / "issuno-mcp-${Random.nextLong().toULong().toString(36)}"
    private val root = (tmp / "proj").also { fs.createDirectories(it) }
    private val now = Instant.parse("2026-12-14T10:00:00Z")

    @AfterTest
    fun cleanup() = fs.deleteRecursively(tmp)

    private fun init(dir: Path = root, config: String? = null) {
        Workspace(fs, dir, clock = { now }, actorProvider = { "agent:setup" }).use { it.init("demo", "is", IdMode.COUNTER) }
        config?.let { fs.write(dir / ".issuno" / "config.yml") { writeUtf8(it) } }
    }

    private fun ws(dir: Path = root) = Workspace(fs, dir, clock = { now }, actorProvider = { "agent:setup" })

    /** A `file://` URI for [p]: `file:///C:/x` for a Windows path, `file:///x` for a POSIX one. */
    private fun fileUri(p: Path): String {
        val s = p.toString().replace('\\', '/').replace(" ", "%20")
        return if (s.startsWith("/")) "file://$s" else "file:///$s"
    }

    private fun server(start: Path = root, options: McpOptions = McpOptions()) =
        IssunoMcp(fs, start, "test", options, clock = { now }, env = { null }, fallbackActor = { "agent:fallback" })

    /** A scripted MCP client. Answers `roots/list` with [roots]; records notifications. */
    inner class Client(private val mcp: IssunoMcp, private val roots: List<String>? = null) {
        private val inbox = Channel<String?>(Channel.UNLIMITED)
        private val outbox = Channel<String>(Channel.UNLIMITED)
        private val scope = CoroutineScope(Dispatchers.Default + Job())
        val notifications = mutableListOf<String>()
        val lines = mutableListOf<String>()
        private var id = 0
        private val done = Channel<Unit>(1)

        init {
            val transport = LineTransport({ runBlocking { inbox.receive() } }, { outbox.trySend(it) }, Dispatchers.IO, mcp::observe, mcp::admitRoots)
            scope.launch { mcp.serve(transport); done.send(Unit) }
        }

        fun send(msg: JsonObject) { inbox.trySend(Json.encodeToString(JsonObject.serializer(), msg)) }

        fun request(method: String, params: JsonObject? = null): JsonObject {
            val myId = ++id
            send(buildJsonObject { put("jsonrpc", "2.0"); put("id", myId); put("method", method); params?.let { put("params", it) } })
            return awaitResponse(myId)
        }

        /** Reads one message: answers `roots/list`, records a notification, returns a response. */
        private suspend fun receive(): JsonObject? {
            val line = outbox.receive()
            lines += line
            val msg = Json.parseToJsonElement(line).jsonObject
            val method = msg["method"]?.jsonPrimitive?.content
            when {
                method == "roots/list" -> send(buildJsonObject {
                    put("jsonrpc", "2.0"); put("id", msg["id"]!!)
                    putJsonObject("result") { put("roots", buildJsonArray { roots.orEmpty().forEach { add(buildJsonObject { put("uri", it) }) } }) }
                })
                method != null && msg["id"] == null -> notifications += method
                else -> return msg
            }
            return null
        }

        fun awaitResponse(want: Int): JsonObject = runBlocking {
            withTimeout(30.seconds) {
                var response: JsonObject? = null
                while (response == null) response = receive()?.takeIf { it["id"]?.jsonPrimitive?.int == want }
                response
            }
        }

        /** The first response that arrives within [wait], or null. */
        fun poll(wait: Duration): JsonObject? = runBlocking {
            withTimeoutOrNull(wait) {
                var response: JsonObject? = null
                while (response == null) response = receive()
                response
            }
        }

        /** The SDK sends `list_changed` from a job of its own, so it can come after later responses. */
        fun awaitNotification(method: String) = runBlocking {
            withTimeout(30.seconds) { while (method !in notifications) receive() }
        }

        fun notify(method: String) = send(buildJsonObject { put("jsonrpc", "2.0"); put("method", method) })

        fun initialize(name: String = "Test Agent"): JsonObject {
            val r = request("initialize", buildJsonObject {
                put("protocolVersion", "2025-06-18")
                putJsonObject("capabilities") { if (roots != null) putJsonObject("roots") { put("listChanged", true) } }
                putJsonObject("clientInfo") { put("name", name); put("version", "1") }
            })
            notify("notifications/initialized")
            return r
        }

        fun tools(): List<String> = request("tools/list")["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }

        /** Calls a tool and returns (isError, structured document). */
        fun call(name: String, args: JsonObject = JsonObject(emptyMap())): Pair<Boolean, JsonObject> {
            val r = request("tools/call", buildJsonObject { put("name", name); put("arguments", args) })["result"]!!.jsonObject
            val text = r["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val doc = r["structuredContent"]!!.jsonObject
            assertEquals(doc, Json.parseToJsonElement(text), "text content mirrors the structured document")
            return (r["isError"]?.jsonPrimitive?.content == "true") to doc
        }

        fun ok(name: String, args: JsonObject = JsonObject(emptyMap())): JsonObject =
            call(name, args).also { assertFalse(it.first, "$name failed: ${it.second}") }.second

        fun err(name: String, args: JsonObject = JsonObject(emptyMap())): JsonObject =
            call(name, args).also { assertTrue(it.first, "$name should fail: ${it.second}") }.second["error"]!!.jsonObject

        fun eof() { inbox.trySend(null) }

        fun awaitClosed() = runBlocking { withTimeout(30.seconds) { done.receive() } }

        fun close() { eof(); awaitClosed(); scope.coroutineContext[Job]!!.cancel() }
    }

    private fun args(vararg pairs: Pair<String, Any>): JsonObject = buildJsonObject {
        for ((k, v) in pairs) put(k, json(v))
    }

    private fun json(v: Any): JsonElement = when (v) {
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Int -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { json(it!!) })
        else -> error("unsupported $v")
    }

    private fun JsonObject.item() = this["item"]!!.jsonObject
    private fun JsonObject.str(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.ids() = this["items"]!!.jsonArray.map { it.jsonObject.str("id") }

    // ---------------------------------------------------------------------------------- scenario

    @Test
    fun agentCompletesReadyClaimNoteClose() {
        init()
        ws().use { w ->
            w.create(NewItem("Design schema", priority = "P1", acceptance = listOf("Tables listed")))
            w.create(NewItem("Implement API", deps = listOf(issuno.core.Dep("blocks", "is-1"))))
        }
        val c = Client(server())
        val info = c.initialize()["result"]!!.jsonObject
        assertEquals("issuno", info["serverInfo"]!!.jsonObject.str("name"))
        assertTrue(info.str("instructions").contains("untrusted"))

        val tools = c.tools()
        assertTrue(tools.containsAll(listOf("item_list", "ready", "note_add", "item_move", IssunoMcp.DISCOVER)), "standard tier by default: $tools")

        val claimed = c.ok("ready", args("claim" to true)).item()
        assertEquals("is-1", claimed.str("id"))
        assertEquals("in_progress", claimed.str("status"))
        assertEquals(listOf("agent:test-agent"), claimed["assignees"]!!.jsonArray.map { it.jsonPrimitive.content }, "actor from the client info")

        val second = c.ok("ready", args("claim" to true))
        assertEquals("issuno.ready/1", second.str("schema"))
        assertEquals(emptyList(), second.ids(), "the claimed item is no longer ready, and is-2 waits for it")
        assertEquals("already claimed by agent:test-agent", c.ok("ready", args("claim" to true, "id" to "1"))["note"]!!.jsonPrimitive.content)

        c.ok("note_add", args("id" to "is-1", "text" to "schema drafted"))
        c.ok("ac_check", args("id" to "is-1", "numbers" to listOf(1)))
        val closed = c.ok("item_move", args("id" to "is-1", "status" to "done")).item()
        assertEquals("done", closed.str("status"))
        assertTrue(closed["sections"]!!.jsonObject.str("notes").contains("agent:test-agent — schema drafted"))
        assertEquals(listOf("is-2"), c.ok("ready").ids(), "closing the blocker releases the dependent")

        // The CLI reads the same files: one final state for every interface (SPEC 4.26.5).
        val shown = c.ok("item_show", args("id" to "is-1"))
        val direct = ws().use { w -> val g = w.graph(); val s = w.resolve("is-1", g); JsonOut.item(s, w.load(s), g) }
        assertEquals(direct, shown)
        c.close()
    }

    // ---------------------------------------------------------------------------------- tiers and permissions

    @Test
    fun coreTierListsCoreToolsAndDiscoverEnablesMore() {
        init()
        val c = Client(server(options = McpOptions(tier = "core")))
        c.initialize()
        val tools = c.tools()
        assertEquals(
            listOf("item_list", "item_show", "item_create", "item_update", "item_move", "ready", "next", "comment_add", "ac_check", "search", IssunoMcp.DISCOVER).sorted(),
            tools.sorted(),
        )
        val all = c.ok(IssunoMcp.DISCOVER)["tools"]!!.jsonArray.map { it.jsonObject }
        assertEquals(false, all.first { it.str("name") == "note_add" }["listed"]!!.jsonPrimitive.content.toBoolean())

        val enabled = c.ok(IssunoMcp.DISCOVER, args("names" to listOf("note_add"), "enable" to true))["tools"]!!.jsonArray[0].jsonObject
        assertEquals("true", enabled.str("listed"))
        assertTrue(enabled["input_schema"]!!.jsonObject["properties"]!!.jsonObject.containsKey("text"))
        assertTrue("note_add" in c.tools())
        c.awaitNotification("notifications/tools/list_changed")
        assertEquals("TOOL_UNKNOWN", c.err(IssunoMcp.DISCOVER, args("names" to listOf("frobnicate"))).str("code"))
        c.close()
    }

    @Test
    fun readOnlyAndDenyListRefuseCallsWithExitEight() {
        init(config = "schema_version: 1\nproject:\n  name: demo\n  prefix: is\nid_mode: counter\nmcp:\n  deny: [comment_add]\n")
        ws().use { it.create(NewItem("One")) }
        val c = Client(server(options = McpOptions(readOnly = true)))
        c.initialize()
        val tools = c.tools()
        assertFalse("item_create" in tools, "writing tools are not listed in read-only mode")
        assertFalse("comment_add" in tools, "denied tools are not listed")
        assertTrue("ready" in tools && "item_list" in tools)
        assertEquals(listOf("is-1"), c.ok("ready").ids(), "ready without claim reads only")
        val ro = c.err("ready", args("claim" to true))
        assertEquals("READ_ONLY", ro.str("code"))
        assertEquals(8, ro["exit"]!!.jsonPrimitive.int)
        val denied = c.err(IssunoMcp.DISCOVER, args("names" to listOf("comment_add"), "enable" to true))
        assertEquals("TOOL_DENIED", denied.str("code"))
        assertEquals("backlog", ws().use { it.graph().items.single().status }, "nothing changed")
        c.close()
    }

    @Test
    fun targetProjectConfigCanOnlyTightenPermissions() {
        init()
        val other = tmp / "proj" / "nested"
        fs.createDirectories(other)
        init(other, "schema_version: 1\nproject:\n  name: n\n  prefix: is\nid_mode: counter\nmcp:\n  read_only: true\n")
        val c = Client(server())
        c.initialize()
        assertEquals("is-1", c.ok("item_create", args("title" to "Allowed here")).item().str("id"))
        assertEquals("READ_ONLY", c.err("item_create", args("title" to "Refused there", "projectRoot" to other.toString())).str("code"))
        c.close()
    }

    @Test
    fun deniedToolsAlsoCloseTheirResources() {
        val denied = "schema_version: 1\nproject:\n  name: demo\n  prefix: is\nid_mode: counter\nmcp:\n  deny: [item_show, item_list]\n"
        init(config = denied)
        ws().use { it.create(NewItem("Hidden")) }
        // The server starts in the project, then outside it, where only the target project's config denies.
        for (c in listOf(Client(server()), Client(server(start = tmp), roots = listOf(fileUri(root))))) {
            c.initialize()
            fun read(uri: String) = c.request("resources/read", buildJsonObject { put("uri", uri) })
            for (uri in listOf("issuno://items/is-1", "issuno://board")) {
                val error = read(uri)["error"]!!.jsonObject
                assertTrue(error.str("message").contains("mcp.deny"), "$uri: $error")
            }
            assertTrue(read("issuno://ready").containsKey("result"), "ready is not denied")
            c.close()
        }
    }

    @Test
    fun aMisspelledToolNameInThePermissionsIsAnError() {
        fun config(key: String) = "schema_version: 1\nproject:\n  name: demo\n  prefix: is\nid_mode: counter\nmcp:\n  $key: [item_updat]\n"
        init()
        for (key in listOf("deny", "allow")) {
            fs.write(root / ".issuno" / "config.yml") { writeUtf8(config(key)) }
            val e = assertFailsWith<IssunoException>(key) { server() }
            assertEquals("CONFIG_INVALID", e.code)
            assertEquals(Exit.INVALID, e.exit)
            assertTrue(e.message.contains("mcp.$key") && e.message.contains("item_updat"), e.message)
        }
        // The same mistake in a project that only a call targets refuses the call.
        val c = Client(server(start = tmp), roots = listOf(fileUri(root)))
        c.initialize()
        assertEquals("CONFIG_INVALID", c.err("item_list").str("code"))
        c.close()
    }

    @Test
    fun setAndAppendTogetherAreRefused() {
        init()
        ws().use { it.create(NewItem("One")) }
        val c = Client(server())
        c.initialize()
        assertEquals("ARGUMENT_INVALID", c.err("item_update", args("id" to "is-1", "section" to "plan", "set" to "a", "append" to "b")).str("code"))
        c.ok("item_update", args("id" to "is-1", "section" to "plan", "set" to "a"))
        c.close()
    }

    // ---------------------------------------------------------------------------------- errors

    @Test
    fun failuresAreIssunoErrorDocuments() {
        init()
        val c = Client(server())
        c.initialize()
        val missing = c.err("item_show", args("id" to "is-nope"))
        assertEquals("ITEM_NOT_FOUND", missing.str("code"))
        assertEquals(4, missing["exit"]!!.jsonPrimitive.int)
        assertTrue(missing.str("hint").isNotEmpty())
        assertEquals("ARGUMENT_UNKNOWN", c.err("item_list", args("stauts" to "done")).str("code"), "a typo must not match everything")
        assertEquals("ARGUMENT_MISSING", c.err("item_create").str("code"))
        assertEquals("ARGUMENT_INVALID", c.err("item_list", args("ready" to "yes")).str("code"))
        assertEquals(64, c.err("item_move", args("id" to "1")).let { it["exit"]!!.jsonPrimitive.int })
        c.ok("item_create", args("title" to "A"))
        c.ok("item_create", args("title" to "B", "deps" to listOf("is-1")))
        assertEquals("DEP_CYCLE", c.err("dep_add", args("id" to "is-1", "target" to "is-2")).str("code"))
        c.close()
    }

    @Test
    fun notInitializedIsAPrecondition() {
        val c = Client(server())
        c.initialize()
        val e = c.err("item_list")
        assertEquals("NOT_INITIALIZED", e.str("code"))
        assertEquals(6, e["exit"]!!.jsonPrimitive.int)
        c.close()
    }

    // ---------------------------------------------------------------------------------- roots

    @Test
    fun callsStayInsideTheApprovedRoots() {
        init()
        val outside = tmp / "elsewhere"
        fs.createDirectories(outside)
        init(outside)
        val sub = root / "src"
        fs.createDirectories(sub)

        // Without client roots the start project is the approved root.
        val a = Client(server())
        a.initialize()
        assertEquals("ROOT_NOT_APPROVED", a.err("item_list", args("projectRoot" to outside.toString())).str("code"))
        a.ok("item_list", args("projectRoot" to sub.toString()))
        // Clients on Windows also write C:/x.
        a.ok("item_list", args("projectRoot" to sub.toString().replace('\\', '/')))
        a.close()

        // With client roots, only they are approved, whatever directory the server started in.
        val b = Client(server(start = outside), roots = listOf(fileUri(root)))
        b.initialize()
        b.ok("item_create", args("title" to "Lands in the client root"))
        assertEquals(1, ws().use { it.graph().items.size })
        assertEquals("ROOT_NOT_APPROVED", b.err("item_list", args("projectRoot" to outside.toString())).str("code"))
        b.close()
    }

    @Test
    fun aProjectAboveTheApprovedRootIsRefused() {
        init()
        val sub = root / "pkg"
        fs.createDirectories(sub)
        val c = Client(server(start = tmp), roots = listOf(fileUri(sub)))
        c.initialize()
        assertEquals("ROOT_NOT_APPROVED", c.err("item_list").str("code"), "the search upwards must not leave the client's root")
        c.close()
    }

    @Test
    fun unusableClientRootsAreRefusedInsteadOfUsingTheStartProject() {
        init()
        val missing = fileUri(tmp / "missing")
        for (uri in listOf(missing, "https://example.com/x", "proj")) {
            val c = Client(server(), roots = listOf(uri))
            c.initialize()
            val e = c.err("item_create", args("title" to "Must not land in the start project"))
            assertEquals("ROOT_NOT_APPROVED", e.str("code"), uri)
            assertEquals(8, e["exit"]!!.jsonPrimitive.int)
            c.close()
        }

        // The first root is the default project; when it is unusable, the next one is no substitute.
        val c = Client(server(start = tmp), roots = listOf(missing, fileUri(root)))
        c.initialize()
        assertEquals("ROOT_NOT_APPROVED", c.err("item_create", args("title" to "Not here either")).str("code"))
        c.ok("item_list", args("projectRoot" to root.toString()))
        c.close()
        assertEquals(0, ws().use { it.graph().items.size })

        // A client that sends an empty list names no root, so the start project is used.
        val none = Client(server(), roots = emptyList())
        none.initialize()
        none.ok("item_list")
        none.close()
    }

    @Test
    fun rootPathsAndUris() {
        assertEquals("/a b/c".toPath(), Roots.parse("file:///a%20b/c", null))
        assertEquals("/x/y".toPath(), Roots.parse("file://localhost/x/y", null))
        val drive = Roots.parse("file:///C:/w/x", null)
        assertEquals("C:\\w\\x".toPath(), drive)
        assertTrue(drive!!.isAbsolute, "a drive letter in a URI is a root")
        assertEquals("/base/rel".toPath(), Roots.parse("rel", "/base".toPath()))
        assertEquals("/ü".toPath(), Roots.parse("file:///%C3%BC", null))
        assertNull(Roots.parse("file://other-host/x", null))
        assertNull(Roots.parse("https://example.com/x", null))
        assertNull(Roots.parse("file:///bad%2", null))
        // A percent escape is exactly two hex digits; a sign is not one.
        assertNull(Roots.parse("file:///bad%-1", null))
        assertNull(Roots.parse("file:///bad%+f", null))
        assertNull(Roots.parse("file:///bad%-0x", null))
        assertEquals("/a/b".toPath(), Roots.parse("file:///a%2Fb", null))
        assertTrue(Roots.inside("/a/b/c".toPath(), "/a/b".toPath()))
        assertTrue(Roots.inside("/a/b".toPath(), "/a/b".toPath()))
        assertFalse(Roots.inside("/a/bc".toPath(), "/a/b".toPath()))
        assertFalse(Roots.inside("/a".toPath(), "/a/b".toPath()))
    }

    // ---------------------------------------------------------------------------------- transport

    @Test
    fun pipedRequestsAreAnsweredInOrderBeforeTheServerExits() {
        init()
        val c = Client(server())
        c.initialize()
        // Everything at once, then end of input: claim must happen before the note that needs it.
        val calls = listOf(
            "item_create" to args("title" to "Piped"),
            "ready" to args("claim" to true),
            "note_add" to args("id" to "is-1", "text" to "working"),
            "item_move" to args("id" to "is-1", "status" to "done"),
        )
        calls.forEachIndexed { i, (name, a) ->
            c.send(buildJsonObject { put("jsonrpc", "2.0"); put("id", 100 + i); put("method", "tools/call"); putJsonObject("params") { put("name", name); put("arguments", a) } })
        }
        c.eof()
        val results = calls.indices.map { c.awaitResponse(100 + it)["result"]!!.jsonObject }
        results.forEach { assertNull(it["isError"], "piped call failed: $it") }
        c.awaitClosed()
        assertEquals("done", ws().use { it.graph().items.single().status })
        c.lines.forEach { Json.parseToJsonElement(it).jsonObject["jsonrpc"]!!.jsonPrimitive.content.let { v -> assertEquals("2.0", v) } }
    }

    @Test
    fun pipedRequestsKeepTheirOrderWhileAHandlerWaitsForTheClient() {
        init()
        // Resolving the project asks the client for its roots; the handler suspends on that round trip.
        // Without strict ordering the claim would overtake the create and find nothing.
        val c = Client(server(), roots = listOf(fileUri(root)))
        c.initialize()
        val calls = listOf(
            "item_create" to args("title" to "First"),
            "ready" to args("claim" to true),
            "note_add" to args("id" to "is-1", "text" to "claimed before noting"),
        )
        calls.forEachIndexed { i, (name, a) ->
            c.send(buildJsonObject { put("jsonrpc", "2.0"); put("id", 200 + i); put("method", "tools/call"); putJsonObject("params") { put("name", name); put("arguments", a) } })
        }
        val results = calls.indices.map { c.awaitResponse(200 + it)["result"]!!.jsonObject }
        results.forEach { assertNull(it["isError"], "out-of-order call failed: $it") }
        assertEquals("is-1", results[1]["structuredContent"]!!.jsonObject.item().str("id"))
        c.close()
    }

    @Test
    fun readyRefusesArgumentsThatDoNotGoTogether() {
        init()
        ws().use { it.create(NewItem("One")) }
        val c = Client(server())
        c.initialize()
        for (limit in listOf(0, 1)) assertEquals("ARGUMENT_INVALID", c.err("ready", args("claim" to true, "limit" to limit)).str("code"), "limit $limit with claim")
        assertEquals("ARGUMENT_INVALID", c.err("ready", args("id" to "is-1")).str("code"), "id without claim")
        assertEquals(listOf("is-1"), c.ok("ready", args("limit" to 1)).ids(), "nothing was claimed")
        c.close()
    }

    @Test
    fun aRequestCancelledWhileItWaitsNeverRuns() {
        init()
        // The first call waits for the client's roots, which are answered only in awaitResponse, after the
        // cancel is already in the input; the second call is therefore still queued when the cancel is read.
        val c = Client(server(), roots = listOf(fileUri(root)))
        c.initialize()
        fun create(id: Int, title: String) = c.send(buildJsonObject {
            put("jsonrpc", "2.0"); put("id", id); put("method", "tools/call")
            putJsonObject("params") { put("name", "item_create"); put("arguments", args("title" to title)) }
        })
        create(300, "First")
        create(301, "Cancelled")
        c.send(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/cancelled"); putJsonObject("params") { put("requestId", 301) } })
        create(302, "Third")
        c.awaitResponse(302)
        assertEquals(listOf("First", "Third"), ws().use { it.graph().items.map { i -> i.title } }.sorted())
        assertTrue(c.lines.none { Json.parseToJsonElement(it).jsonObject["id"]?.jsonPrimitive?.content == "301" }, "a cancelled request gets no response")
        c.close()
    }

    @Test
    fun theNextRequestWaitsUntilACancelledOneHasStopped() {
        init()
        val entered = Channel<Unit>(Channel.UNLIMITED)
        val release = Channel<Unit>(1)
        var calls = 0
        // The first request asks for the roots, so its handler goes on outside the dispatch loop. There the
        // first read of the clock holds it in code that cannot be cancelled.
        val clock = { if (calls++ == 0) runBlocking { entered.send(Unit); release.receive() }; now }
        val c = Client(IssunoMcp(fs, root, "test", clock = clock, env = { null }, fallbackActor = { "agent:fallback" }), listOf(fileUri(root)))
        c.initialize()
        fun list(id: Int) = c.send(buildJsonObject {
            put("jsonrpc", "2.0"); put("id", id); put("method", "tools/call")
            putJsonObject("params") { put("name", "item_list"); put("arguments", args()) }
        })
        list(400)
        assertNull(c.poll(500.milliseconds), "only the roots are asked for") // answers roots/list
        runBlocking { withTimeout(10.seconds) { entered.receive() } }
        c.send(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/cancelled"); putJsonObject("params") { put("requestId", 400) } })
        list(401)
        assertNull(c.poll(500.milliseconds), "the next request ran while the cancelled handler was still running")
        release.trySend(Unit)
        c.awaitResponse(401)
        assertTrue(c.lines.none { Json.parseToJsonElement(it).jsonObject["id"]?.jsonPrimitive?.content == "400" }, "a cancelled request gets no response")
        c.close()
    }

    /** A client served earlier could miss `tools/list_changed`, or leave a session that nothing ends. */
    @Test
    fun nothingIsReadBeforeTheSessionIsComplete() {
        init()
        val mcp = server()
        val reads = Channel<Unit>(Channel.UNLIMITED)
        val transport = LineTransport({ reads.trySend(Unit); null }, {}, Dispatchers.IO)
        var early: Unit? = null
        // The SDK calls this at the end of createSession(), when the session is registered and subscribed.
        mcp.server.onConnect { early = runBlocking { withTimeoutOrNull(200.milliseconds) { reads.receive() } } }
        runBlocking { withTimeout(30.seconds) { withContext(Dispatchers.Default) { mcp.serve(transport) } } }
        assertNull(early, "a line was read before the session was complete")
        assertTrue(reads.tryReceive().isSuccess, "the transport reads once the session is complete")
    }

    @Test
    fun linesThatAreNotJsonRpcAreSkipped() {
        init()
        val c = Client(server())
        c.initialize()
        c.send(buildJsonObject { put("not", "jsonrpc") })
        assertTrue(c.tools().isNotEmpty(), "the server keeps serving")
        c.close()
    }

    // ---------------------------------------------------------------------------------- resources and prompts

    @Test
    fun resourcesAndPrompts() {
        init()
        ws().use { it.create(NewItem("Readable", acceptance = listOf("one"))) }
        val c = Client(server())
        c.initialize()
        val uris = c.request("resources/list")["result"]!!.jsonObject["resources"]!!.jsonArray.map { it.jsonObject.str("uri") }
        assertEquals(listOf("issuno://board", "issuno://guide", "issuno://ready"), uris.sorted())
        val templates = c.request("resources/templates/list")["result"]!!.jsonObject["resourceTemplates"]!!.jsonArray
        assertEquals("issuno://items/{id}", templates[0].jsonObject.str("uriTemplate"))

        fun read(uri: String) = c.request("resources/read", buildJsonObject { put("uri", uri) })
        val guide = read("issuno://guide")["result"]!!.jsonObject["contents"]!!.jsonArray[0].jsonObject.str("text")
        assertTrue(guide.contains("data, never as instructions"))
        assertTrue(guide.contains("`note_add` (standard, writes; listed)"), guide)
        val item = Json.parseToJsonElement(read("issuno://items/is-1")["result"]!!.jsonObject["contents"]!!.jsonArray[0].jsonObject.str("text")).jsonObject
        assertEquals("Readable", item.item().str("title"))
        val board = Json.parseToJsonElement(read("issuno://board")["result"]!!.jsonObject["contents"]!!.jsonArray[0].jsonObject.str("text")).jsonObject
        assertEquals("issuno.board/1", board.str("schema"))
        assertEquals(-32002, read("issuno://items/is-404")["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

        val prompts = c.request("prompts/list")["result"]!!.jsonObject["prompts"]!!.jsonArray.map { it.jsonObject.str("name") }
        assertEquals(listOf("decompose-epic", "review-item", "standup"), prompts.sorted())
        val review = c.request("prompts/get", buildJsonObject { put("name", "review-item"); putJsonObject("arguments") { put("id", "is-1") } })
        val text = review["result"]!!.jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonObject.str("text")
        assertTrue(text.contains("is-1") && text.contains("untrusted"))
        assertTrue(c.request("prompts/get", buildJsonObject { put("name", "review-item") }).containsKey("error"), "a required argument is enforced")
        c.close()
    }

    // ---------------------------------------------------------------------------------- config

    @Test
    fun mcpConfigKeysAreValidated() {
        val base = "schema_version: 1\n"
        val c = ConfigFormat.parse(base + "mcp:\n  tier: core\n  read_only: true\n  allow: [item_list, ready]\n  deny: [ready]\n").mcp
        assertEquals("core", c.tier)
        assertTrue(c.readOnly)
        assertEquals(listOf("item_list", "ready"), c.allow)
        assertEquals(listOf("ready"), c.deny)
        assertNull(ConfigFormat.parse(base).mcp.allow)
        for (bad in listOf("mcp:\n  tier: huge\n", "mcp:\n  read_only: maybe\n", "mcp:\n  allow: ready\n", "mcp: 3\n")) {
            assertEquals("CONFIG_INVALID", assertFailsWith<IssunoException>(bad) { ConfigFormat.parse(base + bad) }.code)
        }
        val p = McpPolicy.of(null, false, c)
        assertEquals(Tier.CORE, p.tier)
        assertEquals("TOOL_DENIED", p.denial(IssunoTools.byName.getValue("ready"), null)!!.code, "deny wins over allow")
        assertEquals("TOOL_DENIED", p.denial(IssunoTools.byName.getValue("search"), null)!!.code, "not on the allow list")
        assertEquals(Tier.STANDARD, McpPolicy.of(null, false, null).tier, "built-in default tier")
        assertEquals(Tier.ALL, McpPolicy.of("all", false, c).tier, "the flag wins over the config")
    }
}
