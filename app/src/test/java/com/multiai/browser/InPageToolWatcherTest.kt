package com.multiai.browser

import com.multiai.browser.scraper.InPageAbandonReason
import com.multiai.browser.scraper.InPageStopReason
import com.multiai.browser.scraper.InPageToolWatcher
import com.multiai.browser.scraper.InPageWatchOutcome
import com.multiai.browser.scraper.PageAddress
import com.multiai.browser.scraper.PageContext
import com.multiai.browser.scraper.PageContextSource
import com.multiai.browser.scraper.PageContextTool
import com.multiai.browser.scraper.ToolCall
import com.multiai.browser.scraper.ToolDefinition
import com.multiai.browser.scraper.ToolExecutor
import com.multiai.browser.scraper.ToolResult
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The handoff watch, with no WebView, no page and no clock.
 *
 * Every outside thing the watcher touches is a lambda, so this file can say exactly what the page did and when:
 * the bubbles are a list the test owns, the clock only moves when the watcher sleeps, and typing is a counter.
 * That is the only way to test the property that matters — a page that was already showing an answer before the
 * handoff must never have that answer run as if the model had just asked for it.
 */
class InPageToolWatcherTest {

    private class Ticker {
        var now: Long = 0L
    }

    private class FakeTool(private val text: String) : ToolExecutor {
        var runs: Int = 0

        override val definition: ToolDefinition = ToolDefinition(
            name = PageContextTool.NAME,
            description = "test tool",
            parametersJson = """{"type":"object","properties":{}}"""
        )

        override suspend fun execute(call: ToolCall): ToolResult {
            runs++
            return ToolResult(callId = call.id, name = call.name, ok = true, text = text)
        }
    }

    private fun request(number: Int): String = """
        ```multiai
        {"id": "$number", "tool": "page_context", "args": {}}
        ```
    """.trimIndent()

    // 1. The baseline is the whole safety property: what was on the page before the handoff is never run.
    @Test
    fun aTurnThatWasAlreadyOnThePageIsNeverRun() = runBlocking {
        val ticker = Ticker()
        val tool = FakeTool("""{"url":"u","title":"t"}""")
        var typed = 0
        val before = listOf(request(1), "An answer from before the handoff.")

        val outcome = InPageToolWatcher(tools = listOf(tool), maxWaitMs = 20_000L).watch(
            baseline = before,
            readBubbles = { before },
            typeMessage = { typed++; true },
            now = { ticker.now },
            sleep = { ticker.now += it }
        )

        assertTrue(outcome is InPageWatchOutcome.Abandoned)
        assertEquals(InPageAbandonReason.TIMEOUT, (outcome as InPageWatchOutcome.Abandoned).reason)
        assertEquals(0, tool.runs)
        assertEquals(0, typed)
    }

    // 2. A request on a turn that appeared after the baseline runs the tool and types exactly one result.
    @Test
    fun aRequestOnANewTurnRunsTheToolAndTypesOneResult() = runBlocking {
        val ticker = Ticker()
        val tool = FakeTool(
            """{"origin":"https://source.example","title":"Source chat"}"""
        )
        val before = listOf("An answer from before the handoff.")
        // The baseline is what was on the page before the handoff; the model's request arrives after it.
        var bubbles = before + request(1)
        val typed = mutableListOf<String>()

        val outcome = InPageToolWatcher(tools = listOf(tool), maxWaitMs = 60_000L).watch(
            baseline = before,
            readBubbles = { bubbles },
            typeMessage = { message ->
                typed.add(message)
                // The user presses Send; the page answers with ordinary text.
                bubbles = bubbles + "Here is the summary you asked for."
                true
            },
            now = { ticker.now },
            sleep = { ticker.now += it }
        )

        assertTrue(outcome is InPageWatchOutcome.Stopped)
        assertEquals(InPageStopReason.ANSWERED, (outcome as InPageWatchOutcome.Stopped).reason)
        assertEquals(1, tool.runs)
        assertEquals(1, typed.size)
        assertTrue(typed[0].contains("```" + "multiai-result"))
        assertTrue(typed[0].contains("tool: page_context"))
        assertTrue(typed[0].contains("https://source.example"))
        assertTrue(typed[0].contains("Source chat"))
    }

    // 3. A second handoff stops the first watch, whatever it was doing.
    @Test
    fun aSecondHandoffCancelsTheWatch() = runBlocking {
        val ticker = Ticker()
        val tool = FakeTool("""{"url":"u","title":"t"}""")
        var typed = 0
        val bubbles = listOf("An answer from before the handoff.")

        val outcome = InPageToolWatcher(tools = listOf(tool)).watch(
            baseline = bubbles,
            readBubbles = { bubbles },
            typeMessage = { typed++; true },
            // The app bumps its token; from the watcher's side that is just this becoming true.
            isCancelled = { ticker.now > 0L },
            now = { ticker.now },
            sleep = { ticker.now += it }
        )

        assertTrue(outcome is InPageWatchOutcome.Abandoned)
        assertEquals(InPageAbandonReason.CANCELLED, (outcome as InPageWatchOutcome.Abandoned).reason)
        assertEquals(0, tool.runs)
        assertEquals(0, typed)
    }

