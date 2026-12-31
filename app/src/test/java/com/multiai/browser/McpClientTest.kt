package com.multiai.browser

import com.multiai.browser.scraper.McpClient
import com.multiai.browser.scraper.McpContent
import com.multiai.browser.scraper.McpException
import com.multiai.browser.scraper.McpJson
import com.multiai.browser.scraper.McpPendingCalls
import com.multiai.browser.scraper.McpPostAnswer
import com.multiai.browser.scraper.McpPostBody
import com.multiai.browser.scraper.McpStreamLoop
import com.multiai.browser.scraper.McpServerConfig
import com.multiai.browser.scraper.McpToolInfo
import com.multiai.browser.scraper.McpTools
import com.multiai.browser.scraper.McpTransport
import com.multiai.browser.scraper.McpTransportKind
import com.multiai.browser.scraper.PageContextSource
import com.multiai.browser.scraper.PageContextTool
import com.multiai.browser.scraper.SseFrameParser
import com.multiai.browser.scraper.ToolCallPolicy
import com.multiai.browser.scraper.ToolPolicyDecision
import com.multiai.browser.scraper.ToolPermissionLevel
import com.multiai.browser.scraper.ToolRegistry
import com.multiai.browser.scraper.ToolSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * R05a: the MCP client, without a network.
 *
 * The transports themselves need a server; everything above them does not, and that is where the mistakes
 * live: a frame split wrongly, an answer delivered to the wrong waiter, a tool that reaches the approval gate
 * looking different from the built-in one. The fake transport here is the whole point of [McpTransport] being
 * an interface.
 *
 * Every test would have failed before this round: none of these types existed.
 */
class McpClientTest {

    private class FakeTransport(private val answer: (JSONObject) -> JSONObject?) : McpTransport {
        val sent = ArrayList<JSONObject>()

        override suspend fun send(message: JSONObject): JSONObject? {
            sent.add(message)
            return answer(message)
        }
    }

    @Test
    fun aFrameEndsOnABlankLineAndJoinsItsDataLines() {
        val parser = SseFrameParser()
        assertNull(parser.line(": keepalive"))
        assertNull(parser.line("event: message"))
        assertNull(parser.line("data: {\"a\":1,"))
        assertNull(parser.line("data: \"b\":2}"))
        val frame = parser.line("")
        assertEquals("message", frame?.event)
        assertEquals("{\"a\":1,\n\"b\":2}", frame?.data)
    }

    @Test
    fun anAnswerReachesTheWaiterForItsOwnIdEvenWhenItArrivesOutOfOrder() = runBlocking {
        val pending = McpPendingCalls()
        val first = pending.register("1")
        val second = pending.register("2")

        assertTrue(pending.dispatch(JSONObject("""{"jsonrpc":"2.0","id":2,"result":{"which":"second"}}""")))
        assertFalse("the first request is still waiting", first.isCompleted)
        assertTrue(second.isCompleted)
        assertEquals("second", second.await().getJSONObject("result").getString("which"))

        assertTrue(pending.dispatch(JSONObject("""{"jsonrpc":"2.0","id":1,"result":{"which":"first"}}""")))
        assertEquals("first", first.await().getJSONObject("result").getString("which"))

        assertFalse("a notification answers nobody", pending.dispatch(JSONObject("""{"jsonrpc":"2.0","method":"notifications/progress"}""")))
        assertEquals(0, pending.size)
    }

    @Test
    fun failingEveryWaiterIsWhatStopsAHungCall() = runBlocking {
        val pending = McpPendingCalls()
        val waiting = pending.register("7")

        pending.failAll(McpException("the stream died"))

        assertTrue(waiting.isCompleted)
        val error = runCatching { waiting.await() }.exceptionOrNull()
        assertTrue(error is McpException)
    }

    @Test
    fun aJsonRpcRequestCarriesAnIdAndANotificationDoesNot() {
        val request = McpJson.request(3, "tools/list", null)
        assertEquals("2.0", request.getString("jsonrpc"))
        assertEquals("3", McpJson.idOf(request))
        val notification = McpJson.notification("notifications/initialized", null)
        assertFalse(notification.has("id"))
        assertNull(McpJson.idOf(notification))
        val error = McpJson.errorOf(JSONObject("""{"id":1,"error":{"code":-32601,"message":"no such method"}}"""))
        assertEquals(-32601, error?.code)
        assertEquals("no such method", error?.message)
    }

