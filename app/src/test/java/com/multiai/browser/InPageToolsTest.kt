package com.multiai.browser

import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.scraper.InPageStep
import com.multiai.browser.scraper.InPageStopReason
import com.multiai.browser.scraper.InPageToolRun
import com.multiai.browser.scraper.InPageTools
import com.multiai.browser.scraper.PageContext
import com.multiai.browser.scraper.PageContextSource
import com.multiai.browser.scraper.PageContextTool
import com.multiai.browser.scraper.ToolCall
import com.multiai.browser.scraper.ToolDefinition
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The in-page tool protocol, on its own.
 *
 * Everything here runs without a WebView, a page or a provider: the protocol is text in, text out, and the
 * run's ceiling is a counter. That is the point of putting it in its own file - the part that decides whether
 * the app types a preamble, runs a tool, or stops is testable without any of the machinery that makes it
 * dangerous.
 */
class InPageToolsTest {

    private val tool = ToolDefinition(
        name = PageContextTool.NAME,
        description = "Read the address and title of the page the user has open in the active tab.",
        parametersJson = """{"type":"object","properties":{},"additionalProperties":false}"""
    )

    private val userMessage = "Summarise this conversation in five bullets."

    // 1. Off is the old message, byte for byte.
    @Test
    fun switchOffTypesTheSameBytesItAlwaysDid() {
        val typed = InPageTools.composeOutgoing(userMessage, enabled = false, tool = tool)

        assertEquals(userMessage, typed)
        assertFalse(typed.contains(InPageTools.PREAMBLE_HEADING))
        assertFalse(typed.contains(InPageTools.CALL_TAG))
    }

    // 1b. And the switch a fresh install starts with is off.
    @Test
    fun aFreshInstallHasTheSwitchOff() {
        assertFalse(CompressionSettings().inPageToolsEnabled)
    }

    // 2. On is the preamble, then the user's own words, unchanged and in front of the model where he can see them.
    @Test
    fun switchOnPutsThePreambleInFrontAndLeavesTheMessageAlone() {
        val typed = InPageTools.composeOutgoing(userMessage, enabled = true, tool = tool)

        assertTrue(typed.startsWith(InPageTools.PREAMBLE_HEADING))
        assertTrue(typed.contains("\"tool\": \"" + PageContextTool.NAME + "\""))
        assertTrue(typed.endsWith("\n" + userMessage))
        assertEquals(
            InPageTools.renderPreamble(tool) + "\n" + userMessage,
            typed
        )
    }

    // 3. One fenced block with a tool key is a request, whatever else the answer says.
    @Test
    fun oneFencedBlockIsReadAsARequest() {
        val answer = """
            Let me check the page first.

            ```multiai
            {"id": "1", "tool": "page_context", "args": {}}
            ```
        """.trimIndent()

        val parsed = InPageTools.parseAnswer(answer)

        assertTrue(parsed is InPageTools.InPageAnswer.Request)
        val call = (parsed as InPageTools.InPageAnswer.Request).call
        assertEquals(PageContextTool.NAME, call.name)
        assertEquals("1", call.id)
        assertEquals("{}", call.argumentsJson)
    }

    // 4. A malformed request is left as text and is not retried: the run ends and says why.
    @Test
    fun aMalformedBlockIsLeftAsText() {
        val answer = """
            ```multiai
            {"tool": }
            ```
        """.trimIndent()

        val parsed = InPageTools.parseAnswer(answer)
        assertTrue(parsed is InPageTools.InPageAnswer.Malformed)

        val step = InPageToolRun(PageContextTool.NAME).next(answer)
        assertTrue(step is InPageStep.End)
        assertEquals(InPageStopReason.MALFORMED_REQUEST, (step as InPageStep.End).reason)
        assertTrue(step.sentence.contains("left as ordinary text"))
    }

    // 5. Code blocks in an ordinary answer are ordinary text, not calls.
    @Test
    fun ordinaryAnswerWithCodeBlocksIsNotACall() {
        val answer = """
            Here is the code you asked for:

            ```kotlin
            val tool = "page_context"
            ```

            ```json
            {"name": "not a call", "args": []}
            ```
        """.trimIndent()

        assertEquals(InPageTools.InPageAnswer.Ordinary, InPageTools.parseAnswer(answer))

        val step = InPageToolRun(PageContextTool.NAME).next(answer)
        assertTrue(step is InPageStep.End)
        assertEquals(InPageStopReason.ANSWERED, (step as InPageStep.End).reason)
    }

