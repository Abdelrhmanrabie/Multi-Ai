package com.multiai.browser

import com.multiai.browser.scraper.BingSearchParser
import com.multiai.browser.scraper.InPageStep
import com.multiai.browser.scraper.InPageStopReason
import com.multiai.browser.scraper.InPageToolRun
import com.multiai.browser.scraper.InPageTools
import com.multiai.browser.scraper.PageContextTool
import com.multiai.browser.scraper.ToolCall
import com.multiai.browser.scraper.WebSearchFetch
import com.multiai.browser.scraper.WebSearchTool
import com.multiai.browser.scraper.WebSearchTransport
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The web search tool, with no network.
 *
 * Every test here answers with a stubbed page, which is the only way the failure paths get exercised: a bot
 * check, a refusal, an empty body and a page with no results are all things a real engine does on a bad day,
 * and none of them may look like "no results" to the model reading the answer.
 */
class WebSearchToolTest {

    /** Records what the tool handed the transport, and answers with whatever the test wants. */
    private class StubTransport(private val answer: WebSearchFetch) : WebSearchTransport {
        var lastQuery: String? = null
        var calls: Int = 0

        override suspend fun search(encodedQuery: String): WebSearchFetch {
            lastQuery = encodedQuery
            calls++
            return answer
        }
    }

    private fun block(title: String, url: String, snippet: String): String =
        "<li class=\"b_algo\" data-id iid=SERP.1><h2><a target=\"_blank\" href=\"$url\">$title</a></h2>" +
            "<div class=\"b_caption\"><p class=\"b_lineclamp2\">$snippet</p></div></li>"

    private fun page(vararg blocks: String): String =
        "<html><body><ol id=\"b_results\">" + blocks.joinToString("") + "</ol></body></html>"

    private val oneResult = page(
        block(
            title = "Multi &amp; friends",
            url = "https://getmulti.ai/",
            snippet = "Multi puts <strong>300+</strong> models to work."
        )
    )

    // 1. The query never reaches the network raw.
    @Test
    fun aQueryIsEncodedBeforeItReachesTheNetwork() = runBlocking {
        val transport = StubTransport(WebSearchFetch(200, oneResult))
        val tool = WebSearchTool(transport)

        val result = tool.execute(
            ToolCall(
                id = "1",
                name = WebSearchTool.NAME,
                argumentsJson = """{"query":"best ai & browsers/2026"}"""
            )
        )

        assertTrue(result.ok)
        val sent = transport.lastQuery.orEmpty()
        assertTrue("no raw spaces may survive", !sent.contains(" "))
        assertTrue("the ampersand must be escaped, or it becomes a second parameter", sent.contains("%26"))
        assertTrue("the slash must be escaped", sent.contains("%2F"))
        assertTrue(sent.contains("best+ai"))
    }

    // 2. A query that is not a string, or is empty, is refused without any search happening.
    @Test
    fun aNonStringOrEmptyQueryIsRefusedWithoutASearch() = runBlocking {
        val transport = StubTransport(WebSearchFetch(200, oneResult))
        val tool = WebSearchTool(transport)

        val notAString = tool.execute(
            ToolCall(id = "1", name = WebSearchTool.NAME, argumentsJson = """{"query": 42}""")
        )
        assertFalse(notAString.ok)
        assertEquals("bad_arguments", notAString.error)

        val empty = tool.execute(
            ToolCall(id = "2", name = WebSearchTool.NAME, argumentsJson = """{"query":"   "}""")
        )
        assertFalse(empty.ok)
        assertEquals("empty_query", empty.error)

        assertEquals("nothing may be fetched for a refused query", 0, transport.calls)
    }

