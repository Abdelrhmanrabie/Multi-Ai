package com.multiai.browser

import com.multiai.browser.scraper.PageContext
import com.multiai.browser.scraper.PageContextSource
import com.multiai.browser.scraper.PageContextTool
import com.multiai.browser.scraper.ToolCall
import com.multiai.browser.scraper.ToolCallPolicy
import com.multiai.browser.scraper.ToolPolicyDecision
import com.multiai.browser.scraper.ToolPermissionLevel
import com.multiai.browser.scraper.ToolRegistry
import com.multiai.browser.scraper.ToolResult
import com.multiai.browser.scraper.ToolWire
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R04b: one read-only tool, one approval, one round trip, and a switch that is off by default.
 *
 * The first test is the one the user's rule turns on: with the switch off the request body must be exactly
 * what it was before tools existed, whatever the registry holds. The rest pin the two properties that make
 * the tool safe — it takes no arguments and can only read two strings — and the policy branch that refuses
 * anything the registry does not hold.
 *
 * Every test would have failed before this round: there was no executor, no policy, no tool definition and
 * no `enabled` argument to gate the `tools` field with.
 */
class ToolApprovalFlowTest {

    private val pageTool = PageContextTool(
        PageContextSource { PageContext(url = "https://example.com/chat", title = "Example chat") }
    )

    private fun registryWithTheTool(): ToolRegistry = ToolRegistry.EMPTY.with(pageTool)

    @Test
    fun theSwitchBeingOffSendsNoToolsFieldEvenWithAToolRegistered() {
        val off = JSONObject().put("model", "acme/model-a")
        assertFalse(ToolWire.appendToolDeclarations(off, registryWithTheTool(), enabled = false))
        assertFalse("off must send the body it sent before tools existed", off.has("tools"))

        val on = JSONObject().put("model", "acme/model-a")
        assertTrue(ToolWire.appendToolDeclarations(on, registryWithTheTool(), enabled = true))
        assertEquals(1, on.getJSONArray("tools").length())
        assertEquals(
            PageContextTool.NAME,
            on.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name")
        )
    }

    @Test
    fun theToolTakesNoArgumentsSoItCannotBeAskedToDoAnything() {
        val parameters = JSONObject(pageTool.definition.parametersJson)
        assertEquals("object", parameters.getString("type"))
        assertEquals(0, parameters.getJSONObject("properties").length())
        assertFalse("no extra properties, so nothing can be smuggled in", parameters.getBoolean("additionalProperties"))
    }

    @Test
    fun theToolReadsTheActiveTabAndNothingElse() = runBlocking {
        val result = pageTool.execute(ToolCall(id = "call_1", name = PageContextTool.NAME))

        assertTrue(result.ok)
        val payload = JSONObject(result.text)
        // R06c: the origin, not the address. A chat's path identifies the conversation and the result goes to
        // a provider that has nothing to do with it.
        assertEquals("https://example.com", payload.getString("origin"))
        assertFalse("the full address must not be here by default", payload.has("url"))
        assertEquals("Example chat", payload.getString("title"))
        assertEquals(2, payload.length())
    }

    @Test
    fun withNoActiveTabTheToolFailsWithAReasonInsteadOfInventingOne() = runBlocking {
        val blind = PageContextTool(PageContextSource { null })

        val result = blind.execute(ToolCall(id = "call_1", name = PageContextTool.NAME))

        assertFalse(result.ok)
        assertTrue(result.text.contains("no active tab"))
        assertEquals(result.text, result.error)
    }

    @Test
    fun anUnknownToolNameIsRefusedWithANamedReason() {
        val verdict = ToolCallPolicy.verdictFor(ToolPermissionLevel.ASK, "shell", registryWithTheTool())

        assertEquals(ToolPolicyDecision.REFUSE, verdict.decision)
        assertTrue(verdict.reason.contains("There is no tool called \"shell\""))
    }

    @Test
    fun aForbiddenToolIsRefusedBeforeTheUserIsAsked() {
        val verdict = ToolCallPolicy.verdictFor(
            ToolPermissionLevel.FORBID,
            PageContextTool.NAME,
            registryWithTheTool()
        )

        assertEquals(ToolPolicyDecision.REFUSE, verdict.decision)
        assertTrue(verdict.reason.contains("turned off in settings"))
    }

    @Test
    fun anAllowedToolSkipsTheSheetAndTheDefaultLevelAsks() {
        assertEquals(
            ToolPolicyDecision.ALLOW,
            ToolCallPolicy.verdictFor(ToolPermissionLevel.ALLOW, PageContextTool.NAME, registryWithTheTool()).decision
        )
        assertEquals(
            ToolPolicyDecision.ASK_USER,
            ToolCallPolicy.verdictFor(ToolPermissionLevel.ASK, PageContextTool.NAME, registryWithTheTool()).decision
        )
    }

    @Test
    fun theFollowUpCarriesTheCallAndItsResultOnce() {
        val payload = JSONObject().put("messages", JSONArray())
        val call = ToolCall(
            id = "call_1",
            name = PageContextTool.NAME,
            argumentsJson = "{}"
        )
        val result = ToolResult(
            callId = "call_1",
            name = PageContextTool.NAME,
            ok = true,
            text = """{"url":"https://example.com/chat","title":"Example chat"}"""
        )

        ToolWire.appendToolResult(payload, call, result)

        val messages = payload.getJSONArray("messages")
        assertEquals("exactly the assistant echo and the tool result", 2, messages.length())
        val assistant = messages.getJSONObject(0)
        assertEquals("assistant", assistant.getString("role"))
        val echo = assistant.getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("call_1", echo.getString("id"))
        assertEquals(PageContextTool.NAME, echo.getJSONObject("function").getString("name"))
        assertEquals("{}", echo.getJSONObject("function").getString("arguments"))
        val toolMessage = messages.getJSONObject(1)
        assertEquals("tool", toolMessage.getString("role"))
        assertEquals("call_1", toolMessage.getString("tool_call_id"))
        assertEquals(result.text, toolMessage.getString("content"))
    }
}
