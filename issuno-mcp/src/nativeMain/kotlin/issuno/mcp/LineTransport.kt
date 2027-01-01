package issuno.mcp

import io.modelcontextprotocol.kotlin.sdk.shared.AbstractTransport
import io.modelcontextprotocol.kotlin.sdk.shared.TransportSendOptions
import io.modelcontextprotocol.kotlin.sdk.types.CancelledNotificationParams
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCError
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCMessage
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCNotification
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCRequest
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCResponse
import io.modelcontextprotocol.kotlin.sdk.types.McpJson
import io.modelcontextprotocol.kotlin.sdk.types.RequestId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

/**
 * Newline-delimited JSON-RPC over two line functions (stdin/stdout in `issuno mcp`, queues in tests).
 *
 * It replaces the SDK's stdio transport for two guarantees an issue tracker needs:
 * - **Order.** Requests are handled one at a time, in arrival order: an agent that pipes "claim, then
 *   note" gets exactly that. Responses and notifications from the client are delivered at once, so a
 *   handler that asks the client something (`roots/list`) is answered while its request is pending.
 *   A cancelled request gets no answer, so the next one is dispatched at once; [IssunoMcp] keeps it
 *   waiting until the cancelled handler has stopped.
 * - **Completeness.** On end of input every request already read is answered before the transport
 *   closes; the SDK transport closes its output at EOF and drops answers still in flight.
 *
 * The SDK connects a transport before it has registered the session it belongs to, so [start] only
 * prepares; reading begins with [listen], once the session is complete ([IssunoMcp.serve]).
 *
 * Only this class writes to [writeLine], and only protocol messages, so stdout stays clean (SPEC 4.20).
 * [readLine] blocks; it runs on [readDispatcher].
 */
class LineTransport(
    private val readLine: () -> String?,
    private val writeLine: (String) -> Unit,
    private val readDispatcher: CoroutineDispatcher,
    /** Sees every message from the client before the protocol does (roots change notifications). */
    private val observe: (JSONRPCMessage) -> Unit = {},
    /** May rewrite the JSON of a client message before the SDK decodes it ([IssunoMcp.admitRoots]). */
    private val prepare: (JsonElement) -> JsonElement = { it },
    /** Lines that are not JSON-RPC go here (stderr in the binary); they are skipped. */
    private val reject: (String) -> Unit = {},
) : AbstractTransport() {
    private val requests = Channel<JSONRPCRequest>(Channel.UNLIMITED)
    /** Requests read but not dispatched yet, so that a cancel can still drop them. */
    private val queued = mutableListOf<RequestId>()
    private val queueLock = Mutex()
    private var pending: Pair<RequestId, CompletableDeferred<Unit>>? = null
    private var scope: CoroutineScope? = null
    private var closed = false

    override suspend fun start() {
        check(scope == null) { "LineTransport already started" }
        scope = CoroutineScope(currentCoroutineContext() + Job(currentCoroutineContext()[Job]))
    }

    /** Begins to read and answer. Call it once, after [start]. */
    fun listen() {
        val scope = checkNotNull(scope) { "LineTransport not started" }
        scope.launch { readLoop() }
        scope.launch { dispatchLoop() }
    }

    private suspend fun readLoop() {
        try {
            while (true) {
                val line = withContext(readDispatcher) { readLine() } ?: break
                if (line.isBlank()) continue
                val msg = try {
                    McpJson.decodeFromJsonElement(JSONRPCMessage.serializer(), prepare(McpJson.parseToJsonElement(line.trimEnd('\r'))))
                } catch (e: Exception) {
                    reject("ignored a line that is not a JSON-RPC message: ${e.message?.lineSequence()?.firstOrNull()}")
                    continue
                }
                observe(msg)
                when (msg) {
                    is JSONRPCRequest -> {
                        queueLock.withLock { queued.add(msg.id) }
                        requests.send(msg)
                    }
                    is JSONRPCNotification -> {
                        val cancelled = if (msg.method == "notifications/cancelled") cancelled(msg.params) else null
                        val waiting = cancelled != null && queueLock.withLock { queued.remove(cancelled) }
                        // The SDK cancels the handler first; only then may the next request start.
                        _onMessage(msg)
                        if (cancelled != null && !waiting) finish(cancelled)
                    }
                    else -> _onMessage(msg)
                }
            }
        } finally {
            requests.close()
        }
    }

    private suspend fun dispatchLoop() {
        for (request in requests) {
            val done = CompletableDeferred<Unit>()
            val live = queueLock.withLock { queued.remove(request.id).also { if (it) pending = request.id to done } }
            if (!live) continue // cancelled while it waited
            _onMessage(request)
            done.await()
            pending = null
        }
        close()
    }

    /** A cancelled request gets no response (the SDK suppresses it), so stop waiting for one. */
    private fun cancelled(params: JsonElement?): RequestId? = params?.let {
        try { McpJson.decodeFromJsonElement(CancelledNotificationParams.serializer(), it).requestId } catch (e: Exception) { null }
    }

    private fun finish(id: RequestId) {
        val p = pending ?: return
        if (p.first == id) p.second.complete(Unit)
    }

    override suspend fun send(message: JSONRPCMessage, options: TransportSendOptions?) {
        if (closed) return
        writeLine(McpJson.encodeToString(JSONRPCMessage.serializer(), message))
        when (message) {
            is JSONRPCResponse -> finish(message.id)
            is JSONRPCError -> message.id?.let(::finish)
            else -> {}
        }
    }

    override suspend fun close() {
        if (closed) return
        closed = true
        requests.close()
        pending?.second?.complete(Unit)
        invokeOnCloseCallback()
        scope?.cancel()
    }
}