    // 6. A half-typed block is not read at all: the answer is still streaming.
    @Test
    fun anUnclosedBlockIsNotRead() {
        val answer = "Thinking...\n\n```multiai\n{\"id\": \"1\", \"tool\": \"page_context\""

        assertEquals(InPageTools.InPageAnswer.Ordinary, InPageTools.parseAnswer(answer))
    }

    // 7. Two requests in one answer are refused, not run in order.
    @Test
    fun twoRequestsInOneAnswerAreRefused() {
        val answer = """
            ```multiai
            {"id": "1", "tool": "page_context", "args": {}}
            ```

            ```multiai
            {"id": "2", "tool": "page_context", "args": {}}
            ```
        """.trimIndent()

        val parsed = InPageTools.parseAnswer(answer)
        assertTrue(parsed is InPageTools.InPageAnswer.Malformed)
        assertTrue((parsed as InPageTools.InPageAnswer.Malformed).message.contains("more than one"))
    }

    // 8. The third exchange is the last one, whatever the model asks for.
    @Test
    fun theThirdExchangeStopsTheRunWithANamedReason() {
        val request = """
            ```multiai
            {"id": "1", "tool": "page_context", "args": {}}
            ```
        """.trimIndent()
        val run = InPageToolRun(PageContextTool.NAME)

        assertTrue(run.next(request) is InPageStep.RunTool)
        assertTrue(run.next(request) is InPageStep.RunTool)

        val third = run.next(request)
        assertTrue(third is InPageStep.End)
        assertEquals(InPageStopReason.EXCHANGE_LIMIT, (third as InPageStep.End).reason)
        assertTrue(third.sentence.contains("3 exchanges"))
        assertEquals(3, run.exchanges)

        // And it stays stopped: nothing the page says next reopens it.
        val fourth = run.next(request)
        assertTrue(fourth is InPageStep.End)
        assertEquals(InPageStopReason.EXCHANGE_LIMIT, (fourth as InPageStep.End).reason)
        assertEquals(3, run.exchanges)
    }

    // 9. A tool this build does not have is named, not run.
    @Test
    fun anUnknownToolIsRefusedByName() {
        val answer = """
            ```multiai
            {"id": "1", "tool": "shell_exec", "args": {"cmd": "ls"}}
            ```
        """.trimIndent()

        val step = InPageToolRun(PageContextTool.NAME).next(answer)

        assertTrue(step is InPageStep.End)
        assertEquals(InPageStopReason.UNKNOWN_TOOL, (step as InPageStep.End).reason)
        assertTrue(step.sentence.contains("shell_exec"))
    }

    // 10. The whole round trip: the request runs the real tool and comes back as one message.
    @Test
    fun theToolResultGoesBackAsOneMessage() = runBlocking {
        val answer = """
            ```multiai
            {"id": "7", "tool": "page_context", "args": {}}
            ```
        """.trimIndent()
        val pageTool = PageContextTool(
            PageContextSource { PageContext(url = "https://example.com/chat", title = "Example chat") }
        )

        val step = InPageToolRun(PageContextTool.NAME).next(answer)
        assertTrue(step is InPageStep.RunTool)
        val call = (step as InPageStep.RunTool).call

        val result = pageTool.execute(call)
        assertTrue(result.ok)

        val message = InPageTools.renderToolResult(call, result)
        assertTrue(message.startsWith("```" + InPageTools.RESULT_TAG))
        assertTrue(message.contains("id: 7"))
        assertTrue(message.contains("tool: page_context"))
        assertTrue(message.contains("status: ok"))
        // r252: the payload carries the origin, and the chat's own path must not be in the message at all.
        assertTrue(message.contains("https://example.com"))
        assertFalse(message.contains("example.com/chat"))
        assertTrue(message.contains("Example chat"))
        assertTrue(message.trimEnd().endsWith("Continue.)"))

        // Exactly one block: a second fence pair would read as two messages to a model counting them.
        assertEquals(2, message.split("```").size - 1)
        assertEquals(InPageTools.InPageAnswer.Ordinary, InPageTools.parseAnswer(message))
    }

    // 11. A failed call says so rather than looking like a page.
    @Test
    fun aFailedCallIsMarkedAsAnError() = runBlocking {
        val pageTool = PageContextTool(PageContextSource { null })
        val call = ToolCall(id = "9", name = PageContextTool.NAME)

        val result = pageTool.execute(call)
        assertFalse(result.ok)

        val message = InPageTools.renderToolResult(call, result)
        assertTrue(message.contains("status: error"))
        assertTrue(message.contains("There is no active tab"))
    }
}