    // 4. The ceiling from the protocol holds here too: two runs, two results, then it stops and says why.
    @Test
    fun theThirdRequestStopsTheWatch() = runBlocking {
        val ticker = Ticker()
        val tool = FakeTool("""{"origin":"https://source.example","title":"t"}""")
        val before = listOf("An answer from before the handoff.")
        var bubbles = before + request(1)
        var typed = 0

        val outcome = InPageToolWatcher(tools = listOf(tool), maxWaitMs = 120_000L).watch(
            baseline = before,
            readBubbles = { bubbles },
            typeMessage = {
                typed++
                bubbles = bubbles + request(typed + 1)
                true
            },
            now = { ticker.now },
            sleep = { ticker.now += it }
        )

        assertTrue(outcome is InPageWatchOutcome.Stopped)
        assertEquals(InPageStopReason.EXCHANGE_LIMIT, (outcome as InPageWatchOutcome.Stopped).reason)
        assertEquals(2, tool.runs)
        assertEquals(2, typed)
    }

    // 5. A reply that is still arriving is not read: a half-typed block is not a request.
    @Test
    fun aTurnThatIsStillChangingIsNotRead() = runBlocking {
        val ticker = Ticker()
        val tool = FakeTool("""{"url":"u","title":"t"}""")
        var step = 0

        val outcome = InPageToolWatcher(tools = listOf(tool), maxWaitMs = 20_000L).watch(
            baseline = emptyList(),
            readBubbles = { step++; listOf("The answer so far, part " + step) },
            typeMessage = { fail("nothing should have been typed"); true },
            now = { ticker.now },
            sleep = { ticker.now += it }
        )

        assertTrue(outcome is InPageWatchOutcome.Abandoned)
        assertEquals(InPageAbandonReason.TIMEOUT, (outcome as InPageWatchOutcome.Abandoned).reason)
        assertEquals(0, tool.runs)
    }

    // 6. The source-chat correction: the result says which page it read, and never more of its address than
    // the origin.
    @Test
    fun theSourceChatResultSaysWhichPageItIsAndOnlyItsSite() = runBlocking {
        val sourceTool = PageContextTool(
            source = PageContextSource {
                PageContext(
                    url = "https://source.example/chat/68f1a2b3?thread=9",
                    title = "Source chat",
                    note = PageContextTool.SOURCE_CHAT_NOTE,
                    providerLabel = "Source"
                )
            },
            description = PageContextTool.SOURCE_CHAT_DESCRIPTION
        )

        val result = sourceTool.execute(ToolCall(id = "1", name = PageContextTool.NAME))
        val payload = JSONObject(result.text)

        assertEquals("https://source.example", payload.getString("origin"))
        assertFalse("no conversation path may leave the app", payload.has("url"))
        assertFalse("the raw text must not carry the path either", result.text.contains("/chat/68f1a2b3"))
        assertEquals("Source", payload.getString("provider"))
        assertEquals(PageContextTool.SOURCE_CHAT_NOTE, payload.getString("note"))
        assertTrue(sourceTool.definition.description.contains("transfer from"))
        assertFalse(sourceTool.definition.description.contains("page the user has open"))
    }

    // 7. The full address is behind its own switch, and only there.
    @Test
    fun theFullAddressIsOnlyThereWhenAskedFor() = runBlocking {
        val withFull = PageContextTool(
            PageContextSource {
                PageContext(url = "https://chatgpt.com/c/68f1a2b3", title = "t", includeFullUrl = true)
            }
        )

        val payload = JSONObject(withFull.execute(ToolCall(id = "1", name = PageContextTool.NAME)).text)

        assertEquals("https://chatgpt.com", payload.getString("origin"))
        assertEquals("https://chatgpt.com/c/68f1a2b3", payload.getString("url"))
    }

    // 8. The origin is the scheme, the host and the port, and nothing else.
    @Test
    fun theOriginIsTheSiteAndNothingMore() {
        assertEquals("https://chatgpt.com", PageAddress.originOf("https://chatgpt.com/c/68f1a2b3?x=1#y"))
        assertEquals("https://claude.ai", PageAddress.originOf("https://claude.ai/chat/abc"))
        assertEquals("http://localhost:8080", PageAddress.originOf("http://localhost:8080/chat/1"))
        assertEquals("", PageAddress.originOf("about:blank"))
        assertEquals("", PageAddress.originOf(""))
        assertEquals("", PageAddress.originOf("not an address"))
    }

    // 9. With the watch armed, the target leaving its provider ends the run and types nothing.
    @Test
    fun navigatingTheTargetEndsTheRunAndTypesNothing() = runBlocking {
        val ticker = Ticker()
        val tool = FakeTool("""{"origin":"https://source.example","title":"t"}""")
        val before = listOf("An answer from before the handoff.")
        var bubbles = before + request(1)
        var typed = 0

        val outcome = InPageToolWatcher(tools = listOf(tool), maxWaitMs = 60_000L).watch(
            baseline = before,
            readBubbles = { bubbles },
            typeMessage = {
                typed++
                bubbles = bubbles + request(1)
                true
            },
            // The user navigated the target tab away after the first result was typed.
            pageChanged = { typed > 0 },
            now = { ticker.now },
            sleep = { ticker.now += it }
        )

        assertTrue(outcome is InPageWatchOutcome.Abandoned)
        assertEquals(InPageAbandonReason.PAGE_CHANGED, (outcome as InPageWatchOutcome.Abandoned).reason)
        // The first exchange was legitimate and went through; the run then stopped instead of typing a second
        // result into a page that is no longer the one the user agreed to.
        assertEquals(1, typed)
        assertEquals(1, tool.runs)
    }
}
