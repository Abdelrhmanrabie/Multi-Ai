package com.multiai.browser.scraper

import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Which transport a remote MCP server speaks.
 *
 * [STREAMABLE_HTTP] is what the current MCP specification calls the single-endpoint transport, and [SSE] is
 * the older two-channel one. [STDIO] is listed only so the settings screen can say why it is not offered:
 * an Android child process needs the executable shipped as a native library, which is an ABI choice, an APK
 * size cost and a supply-chain question nobody has agreed to. Reference for the deferred piece: OmniAndroid
 * `mcp/StdioTransport.kt:63` `start()` and its policy in `mcp/StdioCommandPolicy.kt`.
 *
 * Reference for the three names and the chooser: OmniRoute
 * `src/app/(dashboard)/dashboard/mcp/page.tsx:18` `type McpTransport = "stdio" | "sse" | "streamable-http"`
 * and `:54` `TransportSelector`.
 */
enum class McpTransportKind(val wireName: String, val supported: Boolean) {
    STREAMABLE_HTTP("streamable-http", true),
    SSE("sse", true),
    STDIO("stdio", false);

    companion object {
        fun fromWire(raw: String?): McpTransportKind {
            val name = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireName == name } ?: STREAMABLE_HTTP
        }
    }
}

/** One remote MCP server as the app knows it: a name and an endpoint. Credentials are not stored yet. */
data class McpServerConfig(
    val name: String,
    val url: String,
    val transport: McpTransportKind = McpTransportKind.STREAMABLE_HTTP
)

/** Anything that went wrong talking to an MCP server, with the sentence a person should read. */
class McpException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** One tool a server offers. Reference: OmniAndroid `mcp/McpProtocol.kt:59` `McpToolInfo`. */
data class McpToolInfo(
    val name: String,
    val description: String,
    val inputSchemaJson: String
)

/** What a tool call produced. Reference: OmniAndroid `mcp/McpProtocol.kt:66` `McpCallResult`. */
data class McpCallResult(
    val text: String,
    val isError: Boolean
)

/** A JSON-RPC error body. Reference: OmniAndroid `mcp/McpProtocol.kt:68` `McpRpcError`. */
data class McpRpcError(val code: Int, val message: String)

/**
 * The JSON-RPC shapes MCP uses, on `org.json`.
 *
 * Reference: OmniAndroid `mcp/McpProtocol.kt:76` `object McpJson` (`:87` `request`, `:94` `notification`,
 * `:101` `idOf`, `:107` `resultOf`, `:109` `errorOf`, `:116` `initializeParams`). Same functions, same
 * names, because a reader who knows one file should not have to learn a second vocabulary.
 */
object McpJson {

    const val LATEST_VERSION = "2025-03-26"
    const val MAX_TOOL_PAGES = 10
    const val REQUEST_TIMEOUT_MS = 30_000L

    /** Null when the text is not a JSON object. A stream can carry keepalives and comments, so this is normal. */
    fun parse(text: String): JSONObject? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching { JSONObject(trimmed) }.getOrNull()
    }

    fun request(id: Long, method: String, params: JSONObject?): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        if (params != null) put("params", params)
    }

    fun notification(method: String, params: JSONObject?): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("method", method)
        if (params != null) put("params", params)
    }

    /** The id as a string, or null when the message is a notification. Numbers and strings both occur. */
    fun idOf(message: JSONObject): String? {
        if (!message.has("id")) return null
        return when (val raw = message.opt("id")) {
            is Number -> raw.toLong().toString()
            is String -> raw.trim().ifBlank { null }
            else -> null
        }
    }

    fun resultOf(message: JSONObject): JSONObject? = message.optJSONObject("result")

    fun errorOf(message: JSONObject): McpRpcError? {
        val error = message.optJSONObject("error") ?: return null
        return McpRpcError(
            code = error.optInt("code", 0),
            message = error.optString("message").trim().ifBlank { "the server reported an error" }
        )
    }

    fun initializeParams(): JSONObject = JSONObject().apply {
        put(
            "protocolVersion",
            LATEST_VERSION
        )
        put(
            "capabilities",
            JSONObject().apply { put("tools", JSONObject()) }
        )
        put(
            "clientInfo",
            JSONObject().apply {
                put("name", "MultiAI")
                put("version", "1")
            }
        )
    }

    /**
     * The version every later request carries.
     *
     * Reference: OmniAndroid `mcp/McpProtocol.kt:49` `negotiate(serverVersion)`. This client speaks one
     * version, so a server that answers with another is talked to at ours and told so — the alternative,
     * echoing a version the client does not implement, is a claim it cannot keep.
     */
    fun negotiate(serverVersion: String?): String =
        if (serverVersion?.trim() == LATEST_VERSION) LATEST_VERSION else LATEST_VERSION
}

