package issuno.mcp

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.ClientConnection
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.GetPromptResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCMessage
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCNotification
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCRequest
import io.modelcontextprotocol.kotlin.sdk.types.McpException
import io.modelcontextprotocol.kotlin.sdk.types.PromptArgument
import io.modelcontextprotocol.kotlin.sdk.types.PromptMessage
import io.modelcontextprotocol.kotlin.sdk.types.RPCError
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceResult
import io.modelcontextprotocol.kotlin.sdk.types.Role
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import issuno.core.Changed
import issuno.core.Exit
import issuno.core.IssunoException
import issuno.core.JsonOut
import issuno.core.Platform
import issuno.core.Workspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okio.FileSystem
import okio.Path
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Command-line settings of `issuno mcp`; they override the `mcp.*` config keys. */
class McpOptions(val tier: String? = null, val readOnly: Boolean = false)

/**
 * The Issuno MCP server (SPEC 4.7): tools by tier plus `issuno_discover`, resources and prompts, over
 * the official Kotlin SDK. Every tool call resolves its project (see [Roots]), checks permissions
 * ([McpPolicy]), opens a fresh [Workspace] and returns the same JSON documents as `--json` (docs/cli.md).
 * Tool failures are `isError` results carrying the `issuno.error/1` document (SPEC 4.19).
 */