    // 3. A stubbed page parses into at most five results, cleaned for a model to read.
    @Test
    fun aStubbedResultPageParsesIntoAtMostFiveResults() = runBlocking {
        val many = page(
            *(1..7).map { n ->
                block(title = "Result $n", url = "https://example.com/$n", snippet = "Snippet $n")
            }.toTypedArray()
        )
        val tool = WebSearchTool(StubTransport(WebSearchFetch(200, many)))

        val result = tool.execute(
            ToolCall(id = "1", name = WebSearchTool.NAME, argumentsJson = """{"query":"anything"}""")
        )

        assertTrue(result.ok)
        val payload = JSONObject(result.text)
        val results = payload.getJSONArray("results")
        assertEquals(5, results.length())
        assertEquals("Result 1", results.getJSONObject(0).getString("title"))
        assertEquals("https://example.com/1", results.getJSONObject(0).getString("url"))
        assertEquals("Snippet 1", results.getJSONObject(0).getString("snippet"))

        // Entities decoded and tags gone: this is what a model reads, not markup.
        val cleaned = BingSearchParser.parse(oneResult, 5).first()
        assertEquals("Multi & friends", cleaned.title)
        assertEquals("Multi puts 300+ models to work.", cleaned.snippet)
    }

    // 4. The wrapper is the fragile half, so all three shapes are pinned, and an unknown one is kept, not dropped.
    @Test
    fun theWrapperIsUnwrappedInThreeShapes() {
        // The real shape, base64url of https://example.com/page
        val plain = BingSearchParser.unwrapUrl(
            "https://www.bing.com/ck/a?!&&p=42fc58da&ptn=3&ver=2&u=a1aHR0cHM6Ly9leGFtcGxlLmNvbS9wYWdl&ntb=1"
        )
        assertEquals("https://example.com/page", plain.first)
        assertFalse(plain.second)

        // The same, with parameters in front of and behind the wrapped address.
        val surrounded = BingSearchParser.unwrapUrl(
            "https://www.bing.com/ck/a?fclid=16a022af&u=a1aHR0cHM6Ly9leGFtcGxlLmNvbS9wYWdl&ntb=1&hsh=4"
        )
        assertEquals("https://example.com/page", surrounded.first)
        assertFalse(surrounded.second)

        // No wrapper at all.
        val direct = BingSearchParser.unwrapUrl("https://example.com/page")
        assertEquals("https://example.com/page", direct.first)
        assertFalse(direct.second)

        // A wrapper shape we do not know: keep the link and say so rather than losing the result.
        val unknown = BingSearchParser.unwrapUrl("https://www.bing.com/ck/a?foo=bar")
        assertEquals("https://www.bing.com/ck/a?foo=bar", unknown.first)
        assertTrue(unknown.second)
    }

    // 5. A bot check is a named failure, not an empty success.
    @Test
    fun aChallengePageIsANamedFailure() = runBlocking {
        val tool = WebSearchTool(
            StubTransport(WebSearchFetch(200, "<html><title>Verifying your browser</title></html>"))
        )

        val result = tool.execute(
            ToolCall(id = "1", name = WebSearchTool.NAME, argumentsJson = """{"query":"anything"}""")
        )

        assertFalse(result.ok)
        assertEquals("captcha", result.error)
        assertTrue(result.text.contains("\"code\":\"captcha\""))
    }

    // 6. Refusal, throttling and an empty body each get their own name.
    @Test
    fun refusalThrottlingAndAnEmptyBodyAreThreeDifferentFailures() = runBlocking {
        suspend fun runWith(status: Int, body: String): com.multiai.browser.scraper.ToolResult =
            WebSearchTool(StubTransport(WebSearchFetch(status, body))).execute(
                ToolCall(id = "1", name = WebSearchTool.NAME, argumentsJson = """{"query":"x"}""")
            )

        assertEquals("refused", runWith(403, "no").error)
        assertEquals("rate_limited", runWith(429, "slow down").error)
        assertEquals("empty_body", runWith(200, "   ").error)
        assertEquals("unavailable", runWith(503, "down").error)
    }