/**
 * Turns a `tools/call` result into text the model can read.
 *
 * Reference: OmniAndroid `mcp/McpProtocol.kt:140` `McpContent.flatten`, including its
 * `MAX_CHARS = 12_000` cap: a tool that returns a megabyte of text would spend the whole context window on
 * one answer.
 */
object McpContent {

    const val MAX_CHARS = 12_000

    fun flatten(result: JSONObject): McpCallResult {
        val isError = result.optBoolean("isError", false)
        val content = result.optJSONArray("content")
        val parts = ArrayList<String>()
        if (content != null) {
            for (index in 0 until content.length()) {
                val block = content.optJSONObject(index) ?: continue
                when (block.optString("type")) {
                    "text" -> block.optString("text").takeIf { it.isNotBlank() }?.let { parts.add(it) }
                    "image" -> parts.add("[image: " + block.optString("mimeType").ifBlank { "unknown" } + "]")
                    "audio" -> parts.add("[audio: " + block.optString("mimeType").ifBlank { "unknown" } + "]")
                    "resource" -> {
                        val resource = block.optJSONObject("resource")
                        val text = resource?.optString("text").orEmpty()
                        val uri = resource?.optString("uri").orEmpty()
                        val blob = resource?.optString("blob").orEmpty()
                        parts.add(
                            when {
                                text.isNotBlank() -> text
                                uri.isNotBlank() && blob.isNotBlank() -> "[resource: " + uri + " (binary, " + blob.length + " base64 chars)]"
                                uri.isNotBlank() -> "[resource: " + uri + "]"
                                blob.isNotBlank() -> "[binary resource, " + blob.length + " base64 chars]"
                                else -> "[resource]"
                            }
                        )
                    }
                    "resource_link" -> {
                        val uri = block.optString("uri")
                        parts.add(if (uri.isBlank()) "[link]" else "[link: " + uri + "]")
                    }
                    else -> Unit
                }
            }
        }
        // r416: MCP 2025-06-18 servers may answer with structuredContent and no text block. Dropping it
        // turned a valid tool result into an empty string, which reads like the tool did nothing.
        val fromBlocks = parts.joinToString("\n")
        val structured = if (fromBlocks.isBlank()) {
            result.optJSONObject("structuredContent")?.toString()
        } else {
            null
        }
        val joined = fromBlocks.ifBlank { structured.orEmpty() }
            .ifBlank { if (isError) "The tool reported an error." else "" }
        val capped = if (joined.length > MAX_CHARS) {
            joined.take(MAX_CHARS) + "\n… (cut at " + MAX_CHARS + " characters)"
        } else {
            joined
        }
        return McpCallResult(text = capped, isError = isError)
    }

    /** Convenience for callers that only have an array of content blocks. */
    fun flattenArray(content: JSONArray?, isError: Boolean = false): McpCallResult =
        flatten(JSONObject().apply {
            put("content", content ?: JSONArray())
            put("isError", isError)
        })
}

/** One server-sent event. Reference: OmniAndroid `mcp/SseFrames.kt:9` `data class SseFrame`. */
data class SseFrame(val event: String, val data: String)

/**
 * Splits a server-sent event stream into frames.
 *
 * Reference: OmniAndroid `mcp/SseFrames.kt:22` `SseFrameParser` — a blank line ends a frame, several `data:`
 * lines in one frame join with a newline, a line starting with `:` is a comment (servers send them as
 * keepalives), and a frame with no data is not an event. Both transports need this, and neither can be
 * tested without it, so the line handling lives here and the socket code only has to hand it lines.
 */
class SseFrameParser {

    private val data = StringBuilder()
    private var event: String? = null

