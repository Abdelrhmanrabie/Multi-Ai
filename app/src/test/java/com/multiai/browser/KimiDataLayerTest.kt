package com.multiai.browser

import com.multiai.browser.scraper.CaptureRoute
import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r316: the Kimi data layer.
 *
 * Every payload here is the wire shape ophel records for Kimi's `ListMessages` call
 * (`ophel@cc7decd3`, GPL-3.0, facts only): each message carries `id`, `parentId`, `childrenMessageIds`,
 * `role` and `blocks`, and a block is `{ "text": { "content": ... } }` for prose or
 * `{ "think": { "content": ... } }` for a reasoning step (`src/adapters/kimi-history-export.ts:503-520` and
 * `:558-600`). The list comes back newest first, so the branch is resolved from the newest leaf
 * (`:530-615`). Nothing here is a shape I made up.
 */
class KimiDataLayerTest {

    private val timestamp = 1764004484000L

    private fun status(payload: String) = JSONObject().apply {
        put("done", true)
        put("ok", true)
        put("provider", "kimi")
        put("source", "kimi_list_messages")
        put("error", "")
        put("status", 200)
        put("payloadLength", payload.length)
        put("payload", payload)
    }.toString()

    private fun wrapped(messages: String, chatId: String = "chat-1") =
        """{"chat_id":"$chatId","messages":[$messages]}"""