    // 7. A page that simply has no results says so, and says it differently from the failures above.
    @Test
    fun aPageWithNoResultsIsNoResults() = runBlocking {
        val tool = WebSearchTool(StubTransport(WebSearchFetch(200, "<html><body>Nothing here.</body></html>")))

        val result = tool.execute(
            ToolCall(id = "1", name = WebSearchTool.NAME, argumentsJson = """{"query":"nothing at all"}""")
        )

        assertFalse(result.ok)
        assertEquals("no_results", result.error)
    }

    // 8. Both tools are advertised, and the run accepts either by name.
    @Test
    fun thePreambleAdvertisesBothToolsAndTheRunAcceptsEitherName() {
        val pageContext = com.multiai.browser.scraper.ToolDefinition(
            name = PageContextTool.NAME,
            description = "Read the address and title of the chat this page is receiving a transfer from.",
            parametersJson = """{"type":"object","properties":{},"additionalProperties":false}"""
        )
        val search = WebSearchTool(StubTransport(WebSearchFetch(200, oneResult))).definition

        val preamble = InPageTools.renderPreamble(listOf(pageContext, search))

        assertTrue(preamble.contains("`page_context()`"))
        assertTrue(preamble.contains("`web_search(query)`"))
        assertTrue("only the tools handed in are advertised", !preamble.contains("shell_exec"))

        val run = InPageToolRun(setOf(PageContextTool.NAME, WebSearchTool.NAME))
        val step = run.next(
            """
            ```multiai
            {"id": "1", "tool": "web_search", "args": {"query": "multi ai"}}
            ```
            """.trimIndent()
        )

        assertTrue(step is InPageStep.RunTool)
        assertEquals(WebSearchTool.NAME, (step as InPageStep.RunTool).call.name)
        assertEquals("""{"query":"multi ai"}""", step.call.argumentsJson)
    }

    // 9. A name outside the run's tools is still refused, whatever the preamble said.
    @Test
    fun anUnknownToolNameIsStillRefused() {
        val run = InPageToolRun(setOf(PageContextTool.NAME, WebSearchTool.NAME))

        val step = run.next(
            """
            ```multiai
            {"id": "1", "tool": "shell_exec", "args": {"cmd": "ls"}}
            ```
            """.trimIndent()
        )

        assertTrue(step is InPageStep.End)
        assertEquals(InPageStopReason.UNKNOWN_TOOL, (step as InPageStep.End).reason)
    }

    // 10. The payload has a hard cap, because a 50KB answer eats the context it was meant to help.
    @Test
    fun thePayloadStaysUnderItsCap() = runBlocking {
        val long = "x".repeat(500)
        val many = page(*(1..5).map { n -> block("Result $n", "https://example.com/$n", long) }.toTypedArray())
        val tool = WebSearchTool(StubTransport(WebSearchFetch(200, many)), maxPayloadChars = 1200)

        val result = tool.execute(
            ToolCall(id = "1", name = WebSearchTool.NAME, argumentsJson = """{"query":"anything"}""")
        )

        assertTrue(result.ok)
        assertTrue("payload was " + result.text.length, result.text.length <= 1200)
        val kept = JSONObject(result.text).getJSONArray("results").length()
        assertTrue("at least the first result must survive the cap", kept >= 1)
    }

    // 11. The wrapper flag reaches the model, so it can see why a link looks like a redirect.
    @Test
    fun aWrappedLinkIsFlaggedInThePayload() = runBlocking {
        val wrapped = page(
            block("Wrapped", "https://www.bing.com/ck/a?foo=bar", "snippet")
        )
        val tool = WebSearchTool(StubTransport(WebSearchFetch(200, wrapped)))

        val result = tool.execute(
            ToolCall(id = "1", name = WebSearchTool.NAME, argumentsJson = """{"query":"anything"}""")
        )

        assertTrue(result.ok)
        val first = JSONObject(result.text).getJSONArray("results").getJSONObject(0)
        assertEquals("https://www.bing.com/ck/a?foo=bar", first.getString("url"))
        assertTrue(first.getBoolean("wrapped_link"))
    }
}
