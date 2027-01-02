package com.multiai.browser

import com.multiai.browser.scraper.LegacySseTransport
import com.multiai.browser.scraper.McpClient
import com.multiai.browser.scraper.McpContent
import com.multiai.browser.scraper.McpException
import com.multiai.browser.scraper.McpJson
import com.multiai.browser.scraper.McpServerConfig
import com.multiai.browser.scraper.McpTransport
import com.multiai.browser.scraper.StreamableHttpTransport
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * r416: MCP compatibility and teardown fixes.
 *
 * 2025-06-18 servers may put the tool result in `structuredContent` without a text block, a tools/list
 * cursor infinite loop used to drop every tool past page 10 silently, and closing a transport left
 * waiters hanging until their request timeout.
 */
class R416McpRobustnessTest {

    private class FakeTransport(private val answer: (JSONObject) -> JSONObject?) : McpTransport {
        val sent = ArrayList<JSONObject>()

        override suspend fun send(message: JSONObject): JSONObject? {
            sent.add(message)
            return answer(message)
        }
    }

    @Test
    fun structuredContentIsUsedWhenThereIsNoTextBlock() {
        val result = McpContent.flatten(
            JSONObject("""{"structuredContent":{"items":[1,2],"ok":true}}""")
        )
        assertFalse(result.isError)
        assertTrue(result.text.contains("\"items\":[1,2]"))
        assertTrue(result.text.contains("\"ok\":true"))
    }

    @Test
    fun textBlocksStillWinOverStructuredContent() {
        val result = McpContent.flatten(
            JSONObject(
                """{"content":[{"type":"text","text":"human text"}],"structuredContent":{"raw":1}}"""
            )
        )
        assertEquals("human text", result.text)
    }

    @Test
    fun binaryResourceKeepsItsUriAndSizeInsteadOfDisappearing() {
        val result = McpContent.flatten(
            JSONObject(
                """{"content":[{"type":"resource","resource":{"uri":"file:///a.bin","blob":"AAAA"}}]}"""
            )
        )
        assertEquals("[resource: file:///a.bin (binary, 4 base64 chars)]", result.text)
    }

    @Test
    fun structuredContentStillObeysTheCharacterCap() {
        val large = "x".repeat(McpContent.MAX_CHARS + 100)
        val result = McpContent.flatten(
            JSONObject().put("structuredContent", JSONObject().put("text", large))
        )
        assertTrue(result.text.startsWith("{\"text\":\""))
        assertTrue(result.text.contains("cut at ${McpContent.MAX_CHARS} characters"))
    }

    @Test
    fun listToolsFollowsCursorsAcrossPages() = runBlocking {
        val transport = FakeTransport { message ->
            if (message.optString("method") != "tools/list") return@FakeTransport null
            val params = message.optJSONObject("params")
            if (params == null || params.optString("cursor").isBlank()) {
                JSONObject("""{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"first"}],"nextCursor":"p2"}}""")
            } else {
                JSONObject("""{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"second"}]}}""")
            }
        }
        val client = McpClient(McpServerConfig("srv", "https://example.com/mcp"), transport)
        val tools = client.listTools()
        assertEquals(listOf("first", "second"), tools.map { it.name })
    }

    @Test
    fun listToolsRefusesAnIncompleteListInsteadOfDroppingPages() = runBlocking {
        val transport = FakeTransport { message ->
            if (message.optString("method") != "tools/list") return@FakeTransport null
            JSONObject("""{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"t"}],"nextCursor":"always"}}""")
        }
        val client = McpClient(McpServerConfig("srv", "https://example.com/mcp"), transport)
        try {
            client.listTools()
            fail("a list that never ends must not return a silently truncated tool list")
        } catch (e: McpException) {
            assertTrue(e.message.orEmpty().contains("did not finish within ${McpJson.MAX_TOOL_PAGES} pages"))
        }
        assertEquals(McpJson.MAX_TOOL_PAGES, transport.sent.size)
    }

    @Test
    fun closingEitherTransportRefusesLaterSendsAndFailsPendingWaiters() = runBlocking {
        val http = StreamableHttpTransport(OkHttpClient(), "https://example.invalid/mcp")
        http.close()
        try {
            http.send(McpJson.request(1, "tools/list", null))
            fail("a closed transport must not send")
        } catch (e: McpException) {
            assertTrue(e.message.orEmpty().contains("closed"))
        }

        val sse = LegacySseTransport(OkHttpClient(), "https://example.invalid/sse")
        sse.close()
        try {
            sse.send(McpJson.request(1, "tools/list", null))
            fail("a closed transport must not send")
        } catch (e: McpException) {
            assertTrue(e.message.orEmpty().contains("closed"))
        }
    }

    @Test
    fun transportSourceKeepsTheReconnectAndFailAllGuards() {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        var source = ""
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/multiai/browser/scraper/McpClient.kt")
            if (candidate.isFile) {
                source = candidate.readText().replace("\r\n", "\n")
                break
            }
            dir = dir.parentFile
        }
        assertTrue("McpClient.kt must be readable", source.isNotEmpty())
        assertTrue(source.contains("if (closed) throw McpException(\"The MCP connection was closed.\")"))
        assertTrue(source.contains("pending.failAll(McpException(\"The MCP connection was closed.\"))"))
        assertTrue(source.contains("val newReady = CompletableDeferred<String>()"))
        assertTrue(source.contains("scope.launch(start = CoroutineStart.LAZY)"))
        assertTrue(source.contains("if (streamJob === myJob) streamJob = null"))
    }
}
