package com.multiai.browser.scraper

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val MCP_JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

/**
 * Streamable HTTP: one endpoint, POST for every message.
 *
 * A POST is answered in one of three ways and all three are normal: a JSON body, an SSE stream that carries
 * the answer while interleaving notifications for other requests, or 202 Accepted with nothing, in which
 * case the answer arrives on a standing GET stream. All three are handled here since R05c; the third is the
 * one that quietly breaks a naive client, and it was the one this class refused before.
 *
 * Reference: OmniAndroid `mcp/McpTransport.kt:93` `StreamableHttpTransport` — `:168`
 * `readStreamUntilAnswer` for the POST-body stream (ported as [McpStreamLoop]), `:186` `ensureStream()` for
 * the standing stream, and `:217` `applyAuth()` for the session header.
 */
class StreamableHttpTransport(
    private val client: OkHttpClient,
    private val url: String,
    private val timeoutMs: Long = McpJson.REQUEST_TIMEOUT_MS
) : McpTransport {

    private val pending = McpPendingCalls()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var currentSessionId: String? = null
    @Volatile
    private var streamJob: Job? = null
    @Volatile
    private var closed = false

    /** The standing stream must not time out while it waits for a server to speak; the POST client still does. */
    private val streamClient: OkHttpClient by lazy {
        client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    }

    override fun sessionId(): String? = currentSessionId

    override suspend fun send(message: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        if (closed) throw McpException("The MCP connection was closed.")
        val id = McpJson.idOf(message)
        val deferred = id?.let { pending.register(it) }
        try {
            val requestBuilder = Request.Builder()
                .url(url)
                .post(message.toString().toRequestBody(MCP_JSON_MEDIA_TYPE))
                .header("Accept", "application/json, text/event-stream")
            currentSessionId?.let { requestBuilder.header("Mcp-Session-Id", it) }
            client.newCall(requestBuilder.build()).execute().use { response ->
                response.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { currentSessionId = it }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw McpException("HTTP " + response.code + ": " + body.take(300).ifBlank { response.message })
                }
                if (id == null) return@use null
                when (McpPostBody.classify(response.header("Content-Type").orEmpty(), body)) {
                    McpPostAnswer.INLINE_JSON -> {
                        val inline = McpJson.parse(body)
                            ?: throw McpException("The server answered with something that is not JSON-RPC.")
                        pending.dispatch(inline)
                    }
                    McpPostAnswer.STREAM_BODY -> {
                        val lines = body.lineSequence().iterator()
                        McpStreamLoop.pump(
                            nextLine = { if (lines.hasNext()) lines.next() else null },
                            onFrame = { frame ->
                                McpJson.parse(frame.data)?.let { parsed -> pending.dispatch(parsed) }
                            }
                        )
                    }
                    // 202 with no body: the answer is coming on the standing stream, so open it now and
                    // wait below like any other request.
                    McpPostAnswer.STANDING_STREAM -> ensureStream()
                    McpPostAnswer.UNREADABLE -> throw McpException(
                        "The server answered with something that is not JSON-RPC."
                    )
                }
                withTimeoutOrNull(timeoutMs) { deferred?.await() }
                    ?: throw McpException("The server did not answer this request in time.")
            }
        } finally {
            if (id != null) pending.forget(id)
        }
    }

    /**
     * Opens the standing GET stream the first time a 202 says the answer is coming there.
     *
     * Lazy on purpose: a server that answers every POST inline never needs it, and a phone should not hold a
     * socket open for something the server does not use. A stream that ends or dies fails every waiter rather
     * than leaving each one to time out on its own, which is the difference between a named error and a hang.
     */
    @Synchronized
    private fun ensureStream() {
        if (closed) throw McpException("The MCP connection was closed.")
        val existing = streamJob
        if (existing != null && existing.isActive) return
        streamJob = scope.launch {
            try {
                val requestBuilder = Request.Builder()
                    .url(url)
                    .get()
                    .header("Accept", "text/event-stream")
                currentSessionId?.let { requestBuilder.header("Mcp-Session-Id", it) }
                streamClient.newCall(requestBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val source = response.body?.source() ?: return@use
                    McpStreamLoop.pump(
                        nextLine = { source.readUtf8Line() },
                        onFrame = { frame ->
                            McpJson.parse(frame.data)?.let { parsed -> pending.dispatch(parsed) }
                        }
                    )
                }
                pending.failAll(McpException("The server closed its standing stream."))
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (t: Throwable) {
                pending.failAll(t)
            }
        }
    }

    override suspend fun close() {
        closed = true
        streamJob?.cancel()
        streamJob = null
        // r416: a waiter must be told the connection closed instead of hanging until its request timeout.
        pending.failAll(McpException("The MCP connection was closed."))
        scope.cancel()
    }
}

