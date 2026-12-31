package com.multiai.browser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** r331: Qwen's DOM selectors carry ophel's set as well as ours, and the profile says where each came from. */
class QwenProfileSelectorsTest {

    private fun row(): JSONObject {
        val root = JSONObject(File("src/main/assets/scraper_profiles.json").readText())
        val profiles = root.getJSONArray("profiles")
        return (0 until profiles.length()).map { profiles.getJSONObject(it) }
            .first { it.optString("providerId") == "qwen" }
    }

    @Test
    fun ophelsUserSelectorsAreThereAlongsideOurs() {
        val user = row().optString("userMessageSelector")
        assertTrue("ours", user.contains(".qwen-chat-message-user"))
        assertTrue("ophel qwen-studio-config.ts:129", user.contains(".chat-user-message-wrapper"))
        assertTrue("ophel qwen-studio-config.ts:131", user.contains(".user-message-content"))
    }

    @Test
    fun theAssistantAndCodeSelectorsCarryBothSets() {
        val assistant = row().optString("assistantMessageSelector")
        assertTrue(assistant.contains(".qwen-chat-message-assistant"))
        assertTrue(assistant.contains(".response-message-content"))
        val code = row().optString("codeBlockSelector")
        assertTrue("ours", code.contains("pre code"))
        assertTrue("ophel qwen-studio-config.ts:136", code.contains("pre.qwen-markdown-code"))
    }

    @Test
    fun theTurnSelectorCarriesTheSameAdditions() {
        val turn = row().optString("messageTurnSelector")
        assertTrue(turn.contains(".chat-user-message-wrapper"))
        assertTrue(turn.contains(".user-message-content"))
        assertTrue(turn.contains(".qwen-chat-message-user"))
        assertTrue(turn.contains(".qwen-chat-message-assistant"))
    }

    @Test
    fun nothingIsClaimedAsVerifiedAndTheSourceNamesEachPart() {
        assertEquals("no page was opened, so the flag stays false", false, row().optBoolean("selectorsVerified", false))
        val source = row().optString("selectorSource")
        assertTrue(source.contains("ophel cc7decd3 src/adapters/qwen-studio-config.ts:129"))
        assertTrue(source.contains(":131"))
        assertTrue(source.contains(":136"))
        assertTrue(source.contains("r298 pack"))
    }
}
