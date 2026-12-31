package com.multiai.browser

import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r326: HuggingFace Chat gets the data-layer reader promptfold already has.
 *
 * The app had the DOM profile (`huggingchat` in `scraper_profiles.json`) and no mechanism in
 * `PageDataLayer`, so the read that project performs never ran here. This file pins the three things that
 * make it run: the mechanism exists under the profile's own provider id, the page script asks the two routes
 * promptfold's reader asks, and the parser reads both payload shapes.
 */
class PageDataLayerHuggingChatTest {

    private fun messages(json: String) = PageDataLayer.parseHuggingChatConversation(json)

    @Test
    fun thePlainPayloadIsRead() {
        val json = """
            {"title":"A chat","messages":[
              {"from":"system","content":"You are a helpful assistant."},
              {"from":"user","content":"hello"},
              {"from":"assistant","content":"hi there"},
              {"from":"user","content":"   "},
              {"from":"assistant","content":"second answer"}
            ]}
        """.trimIndent()
        val read = messages(json)
        assertEquals("the system turn and the empty turn are dropped", 3, read.size)
        assertEquals(listOf("user", "assistant", "assistant"), read.map { it.role })
        assertEquals("hello", read[0].segments.first().content)
        assertEquals("hi there", read[1].segments.first().content)
    }

    @Test
    fun theSuperjsonPayloadIsRead() {
        val json = """{"json":{"title":"A chat","messages":[{"from":"user","content":"hello"}]}}"""
        val read = messages(json)
        assertEquals(1, read.size)
        assertEquals("user", read[0].role)
        assertEquals("hello", read[0].segments.first().content)
    }

    @Test
    fun anUnreadablePayloadGivesNothingRatherThanAnEmptyConversation() {
        assertTrue(messages("not json").isEmpty())
        assertTrue(messages("{}").isEmpty())
        assertTrue(messages("""{"messages":[]}""").isEmpty())
    }

    @Test
    fun theMechanismIsWiredToTheProfilesProviderId() {
        val mechanism = DataLayerMechanism.forProvider("huggingchat")
        assertNotNull("the profile's provider id must find a mechanism", mechanism)
        assertEquals("huggingchat", mechanism!!.providerId)
        assertEquals("huggingface chat-ui conversation", mechanism.label)
        assertTrue(
            "the source of the reader must be on the entry",
            mechanism.takenFrom.contains("promptfold@b3a5b949") &&
                mechanism.takenFrom.contains("huggingface/hf-chat-api.ts") &&
                mechanism.takenFrom.contains("apps/extension/manifest.json:42")
        )
        assertTrue(PageDataLayer.supports("huggingchat"))
        assertFalse("the API-profile name is not a provider", PageDataLayer.supports("huggingface"))
    }

    @Test
    fun theScriptAsksTheRoutesTheReaderAsks() {
        val script = PageDataLayer.buildReadScript("huggingchat")
        assertTrue(script.contains("P === 'huggingchat'"))
        assertTrue(script.contains("/api/conversation/"))
        assertTrue(script.contains("/api/v2/conversations/"))
        assertTrue(
            "the /chat prefix is the huggingface.co rule, not a hard-coded path (capture.ts:213)",
            script.contains("host === 'huggingface.co' ? '/chat' : ''")
        )
        assertTrue(script.contains("credentials: 'include'"))
        assertTrue("the id is the 24-character ObjectId from the page URL", script.contains("([0-9a-fA-F]{24})"))
        assertTrue(script.contains("huggingface.co"))
        assertTrue(
            "an answered route with no messages does not settle the read (hf-chat-api.ts:93)",
            script.contains("hfHasMessages")
        )
    }

    @Test
    fun thePayloadTitleIsReadAndABlankOneIsNot() {
        assertEquals(
            "the title is the one the source reads (promptfold hf-chat-api.ts:50)",
            "A chat",
            PageDataLayer.titleFromPayload("huggingchat", """{"title":"A chat","messages":[]}""")
        )
        assertNull(
            "a blank title is the caller's fallback, not an empty file name",
            PageDataLayer.titleFromPayload("huggingchat", """{"title":"   ","messages":[]}""")
        )
        assertNull(PageDataLayer.titleFromPayload("huggingchat", "{}"))
        assertEquals(
            "the v2 route's title is inside the superjson wrapper",
            "A chat",
            PageDataLayer.titleFromPayload("huggingchat", """{"json":{"title":"A chat","messages":[]}}""")
        )
    }

    @Test
    fun aNonStringContentIsDroppedRatherThanTurnedIntoText() {
        // r336: `optString` would hand back "[hello, world]" for the array, and that string would be exported
        // as a message nobody wrote. The source keeps only a string (`hf-chat-api.ts:45`).
        val json = """
            {"title":"A chat","messages":[
              {"from":"user","content":["hello","world"]},
              {"from":"assistant","content":"the real answer"}
            ]}
        """.trimIndent()
        val read = messages(json)
        assertEquals("only the string turn is a message", 1, read.size)
        assertEquals("assistant", read[0].role)
        assertEquals("the real answer", read[0].segments.first().content)
    }

    @Test
    fun aNonStringTitleIsNotUsed() {
        // r336: same rule on the title (`hf-chat-api.ts:50`) - a non-string title is no title.
        assertNull(
            "an object title is not a title",
            PageDataLayer.titleFromPayload("huggingchat", """{"title":{"text":"x"},"messages":[]}""")
        )
        assertNull(
            "a numeric title is not a title",
            PageDataLayer.titleFromPayload("huggingchat", """{"title":42,"messages":[]}""")
        )
        assertEquals(
            "a string title is still read",
            "A chat",
            PageDataLayer.titleFromPayload("huggingchat", """{"title":"A chat","messages":[]}""")
        )
    }

    @Test
    fun theProfileCarriesTheHostTheEvidenceSupports() {
        val root = JSONObject(File("src/main/assets/scraper_profiles.json").readText())
        val profiles = root.getJSONArray("profiles")
        val row = (0 until profiles.length())
            .map { profiles.getJSONObject(it) }
            .first { it.optString("providerId") == "huggingchat" }
        val hosts = row.getJSONArray("hostPatterns")
        assertEquals(1, hosts.length())
        assertEquals(
            "the chat lives under /chat (promptfold manifest.json:42), not on the whole hub",
            "huggingface.co/chat",
            hosts.optString(0)
        )
    }
}