/**
 * The older two-channel transport: a standing GET stream that announces where to POST, then plain POSTs
 * whose answers arrive back on that stream.
 *
 * Reference: OmniAndroid `mcp/McpTransport.kt:242` `LegacySseTransport` — `:300` `startOnce()` opens the
 * stream, `:340` `resolve(data)` turns the announced endpoint into an absolute URL, and answers are
 * correlated by id because they arrive on the stream rather than on the POST.
 */
class LegacySseTransport(
    private val client: OkHttpClient,
    private val url: String,
    private val timeoutMs: Long = McpJson.REQUEST_TIMEOUT_MS
) : McpTransport {

    private val pending = McpPendingCalls()
    @Volatile
    private var ready = CompletableDeferred<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var streamJob: Job? = null
    @Volatile
    private var closed = false

    /** The stream is long-lived, so its read timeout is infinite; the request timeout is enforced by callers. */
    private val streamClient: OkHttpClient by lazy {
        client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    }

    override suspend fun send(message: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        if (closed) throw McpException("The MCP connection was closed.")
        startOnce()
        val endpoint = withTimeoutOrNull(timeoutMs) { ready.await() }
            ?: throw McpException("The server did not open its SSE stream in time.")
        val id = McpJson.idOf(message)
        val deferred = id?.let { pending.register(it) }
        try {
            val request = Request.Builder()
                .url(endpoint)
                .post(message.toString().toRequestBody(MCP_JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw McpException("HTTP " + response.code + ": " + body.take(300).ifBlank { response.message })
                }
                val inline = if (body.isBlank()) null else McpJson.parse(body)
                when {
                    inline != null -> inline
                    deferred == null -> null
                    else -> withTimeoutOrNull(timeoutMs) { deferred.await() }
                        ?: throw McpException("The server did not answer this request on its stream in time.")
                }
            }
        } finally {
            if (id != null) pending.forget(id)
        }
    }

    @Synchronized
    private fun startOnce() {
        if (closed) throw McpException("The MCP connection was closed.")
        val existing = streamJob
        if (existing != null && existing.isActive) return
        // r416: a stream that died used to leave streamJob non-null forever, so the next request posted to a
        // dead endpoint and waited for its timeout. Every new stream gets its own ready signal and clears the
        // slot in finally when it is the job that owns it.
        val newReady = CompletableDeferred<String>()
        ready = newReady
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val myJob = coroutineContext[Job]
            try {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .header("Accept", "text/event-stream")
                    .build()
                streamClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw McpException("HTTP " + response.code + " opening the SSE stream.")
                    }
                    val source = response.body?.source()
                        ?: throw McpException("The SSE stream had no body.")
                    val parser = SseFrameParser()
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        val frame = parser.line(line) ?: continue
                        if (frame.event == "endpoint") {
                            if (!newReady.isCompleted) newReady.complete(resolveEndpoint(frame.data))
                        } else {
                            McpJson.parse(frame.data)?.let { parsed -> pending.dispatch(parsed) }
                        }
                    }
                }
                val failure = McpException("The server closed its SSE stream.")
                pending.failAll(failure)
                if (!newReady.isCompleted) newReady.completeExceptionally(failure)
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (t: Throwable) {
                pending.failAll(t)
                if (!newReady.isCompleted) newReady.completeExceptionally(t)
            } finally {
                synchronized(this@LegacySseTransport) {
                    if (streamJob === myJob) streamJob = null
                }
            }
        }
        streamJob = job
        job.start()
    }

    private fun resolveEndpoint(data: String): String {
        val trimmed = data.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        return url.toHttpUrlOrNull()?.resolve(trimmed)?.toString() ?: trimmed
    }

    override suspend fun close() {
        closed = true
        val closing = McpException("The MCP connection was closed.")
        val signal = ready
        if (!signal.isCompleted) signal.completeExceptionally(closing)
        streamJob?.cancel()
        streamJob = null
        pending.failAll(closing)
        scope.cancel()
    }
}

/**
 * One MCP session: handshake, tool discovery, tool calls.
 *
 * Reference: OmniAndroid `mcp/McpClient.kt:16` `class McpClient` — `:32` `connect()`, `:42` `listTools()`,
 * `:66` `callTool(name, arguments)`, `:74` `close()`. The protocol surface is deliberately four operations,
 * because that is all a client needs and everything above it is a plugin manager.
 */