    @Test
    fun theHandshakeThenTheListingThenTheCall() = runBlocking {
        val transport = FakeTransport { message ->
            when (message.optString("method")) {
                "initialize" -> JSONObject("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26","capabilities":{}}}""")
                "notifications/initialized" -> null
                "tools/list" -> JSONObject(
                    """{"jsonrpc":"2.0","id":2,"result":{"tools":[
                        {"name":"search","description":"Search the web","inputSchema":{"type":"object","properties":{"q":{"type":"string"}}}},
                        {"name":"","description":"nameless, must be dropped"}
                    ]}}"""
                )
                "tools/call" -> JSONObject(
                    """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"found it"}],"isError":false}}"""
                )
                else -> null
            }
        }
        val client = McpClient(McpServerConfig("srv", "https://example.com/mcp"), transport)

        client.connect()
        val tools = client.listTools()
        val result = client.callTool("search", JSONObject().put("q", "multi ai"))

        assertEquals(listOf("initialize", "notifications/initialized", "tools/list", "tools/call"), transport.sent.map { it.optString("method") })
        assertEquals(1, tools.size)
        assertEquals("search", tools[0].name)
        assertTrue(tools[0].inputSchemaJson.contains("\"q\""))
        assertEquals("found it", result.text)
        assertFalse(result.isError)
    }

    @Test
    fun aToolFromAServerReachesTheApprovalGateExactlyLikeTheBuiltInOne() {
        val client = McpClient(McpServerConfig("srv", "https://example.com/mcp"), FakeTransport { null })
        val registry = McpTools.registryFor(
            client,
            listOf(McpToolInfo(name = "search", description = "Search the web", inputSchemaJson = """{"type":"object"}"""))
        )
        val builtIn = ToolRegistry.EMPTY.with(PageContextTool(PageContextSource { null }))

        assertEquals(
            ToolPolicyDecision.ASK_USER,
            ToolCallPolicy.verdictFor(ToolPermissionLevel.ASK, "search", registry).decision
        )
        assertEquals(
            ToolPolicyDecision.ASK_USER,
            ToolCallPolicy.verdictFor(ToolPermissionLevel.ASK, PageContextTool.NAME, builtIn).decision
        )
        assertEquals(
            ToolPolicyDecision.REFUSE,
            ToolCallPolicy.verdictFor(ToolPermissionLevel.ASK, "not-a-tool", registry).decision
        )
        assertEquals(ToolSource.MCP, registry.executorFor("search")?.definition?.source)
        assertEquals(ToolSource.BUILTIN, builtIn.executorFor(PageContextTool.NAME)?.definition?.source)
    }

    @Test
    fun stdioIsRefusedWithTheReasonRatherThanSilentlyUnsupported() {
        val config = McpServerConfig("local", "stdio://thing", McpTransportKind.STDIO)
        try {
            McpClient.transportFor(OkHttpClient(), config)
            fail("stdio must not produce a transport in this build")
        } catch (e: McpException) {
            assertTrue(e.message.orEmpty().contains("not supported in this build yet"))
        }
    }

    @Test
    fun aBlankBodyMeansTheAnswerIsComingOnTheStandingStream() {
        assertEquals(McpPostAnswer.STANDING_STREAM, McpPostBody.classify("", ""))
        assertEquals(McpPostAnswer.STANDING_STREAM, McpPostBody.classify("application/json", "   "))
        assertEquals(
            McpPostAnswer.INLINE_JSON,
            McpPostBody.classify("application/json", "{\"id\":1,\"result\":{}}")
        )
        assertEquals(McpPostAnswer.STREAM_BODY, McpPostBody.classify("text/event-stream", "data: {}"))
        assertEquals(McpPostAnswer.UNREADABLE, McpPostBody.classify("text/plain", "hello"))
    }

    @Test
    fun anAnswerThatArrivesOnTheStandingStreamReachesItsOwnWaiter() = runBlocking {
        val pending = McpPendingCalls()
        val waiting = pending.register("9")
        val frames = listOf(
            ": keepalive",
            "event: message",
            "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{}}",
            "",
            "data: {\"jsonrpc\":\"2.0\",\"id\":9,\"result\":{\"from\":\"stream\"}}",
            ""
        )
        val lines = frames.iterator()

        McpStreamLoop.pump(
            nextLine = { if (lines.hasNext()) lines.next() else null },
            onFrame = { frame -> McpJson.parse(frame.data)?.let { parsed -> pending.dispatch(parsed) } }
        )

        assertTrue(waiting.isCompleted)
        assertEquals("stream", waiting.await().getJSONObject("result").getString("from"))
    }

    @Test
    fun anErrorResultIsFlattenedIntoTextTheModelCanRead() {
        val result = McpContent.flatten(
            JSONObject("""{"isError":true,"content":[{"type":"text","text":"rate limited"},{"type":"image","mimeType":"image/png"}]}""")
        )

        assertTrue(result.isError)
        assertEquals("rate limited\n[image: image/png]", result.text)
    }
}