class IssunoMcp(
    private val fs: FileSystem,
    private val startDir: Path,
    private val version: String,
    options: McpOptions = McpOptions(),
    private val clock: () -> Instant = Platform::now,
    private val env: (String) -> String? = Platform::env,
    private val fallbackActor: () -> String = Platform::actor,
) {
    init {
        // Before the first SDK logger exists, or kotlin-logging writes to stdout.
        quietSdkLogging()
    }

    val policy: McpPolicy = McpPolicy.of(options.tier, options.readOnly, startConfig())
    private val roots = Roots(fs, startDir)
    private var rootsCache: List<String>? = null
    private var rootsFresh = false
    /** Stand-in URI to the text the client sent, for the last roots answer ([admitRoots]). */
    private var renamedRoots: Map<String, String> = emptyMap()

    private val handling = Mutex()

    // Taken from the initialize request as the transport reads it, so that no call needs the SDK session.
    private var clientName: String? = null
    private var clientHasRoots = false

    val server = Server(
        Implementation("issuno", version),
        ServerOptions(
            ServerCapabilities(
                tools = ServerCapabilities.Tools(listChanged = true),
                resources = ServerCapabilities.Resources(listChanged = false, subscribe = false),
                prompts = ServerCapabilities.Prompts(listChanged = false),
            ),
        ),
        Guide.INSTRUCTIONS,
    )

    init {
        IssunoTools.all.filter(policy::listed).forEach(::register)
        registerDiscover()
        registerResources()
        registerPrompts()
    }

    /** `mcp.*` keys of the project the server starts in; an invalid config stops the server (exit 3). */
    private fun startConfig() = fs.canonicalizeOrNull(startDir)?.let { Workspace.discover(fs, it) }
        ?.let { root -> Workspace(fs, root).use { it.config.mcp } }

    /** Connects [transport] and suspends until it closes (end of input). */
    suspend fun serve(transport: LineTransport) {
        val closed = CompletableDeferred<Unit>()
        transport.onClose { closed.complete(Unit) }
        // createSession() subscribes the session to list changes only after it has connected the transport.
        // A client served before that could miss tools/list_changed, and one that also left before that
        // would keep server.close() waiting for a session that nothing ends.
        server.createSession(transport)
        transport.listen()
        closed.await()
        server.close()
    }

    /** Sees each client message before the protocol: client info, roots support and roots changes. */
    fun observe(msg: JSONRPCMessage) {
        when {
            msg is JSONRPCRequest && msg.method == "initialize" -> {
                val params = msg.params as? JsonObject
                clientName = ((params?.get("clientInfo") as? JsonObject)?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content
                clientHasRoots = (params?.get("capabilities") as? JsonObject)?.get("roots") is JsonObject
                rootsFresh = false
            }
            msg is JSONRPCNotification && msg.method == "notifications/roots/list_changed" -> rootsFresh = false
        }
    }

    /**
     * Lets a `roots/list` answer with roots that are not `file://` URIs through the SDK, which refuses to
     * decode the whole answer: the call would wait for it until [ROOTS_TIMEOUT]. Such roots get a stand-in
     * URI here and their own text back in [clientRoots], where [Roots] decides about them.
     */
    fun admitRoots(message: JsonElement): JsonElement {
        val answer = message as? JsonObject ?: return message
        val result = answer["result"] as? JsonObject ?: return message
        val list = result["roots"] as? JsonArray ?: return message
        val renamed = mutableMapOf<String, String>()
        val admitted = list.mapIndexed { i, root ->
            val uri = ((root as? JsonObject)?.get("uri") as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (root !is JsonObject || uri == null || uri.startsWith("file://")) root
            else "file://root-$i.invalid/".let { renamed[it] = uri; JsonObject(root + ("uri" to JsonPrimitive(it))) }
        }
        renamedRoots = renamed
        return JsonObject(answer + ("result" to JsonObject(result + ("roots" to JsonArray(admitted)))))
    }

    /** Actor of changes (SPEC 4.18): `ISSUNO_ACTOR`, then `agent:<client name>`, then the user. */
    fun actor(): String = env("ISSUNO_ACTOR")
        ?: clientName?.let { n -> n.lowercase().map { if (it.isLetterOrDigit() || it in "._-") it else '-' }.joinToString("").trim('-') }
            ?.takeIf { it.isNotEmpty() }?.let { "agent:$it" }
        ?: fallbackActor()

    /** The client's roots as URIs, asked through [conn] once and cached until they change; null if unsupported. */
    private suspend fun clientRoots(conn: ClientConnection?): List<String>? {
        if (!clientHasRoots || conn == null) return null
        if (!rootsFresh) {
            rootsCache = try {
                withTimeout(ROOTS_TIMEOUT) { conn.listRoots().roots.map { renamedRoots[it.uri] ?: it.uri } }
            } catch (e: TimeoutCancellationException) {
                throw IssunoException(Exit.CONFLICT, "ROOTS_TIMEOUT", "the client did not answer roots/list within $ROOTS_TIMEOUT", "pass projectRoot explicitly")
            }
            rootsFresh = true
        }
        return rootsCache
    }

    // ------------------------------------------------------------------------------------ tools

    private fun schemaOf(t: ToolDef): ToolSchema = ToolSchema(
        properties = buildJsonObject {
            t.params.forEach { put(it.name, it.schema) }
            put(PROJECT_ROOT, Schema.str("Project directory or file:// URI; default: the client's roots, then the server's start directory"))
        },
        required = t.params.filter { it.required }.map { it.name }.ifEmpty { null },
    )

    private fun register(t: ToolDef) {
        val tool = Tool(
            name = t.name,
            inputSchema = schemaOf(t),
            description = t.description,
            title = t.title,
            annotations = ToolAnnotations(t.title, t.readOnly, t.destructive, t.idempotent, openWorldHint = false),
        )
        server.addTool(tool) { req -> call(t, req.arguments, this) }
    }

    /** Runs [t] for the client behind [conn] (null: no client roots). */
    suspend fun call(t: ToolDef, arguments: JsonObject?, conn: ClientConnection? = null): CallToolResult = result {
        val args = Args(arguments ?: JsonObject(emptyMap()), t.name)
        args.checkKnown(t.params.map { it.name }.toSet() + PROJECT_ROOT)
        t.params.filter { it.required && !args.has(it.name) }.forEach { throw Args.usage("ARGUMENT_MISSING", "${t.name}: argument '${it.name}' is required") }
        policy.denial(t, args)?.let { throw it }
        val root = roots.resolve(args.strOrNull(PROJECT_ROOT), clientRoots(conn))
        val actor = actor()
        Workspace(fs, root, clock = clock, actorProvider = { actor }).use { ws ->
            policy.denial(t, args, ws.config.mcp)?.let { throw it }
            t.run(Call(ws, args, actor))
        }
    }

    /**
     * Runs one request that reads or changes a project. A cancelled request gets no answer, so the transport
     * goes on to the next one at once; the lock makes that one wait until the cancelled handler has stopped.
     */
    private suspend fun <T> oneAtATime(block: suspend () -> T): T = handling.withLock {
        // An uncontended lock does not look at cancellation: a request cancelled before this point must not run.
        currentCoroutineContext().ensureActive()
        block()
    }

    private suspend fun result(block: suspend () -> JsonObject): CallToolResult = try {
        val doc = oneAtATime(block)
        CallToolResult(listOf(TextContent(JsonOut.encode(doc))), structuredContent = doc)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val doc = JsonOut.error(classify(e))
        CallToolResult(listOf(TextContent(JsonOut.encode(doc))), isError = true, structuredContent = doc)
    }

    private fun classify(e: Exception): IssunoException = e as? IssunoException
        ?: IssunoException(Exit.ERROR, "INTERNAL", e.message ?: e::class.simpleName ?: "internal error", "please report this with `issuno --version`")

    private fun registerDiscover() {
        val discover = ToolDef(
            DISCOVER, Tier.CORE, "Discover more tools",
            "Describe Issuno tools that are not listed in this session (tiers keep the list short). Without names: every tool " +
                "with its tier and whether it is listed and permitted. With names: their input schemas. With enable=true: add " +
                "those tools to this session (the client is told the tool list changed).",
            listOf(
                Param("names", Schema.strList("Tool names to describe or enable")),
                Param("enable", Schema.bool("Add the named tools to this session")),
            ),
            readOnly = true,
        ) { error("discover runs without a project") }
        server.addTool(
            Tool(
                name = DISCOVER,
                inputSchema = ToolSchema(properties = buildJsonObject { discover.params.forEach { put(it.name, it.schema) } }),
                description = discover.description,
                title = discover.title,
                annotations = ToolAnnotations(discover.title, readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false),
            ),
        ) { req -> result { discover(Args(req.arguments ?: JsonObject(emptyMap()), DISCOVER)) } }
    }

    private fun discover(a: Args): JsonObject {
        a.checkKnown(setOf("names", "enable"))
        val names = a.strings("names")
        val unknown = names.filter { it !in IssunoTools.byName }
        if (unknown.isNotEmpty()) throw IssunoException(Exit.NOT_FOUND, "TOOL_UNKNOWN", "no tool named ${unknown.joinToString()}", "call $DISCOVER without names to list the tools")
        val picked = names.map { IssunoTools.byName.getValue(it) }
        if (a.bool("enable")) {
            if (picked.isEmpty()) throw Args.usage("ARGUMENT_MISSING", "$DISCOVER: enable needs names")
            // All or nothing: a refused name enables none of them.
            picked.forEach { t -> policy.denial(t, null)?.let { throw it } }
            picked.filter { it.name !in server.tools }.forEach(::register)
        }
        return buildJsonObject {
            put("schema", "issuno.discover/1")
            put("tier", policy.tier.wire)
            putJsonArray("tools") {
                for (t in picked.ifEmpty { IssunoTools.all }) add(buildJsonObject {
                    put("name", t.name)
                    put("tier", t.tier.wire)
                    put("title", t.title)
                    put("description", t.description)
                    put("read_only", t.readOnly)
                    put("listed", t.name in server.tools)
                    put("permitted", policy.denial(t, null) == null)
                    if (picked.isNotEmpty()) put("input_schema", schemaOf(t).let { s ->
                        buildJsonObject {
                            put("type", "object")
                            put("properties", s.properties ?: JsonObject(emptyMap()))
                            s.required?.let { r -> putJsonArray("required") { r.forEach { add(JsonPrimitive(it)) } } }
                        }
                    })
                })
            }
        }
    }

    // ------------------------------------------------------------------------------------ resources

    // A resource shows what one read-only tool returns, so that tool's permission applies to it too.
    private fun registerResources() {
        server.addResource(GUIDE, "guide", "How to work with Issuno: work loop, readiness, tools, errors", "text/markdown") {
            ReadResourceResult(listOf(TextResourceContents(guide(), GUIDE, "text/markdown")))
        }
        server.addResource("issuno://ready", "ready", "Items that can be started now, best first (issuno.ready/1)", "application/json") {
            json("issuno://ready", "ready", this) { ws -> ws.graph().let { g -> JsonOut.list("issuno.ready/1", g.ready(), g) } }
        }
        server.addResource("issuno://board", "board", "Items by status category; done and cancelled as counts (issuno.board/1)", "application/json") {
            json("issuno://board", "item_list", this) { ws -> Guide.board(ws.graph()) }
        }
        server.addResourceTemplate("issuno://items/{id}", "item", "One item with readiness, criteria and sections (issuno.item/1)", "application/json") { req, vars ->
            json(req.params.uri, "item_show", this) { ws ->
                val g = ws.graph()
                val s = ws.resolve(vars["id"] ?: "", g)
                Changed(s, ws.load(s), g).let { JsonOut.item(it.summary, it.doc, it.graph) }
            }
        }
    }

    fun guide(): String = Guide.text(version, policy, server.tools.values.map { it.tool.name }.mapNotNull { IssunoTools.byName[it] })

    private suspend fun json(uri: String, tool: String, conn: ClientConnection, build: (Workspace) -> JsonObject): ReadResourceResult {
        try {
            val t = IssunoTools.byName.getValue(tool)
            policy.denial(t, null)?.let { throw it }
            val doc = oneAtATime {
                val root = roots.resolve(null, clientRoots(conn))
                Workspace(fs, root, clock = clock).use { ws ->
                    policy.denial(t, null, ws.config.mcp)?.let { throw it }
                    build(ws)
                }
            }
            return ReadResourceResult(listOf(TextResourceContents(JsonOut.encode(doc), uri, "application/json")))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val err = classify(e)
            val code = if (err.exit == Exit.NOT_FOUND) RPCError.ErrorCode.RESOURCE_NOT_FOUND else RPCError.ErrorCode.INTERNAL_ERROR
            throw McpException(code, err.message, JsonOut.error(err))
        }
    }

    // ------------------------------------------------------------------------------------ prompts

    private fun registerPrompts() {
        for (p in Guide.prompts) {
            server.addPrompt(p.name, p.description, p.args.map { (n, d, r) -> PromptArgument(n, d, r) }) { req ->
                val a = req.params.arguments.orEmpty()
                p.args.filter { it.third && a[it.first].isNullOrBlank() }.forEach {
                    throw McpException(RPCError.ErrorCode.INVALID_PARAMS, "prompt ${p.name} needs argument '${it.first}'")
                }
                GetPromptResult(listOf(PromptMessage(Role.User, TextContent(p.render(a)))), p.description)
            }
        }
    }

    companion object {
        const val PROJECT_ROOT = "projectRoot"
        const val DISCOVER = "issuno_discover"
        const val GUIDE = "issuno://guide"
        private val ROOTS_TIMEOUT = 10.seconds
    }
}

private fun FileSystem.canonicalizeOrNull(p: Path): Path? = try { canonicalize(p) } catch (e: okio.IOException) { null }