class McpClient(
    val server: McpServerConfig,
    private val transport: McpTransport
) {

    private var nextId = 1L

    val sessionId: String?
        get() = transport.sessionId()

    /** The handshake. A server that answers with another protocol version is still talked to at ours. */
    suspend fun connect() {
        request("initialize", McpJson.initializeParams())
        // A notification: the server may answer 202 with no body, and that is success.
        transport.send(McpJson.notification("notifications/initialized", null))
    }

    suspend fun listTools(): List<McpToolInfo> {
        val tools = ArrayList<McpToolInfo>()
        var cursor: String? = null
        var page = 0
        while (page < McpJson.MAX_TOOL_PAGES) {
            page++
            val params = if (cursor == null) null else JSONObject().put("cursor", cursor)
            val result = request("tools/list", params)
            val array = result.optJSONArray("tools")
            if (array != null) {
                for (index in 0 until array.length()) {
                    val tool = array.optJSONObject(index) ?: continue
                    val name = tool.optString("name").trim()
                    if (name.isEmpty()) continue
                    val schema = tool.optJSONObject("inputSchema") ?: JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject())
                    }
                    tools.add(
                        McpToolInfo(
                            name = name,
                            description = tool.optString("description").trim(),
                            inputSchemaJson = schema.toString()
                        )
                    )
                }
            }
            cursor = result.optString("nextCursor").trim().ifBlank { null }
            if (cursor == null) break
        }
        // r416: silently dropping every page after MAX_TOOL_PAGES hid tools from the model. A named refusal
        // is better than pretending the list was complete.
        if (cursor != null) {
            throw McpException(
                "tools/list did not finish within " + McpJson.MAX_TOOL_PAGES + " pages; the last tool list was incomplete."
            )
        }
        return tools
    }

    suspend fun callTool(name: String, arguments: JSONObject): McpCallResult {
        val params = JSONObject().apply {
            put("name", name)
            put("arguments", arguments)
        }
        return McpContent.flatten(request("tools/call", params))
    }

    suspend fun close() {
        transport.close()
    }

    private suspend fun request(method: String, params: JSONObject?): JSONObject {
        val id = nextId++
        val response = transport.send(McpJson.request(id, method, params))
            ?: throw McpException(method + ": the server closed the request without answering.")
        McpJson.errorOf(response)?.let { throw McpException(method + " failed: " + it.message) }
        return McpJson.resultOf(response) ?: throw McpException(method + ": the answer carried no result.")
    }

    companion object {
        /** The transport for a config, or a named refusal for one this build cannot speak. */
        fun transportFor(client: OkHttpClient, config: McpServerConfig): McpTransport = when (config.transport) {
            McpTransportKind.STREAMABLE_HTTP -> StreamableHttpTransport(client, config.url)
            McpTransportKind.SSE -> LegacySseTransport(client, config.url)
            McpTransportKind.STDIO -> throw McpException(
                "stdio MCP servers are not supported in this build yet: an Android child process needs the " +
                    "executable shipped as a native library, which is a decision nobody has made."
            )
        }
    }
}

/**
 * An MCP tool, wearing the same coat as the built-in one.
 *
 * This is the point of the round: [PageContextTool] and an MCP tool are both [ToolExecutor]s, so the approval
 * gate, the permission level and the one-round-trip rule in [CompressionService] cannot tell them apart and
 * cannot treat one as safer than the other. Reference: OmniAndroid `tools/mcp/McpToolExecutor.kt:20`, which
 * does the same thing with `source = ToolSource.MCP` at `:31`.
 */
class McpToolExecutor(
    private val client: McpClient,
    private val info: McpToolInfo
) : ToolExecutor {

    override val definition: ToolDefinition = ToolDefinition(
        name = info.name,
        description = info.description.ifBlank { "MCP tool " + info.name + " from " + client.server.name },
        parametersJson = info.inputSchemaJson,
        source = ToolSource.MCP
    )

    override suspend fun execute(call: ToolCall): ToolResult {
        val arguments = runCatching { JSONObject(call.argumentsJson) }.getOrDefault(JSONObject())
        val result = try {
            client.callTool(info.name, arguments)
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            return ToolResult.failure(call, info.name + " failed: " + (t.message ?: t.javaClass.simpleName))
        }
        return if (result.isError) {
            ToolResult.failure(call, result.text.ifBlank { info.name + " reported an error." })
        } else {
            ToolResult(
                callId = call.id,
                name = info.name,
                ok = true,
                text = result.text,
                summary = "MCP tool " + info.name + " answered."
            )
        }
    }
}

/** Turns a discovered tool list into executors and registers them, so the gate sees one kind of tool. */
object McpTools {

    fun registryFor(client: McpClient, tools: List<McpToolInfo>): ToolRegistry {
        var registry = ToolRegistry.EMPTY
        for (tool in tools) {
            registry = registry.with(McpToolExecutor(client, tool))
        }
        return registry
    }

    /** The names, for the status line a person reads after connecting. */
    fun namesOf(tools: List<McpToolInfo>): List<String> = tools.map { it.name }

    /** Kept for callers that want the raw array shape back. */
    fun asArray(tools: List<McpToolInfo>): JSONArray = JSONArray().apply {
        tools.forEach { tool ->
            put(
                JSONObject().apply {
                    put("name", tool.name)
                    put("description", tool.description)
                }
            )
        }
    }
}