    // ── the request ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun theReaderIsThePaginatedListMessagesPost() {
        val script = PageDataLayer.buildReadScript("kimi")
        assertTrue(script.contains("/apiv2/kimi.gateway.chat.v1.ChatService/ListMessages"))
        assertTrue(script.contains("page_size: 100"))
        assertTrue(script.contains("body.page_token = kimiPageToken"))
        assertTrue(script.contains("next_page_token"))
        assertTrue("the bearer token is the page's own", script.contains("'authorization': 'Bearer ' + kimiTok"))
        assertTrue("the proto-json headers the page sends", script.contains("'connect-protocol-version': '1'"))
        assertTrue(script.contains("'x-msh-platform': 'web'"))
        assertTrue("the token lives in the page's own storage", script.contains("'kimi-auth'"))
        assertTrue(script.contains("__tea_cache_tokens_"))
        assertTrue("the conversation id comes from /chat/", script.contains("/chat/"))
        assertTrue(script.contains("if (P === 'kimi' && !isKimi) return unsupported('host');"))
        assertTrue("a page-token loop must stop rather than spin", script.contains("page_token_loop"))
    }

    @Test
    fun theKimiMechanismNamesItsSourceAndGetsRoomForItsPages() {
        val taken = DataLayerMechanism.KIMI.takenFrom
        assertTrue(taken.contains("ophel@cc7decd3"))
        assertTrue(taken.contains("GPL-3.0"))
        assertTrue(taken.contains("kimi.ts"))
        assertTrue(taken.contains("kimi-history-export.ts"))
        assertEquals("kimi", DataLayerMechanism.KIMI.providerId)
        assertEquals("kimi ListMessages", DataLayerMechanism.KIMI.label)
        // Several pages, so it gets more than a single call's time.
    }

    // ── the branch ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun aFlatListIsReversedBecauseTheWireIsNewestFirst() {
        val payload = wrapped(
            """{"id":"b","role":"assistant","blocks":[{"text":{"content":"answer"}}]},""" +
                """{"id":"a","role":"user","blocks":[{"text":{"content":"question"}}]}"""
        )
        val messages = PageDataLayer.parseKimiListMessages(payload)
        assertEquals(listOf("user", "assistant"), messages.map { it.role })
        assertEquals("question", messages[0].segments.first().content)
    }

    @Test
    fun theActiveBranchIsTheChainFromTheNewestLeafAndTheAbandonedOneIsNot() {
        // Newest first, as ListMessages returns it. `alt` hangs off m1 but is not on the chain to m3.
        val payload = wrapped(
            """{"id":"m3","parentId":"m2","childrenMessageIds":[],"role":"assistant","blocks":[{"text":{"content":"third"}}]},""" +
                """{"id":"alt","parentId":"m1","childrenMessageIds":[],"role":"assistant","blocks":[{"text":{"content":"abandoned branch"}}]},""" +
                """{"id":"m2","parentId":"m1","childrenMessageIds":["m3"],"role":"user","blocks":[{"text":{"content":"second"}}]},""" +
                """{"id":"m1","parentId":"chat-1","childrenMessageIds":["m2","alt"],"role":"user","blocks":[{"text":{"content":"first"}}]}"""
        )
        val messages = PageDataLayer.parseKimiListMessages(payload)
        assertEquals(listOf("user", "user", "assistant"), messages.map { it.role })
        val all = messages.joinToString("\n") { message -> message.segments.joinToString("\n") { it.content } }
        assertEquals(
            listOf("first", "second", "third"),
            messages.map { it.segments.first().content }
        )
        assertFalse("an abandoned branch is not the conversation", all.contains("abandoned branch"))
    }

    @Test
    fun aMissingParentRefusesTheBranchInsteadOfTruncatingIt() {
        val payload = wrapped(
            """{"id":"x","parentId":"gone","role":"user","blocks":[{"text":{"content":"orphan"}}]}"""
        )
        assertTrue(
            "a chain that cannot reach its root is not exported",
            PageDataLayer.parseKimiListMessages(payload).isEmpty()
        )
        assertNull(
            PageDataLayer.parseStatus(
                status(payload), "kimi", "Kimi", "https://www.kimi.com/chat/chat-1", "Kimi", timestamp
            )
        )
    }

    // ── what is content and what is not ─────────────────────────────────────────────────────────

    @Test
    fun aThinkingBlockIsNotPartOfTheRecordAndTheTextAroundItIs() {
        val payload = wrapped(
            // Newest first, as ListMessages returns it.
            """{"id":"a1","parentId":"u1","childrenMessageIds":[],"role":"assistant","blocks":[""" +
                """{"think":{"content":"the user asks about Rayleigh scattering"}},""" +
                """{"text":{"content":"Because air scatters short wavelengths more."}}]},""" +
                """{"id":"u1","parentId":"chat-1","role":"user","blocks":[{"text":{"content":"why is the sky blue"}}]}"""
        )
        val messages = PageDataLayer.parseKimiListMessages(payload)
        assertEquals(2, messages.size)
        val answer = messages[1].segments.joinToString("\n") { it.content }
        assertFalse("reasoning is not shown to the reader", answer.contains("Rayleigh"))
        assertTrue(answer.contains("short wavelengths"))
    }

    @Test
    fun aMessageWithNoReadableTextIsSkippedRatherThanEmittedEmpty() {
        val payload = wrapped(
            """{"id":"u1","parentId":"chat-1","role":"user","blocks":[{"text":{"content":"   "}}]},""" +
                """{"id":"a1","parentId":"u1","childrenMessageIds":[],"role":"assistant","blocks":[{"think":{"content":"only thinking"}}]}"""
        )
        assertTrue(PageDataLayer.parseKimiListMessages(payload).isEmpty())
    }

    @Test
    fun anEmptyConversationIsNotATranscript() {
        assertTrue(PageDataLayer.parseKimiListMessages(wrapped("")).isEmpty())
        assertNull(
            PageDataLayer.parseStatus(
                status(wrapped("")), "kimi", "Kimi", "https://www.kimi.com/chat/chat-1", "Kimi", timestamp
            )
        )
        assertNull(
            PageDataLayer.parseStatus(
                status("""{"error":"nope"}"""), "kimi", "Kimi", "https://www.kimi.com/chat/chat-1", "Kimi", timestamp
            )
        )
    }

    @Test
    fun aKimiTranscriptNamesTheReaderAndTheRoute() {
        val payload = wrapped(
            """{"id":"a","parentId":"chat-1","role":"user","blocks":[{"text":{"content":"hi"}}]}"""
        )
        val transcript = PageDataLayer.parseStatus(
            status(payload), "kimi", "Kimi", "https://www.kimi.com/chat/chat-1", "Kimi", timestamp
        )
        assertNotNull(transcript)
        assertEquals(PageDataLayer.TIER, transcript!!.extractionTier)
        assertEquals(DataLayerMechanism.KIMI.label, transcript.dataLayerSource)
        assertTrue(transcript.markdownContent.contains("- **Read from**: kimi ListMessages"))
        assertTrue(transcript.markdownContent.contains("- **Capture mode**: " + CaptureRoute.MODE_PAGE_DATA))
    }
    @Test
    fun aNonStringTextBlockIsNotText() {
        // r337: the same coercion on Kimi's text block; the source keeps only a string
        // (kimi-history-export.ts:527).
        val payload = wrapped(
            """{"id":"a","role":"assistant","blocks":[{"text":{"content":["a","b"]}},""" +
                """{"text":{"content":"the real answer"}}]}"""
        )
        val messages = PageDataLayer.parseKimiListMessages(payload)
        assertEquals(1, messages.size)
        assertEquals("the real answer", messages[0].segments.first().content)
    }
    @Test
    fun theReaderAsksForATokenInsteadOfChoosingOneItself() {
        // r338: the page script collects the candidates and stops; Kotlin picks among them (KimiAuth), so the
        // rule is reachable from a JVM test. The second start carries the chosen token.
        val first = PageDataLayer.buildReadScript("kimi")
        assertTrue("the page hands its candidates back", first.contains("needsToken: true"))
        assertTrue(first.contains("kimiCollectTokens()"))
        assertTrue("no token on the first start", first.contains("var KIMI_TOKEN = \"\";"))
        val second = PageDataLayer.buildReadScript("kimi", "tok-123")
        assertTrue("the chosen token is handed back in", second.contains("var KIMI_TOKEN = \"tok-123\";"))
        assertTrue("and the request uses it", second.contains("var kimiTok = KIMI_TOKEN;"))
    }
}
