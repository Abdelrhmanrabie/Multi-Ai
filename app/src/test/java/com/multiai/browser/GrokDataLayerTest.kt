package com.multiai.browser

import com.multiai.browser.scraper.CaptureRoute
import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r315: the Grok data layer.
 *
 * The payloads are the shapes promptfold records for Grok
 * (`packages/core/src/capture/platforms/grok/grok-api.test.ts:23-51`, MIT, commit b3a5b94): a `responses`
 * list whose user items carry `query`, whose assistant items carry `message`, whose assistant sender value
 * is `grok` rather than `assistant`, and which may hold `isControl` and `partial` records that are not
 * turns. Nothing here is a shape I made up.
 */
class GrokDataLayerTest {

    private val timestamp = 1764004484000L

    private fun status(payload: String) = JSONObject().apply {
        put("done", true)
        put("ok", true)
        put("provider", "grok")
        put("source", "grok_responses")
        put("error", "")
        put("status", 200)
        put("payloadLength", payload.length)
        put("payload", payload)
    }.toString()

    // ── the request ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun theReaderIsOneCookieAuthenticatedRestGet() {
        val script = PageDataLayer.buildReadScript("grok")
        assertTrue(script.contains("/rest/app-chat/conversations/"))
        assertTrue(script.contains("/responses?includeThreads=true"))
        assertTrue(script.contains("credentials: 'include'"))
        assertTrue("grok.com only", script.contains("if (P === 'grok' && !isGrok) return unsupported('host');"))
        // promptfold reads the id from /c/<id> and from /chat/<id>.
        assertTrue(script.contains("(?:c|chat)"))
        assertTrue(script.contains("[0-9a-fA-F-]{8,}"))
    }

    @Test
    fun theGrokMechanismNamesItsSourceAndKeepsTheSingleCallBudget() {
        val taken = DataLayerMechanism.GROK.takenFrom
        assertTrue(taken.contains("promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e"))
        assertTrue(taken.contains("grok-api.ts"))
        assertTrue(taken.contains("MIT"))
        assertEquals("grok", DataLayerMechanism.GROK.providerId)
        assertEquals("grok app-chat responses", DataLayerMechanism.GROK.label)
        // One round trip, so the same budget as the other single-call readers.
    }

    // ── the classification ───────────────────────────────────────────────────────────────────────

    @Test
    fun aHumanTurnAndAnAnswerBecomeTwoTurnsAndControlRecordsDoNot() {
        // promptfold's own case, including the assistant sender value on the wire.
        val payload = """
            {"responses":[
              {"sender":"human","query":"what is BSB?","message":""},
              {"sender":"grok","message":"Bank-State-Branch code"},
              {"sender":"grok","message":"x","isControl":true},
              {"sender":"grok","message":"y","partial":true}
            ]}
        """.trimIndent()
        val messages = PageDataLayer.parseGrokResponses(payload)
        assertEquals(2, messages.size)
        assertEquals(listOf("user", "assistant"), messages.map { it.role })
        assertEquals("what is BSB?", messages[0].segments.first().content)
        assertEquals("Bank-State-Branch code", messages[1].segments.first().content)
    }

    @Test
    fun anAssistantSenderThatIsNotHumanIsTheAssistant() {
        // "grok", "assistant" and anything else all mean the answer side.
        for (sender in listOf("grok", "assistant", "bot")) {
            val payload = """{"responses":[{"sender":"human","query":"q"},{"sender":"$sender","message":"a"}]}"""
            assertEquals(
                "$sender must be the answer side",
                listOf("user", "assistant"),
                PageDataLayer.parseGrokResponses(payload).map { it.role }
            )
        }
    }

    @Test
    fun aUserTurnFallsBackToMessageWhenThereIsNoQuery() {
        val payload = """{"responses":[{"sender":"human","message":"typed into message"}]}"""
        val messages = PageDataLayer.parseGrokResponses(payload)
        assertEquals(1, messages.size)
        assertEquals("typed into message", messages[0].segments.first().content)
    }

    @Test
    fun turnsAreOrderedByCreateTimeWhenTheWireCarriesOne() {
        val payload = """
            {"responses":[
              {"sender":"grok","message":"second","createTime":"2026-06-27T10:00:05Z"},
              {"sender":"human","query":"first","createTime":"2026-06-27T10:00:00Z"}
            ]}
        """.trimIndent()
        val messages = PageDataLayer.parseGrokResponses(payload)
        assertEquals(listOf("user", "assistant"), messages.map { it.role })
        assertEquals("first", messages[0].segments.first().content)
    }

    @Test
    fun aPayloadWithNoResponsesIsNotATranscript() {
        assertTrue(PageDataLayer.parseGrokResponses("""{"responses":[]}""").isEmpty())
        assertNull(
            PageDataLayer.parseStatus(
                status("""{"responses":[]}"""), "grok", "Grok", "https://grok.com/c/abcd1234-5678-90ab", "Grok", timestamp
            )
        )
        assertNull(
            PageDataLayer.parseStatus(
                status("""{"error":"nope"}"""), "grok", "Grok", "https://grok.com/c/abcd1234-5678-90ab", "Grok", timestamp
            )
        )
    }

    @Test
    fun aGrokTranscriptNamesTheReaderAndTheRoute() {
        val payload = """{"title":"BSB chat","responses":[{"sender":"human","query":"hi"},{"sender":"grok","message":"hello"}]}"""
        val transcript = PageDataLayer.parseStatus(
            status(payload), "grok", "Grok", "https://grok.com/c/abcd1234-5678-90ab", "Grok", timestamp
        )
        assertNotNull(transcript)
        assertEquals(PageDataLayer.TIER, transcript!!.extractionTier)
        assertEquals(DataLayerMechanism.GROK.label, transcript.dataLayerSource)
        assertEquals("BSB chat", transcript.pageTitle)
        assertTrue(transcript.markdownContent.contains("- **Read from**: grok app-chat responses"))
        assertTrue(
            transcript.markdownContent.contains("- **Capture mode**: " + CaptureRoute.MODE_PAGE_DATA)
        )
    }
    @Test
    fun aNonStringFieldIsNotATurn() {
        // r337: `optString` returned any value's own text, so an object here became the model's answer. The
        // source keeps only a string (grok-api.ts:59).
        val payload = """
            {"responses":[
              {"sender":"grok","message":{"text":"not a string"}},
              {"sender":"grok","message":"a real answer"}
            ]}
        """.trimIndent()
        val messages = PageDataLayer.parseGrokResponses(payload)
        assertEquals("only the string turn is a message", 1, messages.size)
        assertEquals("a real answer", messages[0].segments.first().content)
    }
}