    fun line(raw: String): SseFrame? {
        val line = raw.removeSuffix("\r")
        if (line.isEmpty()) return flush()
        if (line.startsWith(":")) return null

        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) value = value.removePrefix(" ")

        when (field) {
            "event" -> event = value.ifBlank { null }
            "data" -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(value)
            }
            else -> Unit
        }
        return null
    }

    private fun flush(): SseFrame? {
        val payload = data.toString()
        val name = event ?: "message"
        data.setLength(0)
        event = null
        if (payload.isEmpty()) return null
        return SseFrame(event = name, data = payload)
    }
}

/**
 * Requests waiting for their answer, keyed by JSON-RPC id.
 *
 * Reference: OmniAndroid `mcp/McpTransport.kt:41` `McpPendingCalls`. Both transports can receive an answer
 * that belongs to a request sent earlier, on a stream that is not the one the request went out on — an SSE
 * body can interleave notifications for other ids before the answer — so the bookkeeping lives in one place
 * instead of twice inside two loops.
 */
class McpPendingCalls {

    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()

    fun register(id: String): CompletableDeferred<JSONObject> {
        val deferred = CompletableDeferred<JSONObject>()
        pending[id] = deferred
        return deferred
    }

    fun forget(id: String) {
        pending.remove(id)
    }

    /** Completes the request this message answers. False means it answered nobody, which is not an error. */
    fun dispatch(message: JSONObject): Boolean {
        val id = McpJson.idOf(message) ?: return false
        val deferred = pending.remove(id) ?: return false
        deferred.complete(message)
        return true
    }

    fun clear() {
        pending.clear()
    }

    /** Fails every waiter at once, for a transport that died. Reference: `McpTransport.kt:74` `failAll`. */
    fun failAll(cause: Throwable) {
        val waiting = pending.values.toList()
        pending.clear()
        waiting.forEach { deferred -> deferred.completeExceptionally(cause) }
    }

    val size: Int
        get() = pending.size
}

/** What a POST response means. Reference: OmniAndroid `mcp/McpTransport.kt:115`-`:160`. */
enum class McpPostAnswer {
    /** A JSON body that is the answer. */
    INLINE_JSON,

    /** An SSE body that carries the answer among other frames. */
    STREAM_BODY,

    /** 202 with no body: the answer arrives on the standing GET stream. */
    STANDING_STREAM,

    /** Neither, so nothing can be done with it. */
    UNREADABLE
}

/**
 * Classifies a POST response body.
 *
 * Three normal answers, one branch each, and the third is the one that breaks naive clients: a 202 with no
 * body means "wait on the standing stream", not "no answer". Reference: OmniAndroid
 * `mcp/McpTransport.kt:115`-`:160`, where the same three cases are handled inline, and `:186`
 * `ensureStream()` for what the third one triggers.
 */
object McpPostBody {

    fun classify(contentType: String, body: String): McpPostAnswer = when {
        contentType.contains("text/event-stream", ignoreCase = true) -> McpPostAnswer.STREAM_BODY
        body.isBlank() -> McpPostAnswer.STANDING_STREAM
        body.trim().startsWith("{") -> McpPostAnswer.INLINE_JSON
        else -> McpPostAnswer.UNREADABLE
    }
}

/**
 * Reads a server-sent event stream to its end, handing every frame to [onFrame].
 *
 * Reference: OmniAndroid `mcp/McpTransport.kt:168` `readStreamUntilAnswer`, whose loop this is, and `:206`
 * `pending.dispatch(message)` for what the caller does with each frame. The source is a line supplier rather
 * than a socket so the loop — the part where a frame gets split wrongly or an answer goes to the wrong
 * waiter — can be tested without a server.
 */
object McpStreamLoop {

    fun pump(nextLine: () -> String?, onFrame: (SseFrame) -> Unit) {
        val parser = SseFrameParser()
        while (true) {
            val line = nextLine() ?: break
            val frame = parser.line(line) ?: continue
            onFrame(frame)
        }
    }
}

/**
 * One way of getting a JSON-RPC message to a server and an answer back.
 *
 * Reference: OmniAndroid `mcp/McpTransport.kt:28` `interface McpTransport`.
 */
interface McpTransport {
    suspend fun send(message: JSONObject): JSONObject?
    fun sessionId(): String? = null
    suspend fun close() {}
}
