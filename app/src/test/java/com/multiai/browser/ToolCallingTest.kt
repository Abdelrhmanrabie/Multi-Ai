package com.multiai.browser

import com.multiai.browser.scraper.PendingToolApproval
import com.multiai.browser.scraper.ToolApprovalQueue
import com.multiai.browser.scraper.ToolCallAwaitingApprovalException
import com.multiai.browser.scraper.ToolCallState
import com.multiai.browser.scraper.ToolCallSummary
import com.multiai.browser.scraper.ToolDefinition
import com.multiai.browser.scraper.ToolRegistry
import com.multiai.browser.scraper.ToolWire
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool layer as R04a ships it: declarations can be built, calls can be read, and a call can only ever
 * become a record that waits.
 *
 * Every test here would have failed before this round, because none of these types existed and
 * `callOpenAiCompatible` had no `tools` field to add and no parser to run. The last two tests are the ones
 * that matter most for his rule that nothing may act on his behalf: they assert that a recorded call has no
 * state to move to, and that the exception a call raises is one the request retry loop cannot retry.
 */
class ToolCallingTest {

    @Test
    fun anEmptyRegistryPutsNoToolsFieldInTheBody() {
        val payload = JSONObject().put("model", "acme/model-a")

        val added = ToolWire.appendToolDeclarations(payload, ToolRegistry.EMPTY)

        assertFalse(added)
        assertFalse("no tools field at all, not an empty array", payload.has("tools"))
    }

    @Test
    fun aDeclaredToolGoesOutInTheOpenAiShape() {
        val registry = ToolRegistry.EMPTY.with(
            ToolDefinition(
                name = "web_search",
                description = "Search the web",
                parametersJson = """{"type":"object","properties":{"query":{"type":"string"}}}"""
            )
        )
        val payload = JSONObject()

        assertTrue(ToolWire.appendToolDeclarations(payload, registry))

        val tools = payload.getJSONArray("tools")
        assertEquals(1, tools.length())
        val entry = tools.getJSONObject(0)
        assertEquals("function", entry.getString("type"))
        val function = entry.getJSONObject("function")
        assertEquals("web_search", function.getString("name"))
        assertEquals(
            "string",
            function.getJSONObject("parameters")
                .getJSONObject("properties")
                .getJSONObject("query")
                .getString("type")
        )
    }

    @Test
    fun aToolCallInTheResponseKeepsItsRawArguments() {
        val raw = """
            {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
              {"id":"call_1","type":"function","function":{"name":"web_search","arguments":"{\"query\":\"multi ai\"}"}}
            ]}}]}
        """.trimIndent()

        val calls = ToolWire.parseOpenAiToolCalls(JSONObject(raw))

        assertEquals(1, calls.size)
        assertEquals("call_1", calls[0].id)
        assertEquals("web_search", calls[0].name)
        assertEquals("""{"query":"multi ai"}""", calls[0].argumentsJson)
    }

    @Test
    fun aCallTheModelNeverNamedIsDropped() {
        val raw = """
            {"choices":[{"message":{"tool_calls":[
              {"id":"call_1","function":{"arguments":"{}"}},
              {"id":"call_2","function":{"name":"web_search","arguments":"{}"}}
            ]}}]}
        """.trimIndent()

        val calls = ToolWire.parseOpenAiToolCalls(JSONObject(raw))

        assertEquals(1, calls.size)
        assertEquals("call_2", calls[0].id)
    }

    @Test
    fun aCallIsRecordedAsWaitingAndNothingMovesItOn() {
        val queue = ToolApprovalQueue()
        val pending = PendingToolApproval(
            toolCallId = "call_1",
            toolName = "web_search",
            argumentsJson = """{"query":"multi ai"}""",
            providerBaseUrl = "https://api.example.com",
            createdAtEpochMs = 1_700_000_000_000L
        )

        assertTrue(queue.record(pending))
        assertFalse("the same id is not recorded twice", queue.record(pending))
        assertEquals(1, queue.pending().size)
        assertEquals(ToolCallState.AWAITING_APPROVAL, queue.stateOf("call_1"))
        assertEquals(ToolCallState.AWAITING_APPROVAL, queue.pending().first().state)

        assertTrue(queue.forget("call_1"))
        assertNull(queue.stateOf("call_1"))
    }

    @Test
    fun theWaitingLineNamesTheCallAndSaysItCannotRun() {
        val pending = PendingToolApproval(
            toolCallId = "call_1",
            toolName = "web_search",
            argumentsJson = """{"query":"multi ai"}""",
            providerBaseUrl = "https://api.example.com",
            createdAtEpochMs = 0L
        )

        val line = ToolCallSummary.waitingLine(pending, 2)

        assertTrue(line.contains("web_search(query=multi ai)"))
        assertTrue(line.contains("waiting for your approval"))
        assertTrue(line.contains("1 of 2 calls"))
        // r244 changed this sentence on purpose: the call can now be approved and run, so the line no
        // longer says the build cannot run tools. What must still hold is that a single call carries no
        // count suffix, and that the line stays one line because it goes in a snackbar.
        assertFalse("no count suffix for a single call", ToolCallSummary.waitingLine(pending, 1).contains("of 1 calls"))
        assertFalse("one line, it goes in a snackbar", line.contains("\n"))
    }

    @Test
    fun theWaitingExceptionIsNotAnIoExceptionSoTheRetryLoopCannotRetryIt() {
        val failure = ToolCallAwaitingApprovalException("waiting")

        assertFalse(failure is java.io.IOException)
    }
}
