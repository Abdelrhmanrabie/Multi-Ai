package com.multiai.browser

import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r278: the data-layer reads for Gemini, DeepSeek and Perplexity.
 *
 * The payload fixtures are the shapes the three services return, not shapes invented for the test: the
 * Gemini one is the positional turn array with the user text at `turn[2][0][0]` and the drafts at
 * `turn[3][0]`, which is the shape promptfold records in its own test for this RPC.
 */
class PageDataLayerTest {

    private val timestamp = 1764004484000L

    private fun status(payload: String, done: Boolean = true, ok: Boolean = true, error: String = "") =
        JSONObject().apply {
            put("done", done)
            put("ok", ok)
            put("provider", "")
            put("source", "")
            put("error", error)
            put("status", if (ok) 200 else 401)
            put("payloadLength", payload.length)
            put("payload", payload)
        }.toString()

    /**
     * r362: the shape moved to [GeminiPayloadFixture] so the multi-frame test builds the same payload this one
     * does. It delegates rather than keeping a copy: two copies of a positional wire shape drift, and the one that
     * drifts first is the one nobody's test reads.
     */
    private fun geminiTurn(userText: String, assistantText: String): String =
        GeminiPayloadFixture.page(GeminiPayloadFixture.turn(userText, assistantText))

    // ── which providers, and what each script asks for ──────────────────────────────────────────────

    @Test
    fun theSevenProvidersWithADataLayerAreClaimedAndTheRestAreNot() {
        // r313 moved Claude in, r314 ChatGPT, r315 Grok, r316 Kimi. Each of those was asserted unsupported
        // here first, and each pin moved with the data rather than being deleted.
        assertTrue(PageDataLayer.supports("gemini"))
        assertTrue(PageDataLayer.supports("deepseek"))
        assertTrue(PageDataLayer.supports("perplexity"))
        assertTrue(PageDataLayer.supports("claude"))
        assertTrue(PageDataLayer.supports("chatgpt"))
        assertTrue(PageDataLayer.supports("grok"))
        assertTrue(PageDataLayer.supports("kimi"))
        // Providers with no data-layer reader keep the tier they had: Duck.ai, Poe and the rest of the packs
        // are read by the DOM.
        assertFalse(PageDataLayer.supports("duckai"))
        assertFalse(PageDataLayer.supports("poe"))
        assertNull(PageDataLayer.mechanismFor("duckai"))
        assertNotNull(PageDataLayer.mechanismFor("Gemini"))
        assertNotNull(PageDataLayer.mechanismFor("Claude"))
        assertNotNull(PageDataLayer.mechanismFor("ChatGPT"))
        assertNotNull(PageDataLayer.mechanismFor("Grok"))
        assertNotNull(PageDataLayer.mechanismFor("Kimi"))
    }

    @Test
    fun anUnclaimedProviderIsRejectedBeforeAnyRequestIsBuilt() {
        val script = PageDataLayer.buildReadScript("duckai")
        // The guard has to name every claimed provider, or an unclaimed one would run a reader written for
        // another site. Asserted clause by clause so a reformat cannot make this pass by accident.
        for (provider in listOf("gemini", "deepseek", "perplexity", "claude", "chatgpt", "grok", "kimi")) {
            assertTrue(
                "the provider guard must exclude $provider",
                script.contains("P !== '" + provider + "'")
            )
        }
        assertTrue("the guard must come before any request", script.contains("return unsupported('provider');"))
    }

    @Test
    fun theGeminiReaderUsesTheReadConversationRpcAndThePagesOwnToken() {
        val script = PageDataLayer.buildReadScript("gemini")
        assertTrue(script.contains("hNvQHb"))
        assertTrue(script.contains("/_/BardChatUi/data/batchexecute"))
        // Three sources for the `at` token, in the order the page itself uses them.
        assertTrue(script.contains("gd.SNlM0e"))
        assertTrue(script.contains("input[name=\"at\"]"))
        assertTrue(script.contains("\"SNlM0e\":\\s*\"([^\"]*?)\""))
        assertTrue(script.contains("credentials: 'include'"))
        // The framed response is de-framed in the page, not handed over as one long line.
        assertTrue(script.contains("wrb.fr"))
    }

    @Test
    fun theDeepSeekReaderUsesTheSessionHistoryEndpointWithThePagesOwnBearer() {
        val script = PageDataLayer.buildReadScript("deepseek")
        assertTrue(script.contains("/api/v0/chat/history_messages?chat_session_id="))
        assertTrue(script.contains("localStorage.getItem('userToken')"))
        assertTrue(script.contains("'Authorization': 'Bearer ' + token"))
        assertTrue(script.contains("no_token"))
    }

    @Test
    fun thePerplexityReaderUsesTheThreadEndpointByItsSlug() {
        val script = PageDataLayer.buildReadScript("perplexity")
        assertTrue(script.contains("/rest/thread/"))
        // The path pattern is a regex in the page, so its slashes are escaped there; the assertion
        // follows the code rather than the unescaped idea of it.
        assertTrue(script.contains("/\\/search\\/([^\\/?#]+)/"))
        assertTrue(script.contains("no_thread_slug"))
        assertTrue(script.contains("credentials: 'include'"))
    }

    // ── Gemini's positional payload ────────────────────────────────────────────────────────────────

    @Test
    fun aGeminiPayloadBecomesOneUserTurnAndOneAssistantTurn() {
        val messages = PageDataLayer.parseGeminiPayload(geminiTurn("how do I get paid?", "By bank transfer."))
        assertEquals(2, messages.size)
        assertEquals("user", messages[0].role)
        assertEquals("assistant", messages[1].role)
        assertTrue(messages[0].segments.first().content.contains("how do I get paid?"))
        assertTrue(messages[1].segments.first().content.contains("By bank transfer."))
    }

    @Test
    fun geminiPicksTheFirstDraftThatCarriesText() {
        val turn = """[null,null,[["q",null,null,null,[[]]],2],[[["rc_a",[""]],["rc_b",["the real answer"]]]]]"""
        val messages = PageDataLayer.parseGeminiPayload("[[$turn]]")
        assertEquals("assistant", messages[1].role)
        assertEquals("the real answer", messages[1].segments.first().content)
    }

    @Test
    fun geminiDropsGeneratedImagePlaceholders() {
        val answer = "Here is the image.\\nhttp://googleusercontent.com/image_generation_content/0\\nWant changes?"
        val turn = """[null,null,[["make an image",null,null,null,[[]]],2],[[["rc_x",["$answer"]]]]]"""
        val messages = PageDataLayer.parseGeminiPayload("[[$turn]]")
        val text = messages[1].segments.joinToString("\n") { it.content }
        assertFalse(text.contains("googleusercontent.com"))
        assertTrue(text.contains("Here is the image."))
        assertTrue(text.contains("Want changes?"))
    }

    @Test
    fun geminiKeepsACanvasDocumentThatOnlyTheDataLayerHas() {
        val doc = "# Comparison\n\n| Brand | Sodium |\n| --- | --- |\n| LMNT | 1000mg |\n| Liquid IV | 500mg |"
        // candidate[30] is where the canvas document rides; the positions in between are not read.
        val candidate = org.json.JSONArray()
        candidate.put("rc_doc")
        candidate.put(org.json.JSONArray().put("Here is the document."))
        for (index in 2 until 30) candidate.put(JSONObject.NULL)
        candidate.put(org.json.JSONArray().put(org.json.JSONArray().put("doc-id")).put(org.json.JSONArray().put(doc)))
        val turn = org.json.JSONArray()
        turn.put(JSONObject.NULL)
        turn.put(JSONObject.NULL)
        turn.put(org.json.JSONArray().put(org.json.JSONArray().put("compare them")).put(2))
        turn.put(org.json.JSONArray().put(org.json.JSONArray().put(candidate)))
        val payload = org.json.JSONArray().put(org.json.JSONArray().put(turn)).toString()
        val messages = PageDataLayer.parseGeminiPayload(payload)
        val text = messages[1].segments.joinToString("\n") { it.content }
        assertTrue(text.contains("LMNT"))
        assertTrue(text.contains("Canvas document"))
    }

    // ── Perplexity's thread payload ────────────────────────────────────────────────────────────────

    @Test
    fun aPerplexityThreadBecomesTurnsAndKeepsItsSourceCards() {
        val payload = """
            {"title":"DB choice","chat_messages":[
              {"sender":"user","text":"postgres or dynamo?"},
              {"sender":"assistant","text":"postgres, your data is relational",
               "search_results":[{"title":"LMNT","url":"https://example.com/a"}]}
            ]}
        """.trimIndent()
        val transcript = PageDataLayer.parseStatus(
            status(payload), "perplexity", "Perplexity", "https://www.perplexity.ai/search/x", "Perplexity", timestamp
        )
        assertNotNull(transcript)
        assertEquals(2, transcript!!.messages.size)
        assertEquals("user", transcript.messages[0].role)
        val answer = transcript.messages[1].segments.joinToString("\n") { it.content }
        assertTrue(answer.contains("relational"))
        assertTrue(answer.contains("Sources:"))
        assertTrue(answer.contains("https://example.com/a"))
        // The title the thread itself carries names the file, not the tab title.
        assertEquals("DB choice", transcript.pageTitle)
    }

    @Test
    fun aPerplexityEntryThatPacksQueryAndAnswerBecomesTwoTurns() {
        val payload = """{"chat_messages":[{"query":"what is BSB?","answer":"Bank-State-Branch"}]}"""
        val messages = PageDataLayer.parsePerplexityThread(payload)
        assertEquals(2, messages.size)
        assertEquals("user", messages[0].role)
        assertEquals("what is BSB?", messages[0].segments.first().content)
        assertEquals("assistant", messages[1].role)
        assertEquals("Bank-State-Branch", messages[1].segments.first().content)
    }

    @Test
    fun aThreadWithNoReadableMessagesIsNotATranscript() {
        assertTrue(PageDataLayer.parsePerplexityThread("""{"chat_messages":[]}""").isEmpty())
        assertNull(
            PageDataLayer.parseStatus(
                status("""{"chat_messages":[]}"""), "perplexity", "Perplexity",
                "https://www.perplexity.ai/search/x", "Perplexity", timestamp
            )
        )
    }

    // ── the status contract ────────────────────────────────────────────────────────────────────────

    @Test
    fun aReadThatDidNotFinishIsNotATranscriptAndSaysWhy() {
        val failed = status("", done = true, ok = false, error = "no_token")
        assertNull(
            PageDataLayer.parseStatus(failed, "deepseek", "DeepSeek", "https://chat.deepseek.com/a/chat/s/x", "DeepSeek", timestamp)
        )
        assertEquals("error:no_token (http 401)", PageDataLayer.describeStatus(failed))
        assertNull(
            PageDataLayer.parseStatus(status("", done = false), "gemini", "Gemini", "https://gemini.google.com/app/x", "Gemini", timestamp)
        )
        assertEquals("not_finished", PageDataLayer.describeStatus(status("", done = false)))
        assertEquals("no_status", PageDataLayer.describeStatus(null))
    }

    // ── DeepSeek: the same payload the endpoint tier already parses ───────────────────────────────

    @Test
    fun theDeepSeekPayloadReusesTheEndpointParserAndSaysWhichReaderAnswered() {
        val payload = """
            {"code":0,"data":{"biz_data":{"chat_session":{"title":"Salary question"},
              "chat_messages":[
                {"role":"user","message_id":1,"content":"how do I get paid?"},
                {"role":"assistant","message_id":2,"content":"By bank transfer."}
              ]}}}
        """.trimIndent()
        val transcript = PageDataLayer.parseStatus(
            status(payload), "deepseek", "DeepSeek", "https://chat.deepseek.com/a/chat/s/abc", "DeepSeek", timestamp
        )
        assertNotNull(transcript)
        assertEquals(2, transcript!!.messages.size)
        assertEquals(PageDataLayer.TIER, transcript.extractionTier)
        assertEquals(DataLayerMechanism.DEEPSEEK.label, transcript.dataLayerSource)
        // The file says which reader produced it, and the tier it reports is the data layer's, not the
        // endpoint tier's label that this parser used to hardcode.
        assertTrue(transcript.markdownContent.contains("- **Read from**: deepseek history_messages"))
        assertTrue(transcript.markdownContent.contains("- **Extraction**: page_data"))
    }

    // ── conformance: one conversation, every data layer, the same content ─────────────────────────

    @Test
    fun everyDataLayerDeliversTheSameConversation() {
        val user = "compare the two mixes and show the helper"
        val table = "| Brand | Sodium |\n| --- | --- |\n| Liquid IV | 500mg |\n| LMNT | 1000mg |"
        val code = "```python\ndef ratio(na, k):\n    return round(na / k, 2)\n```"
        val assistant = "Here is the comparison:\n\n$table\n\nAnd the helper:\n\n$code\n\nLMNT is saltier."

        val gemini = PageDataLayer.parseStatus(
            status(geminiTurn(user, assistant.replace("\n", "\\n"))),
            "gemini", "Gemini", "https://gemini.google.com/app/c_abc123", "Gemini", timestamp
        )
        val deepseek = PageDataLayer.parseStatus(
            status(
                """{"code":0,"data":{"biz_data":{"chat_session":{"title":"Conformance"},"chat_messages":[""" +
                    """{"role":"user","message_id":1,"content":${JSONObject.quote(user)}},""" +
                    """{"role":"assistant","message_id":2,"content":${JSONObject.quote(assistant)}}]}}}"""
            ),
            "deepseek", "DeepSeek", "https://chat.deepseek.com/a/chat/s/abcdef12", "DeepSeek", timestamp
        )
        val perplexity = PageDataLayer.parseStatus(
            status(
                """{"title":"Conformance","chat_messages":[""" +
                    """{"sender":"user","text":${JSONObject.quote(user)}},""" +
                    """{"sender":"assistant","text":${JSONObject.quote(assistant)}}]}"""
            ),
            "perplexity", "Perplexity", "https://www.perplexity.ai/search/conformance-x1", "Perplexity", timestamp
        )

        val claude = PageDataLayer.parseStatus(
            status(
                """{"name":"Conformance","chat_messages":[""" +
                    """{"uuid":"c1","sender":"human","content":[{"type":"text","text":${JSONObject.quote(user)}}]},""" +
                    """{"uuid":"c2","parent_message_uuid":"c1","sender":"assistant","content":[""" +
                    """{"type":"text","text":${JSONObject.quote(assistant)}}]}]}"""
            ),
            "claude", "Claude", "https://claude.ai/chat/abcdef12-3456", "Claude", timestamp
        )

        val chatgpt = PageDataLayer.parseStatus(
            status(
                """{"title":"Conformance","current_node":"g2","mapping":{""" +
                    """"root":{"id":"root","message":null,"parent":null,"children":["g1"]},""" +
                    """"g1":{"id":"g1","parent":"root","children":["g2"],"message":{"id":"g1",""" +
                    """"author":{"role":"user"},"recipient":"all","content":{"content_type":"text","parts":[${JSONObject.quote(user)}]}}},""" +
                    """"g2":{"id":"g2","parent":"g1","children":[],"message":{"id":"g2",""" +
                    """"author":{"role":"assistant"},"recipient":"all","content":{"content_type":"text","parts":[${JSONObject.quote(assistant)}]}}}}}"""
            ),
            "chatgpt", "ChatGPT", "https://chatgpt.com/c/abcdefab-1234-5678-9abc-def012345678", "ChatGPT", timestamp
        )

        val grok = PageDataLayer.parseStatus(
            status(
                """{"title":"Conformance","responses":[""" +
                    """{"sender":"human","query":${JSONObject.quote(user)}},""" +
                    """{"sender":"grok","message":${JSONObject.quote(assistant)}}]}"""
            ),
            "grok", "Grok", "https://grok.com/c/abcd1234-5678-90ab", "Grok", timestamp
        )

        val kimi = PageDataLayer.parseStatus(
            status(
                """{"chat_id":"chat-1","messages":[""" +
                    """{"id":"k1","parentId":"chat-1","childrenMessageIds":["k2"],"role":"user","blocks":[{"text":{"content":${JSONObject.quote(user)}}}]},""" +
                    """{"id":"k2","parentId":"k1","childrenMessageIds":[],"role":"assistant","blocks":[{"text":{"content":${JSONObject.quote(assistant)}}}]}]}"""
            ),
            "kimi", "Kimi", "https://www.kimi.com/chat/chat-1", "Kimi", timestamp
        )

        for ((name, transcript) in listOf(
            "gemini" to gemini,
            "deepseek" to deepseek,
            "perplexity" to perplexity,
            "claude" to claude,
            "chatgpt" to chatgpt,
            "grok" to grok,
            "kimi" to kimi
        )) {
            assertNotNull("$name must produce a transcript", transcript)
            val messages = transcript!!.messages
            assertEquals("$name: user then assistant", listOf("user", "assistant"), messages.map { it.role })
            val answer = messages[1].segments.joinToString("\n") { it.content }
            assertTrue("$name: the table survives", answer.contains("| Liquid IV | 500mg |"))
            assertTrue("$name: the code survives", answer.contains("def ratio(na, k):"))
            assertTrue(
                "$name: the fence is still a code segment",
                messages[1].segments.any { it.type == "code" && it.content.contains("def ratio") }
            )
            assertEquals("$name: the reader is named", DataLayerMechanism.forProvider(name)!!.label, transcript.dataLayerSource)
        }
    }

    // ── the gap r277 named: the scroll path now reads the healed selector too ──────────────────────

    private fun profile() = ScraperProfile(
        providerId = "gemini",
        displayName = "Gemini",
        hostPatterns = listOf("gemini.google.com"),
        messageTurnSelector = "message-content",
        userMessageSelector = "user-query",
        assistantMessageSelector = "model-response",
        codeBlockSelector = "pre code",
        stripSelectors = emptyList()
    )

    @Test
    fun theManualCaptureScriptCarriesTheHealedSelectorAheadOfTheProfilesOwn() {
        val script = TranscriptExtractor.buildManualCaptureScript(
            profile = profile(),
            sessionId = "ses_1",
            healedSelector = ".healed-turn"
        )
        assertTrue(script.contains("\"healedSelector\":\".healed-turn\""))
        val healedAt = script.indexOf("addAll(cfg.healedSelector);")
        val userAt = script.indexOf("addAll(cfg.userMessageSelector);")
        assertTrue("the healed selector must be collected at all", healedAt >= 0)
        assertTrue("the healed selector must come before the profile's own", healedAt < userAt)
    }

    @Test
    fun theManualCaptureScriptWithoutAHealedSelectorIsUnchanged() {
        val script = TranscriptExtractor.buildManualCaptureScript(profile(), "ses_2")
        assertFalse(script.contains("\"healedSelector\":"))
        assertTrue(script.contains("addAll(cfg.userMessageSelector);"))
    }

    /** The header the user keeps has to name the reader; a wrong file must be able to explain itself. */
    @Test
    fun theTranscriptHeaderNamesTheDataLayerWhenOneAnswered() {
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/c_abc123",
            pageTitle = "Salary",
            messages = listOf(
                com.multiai.browser.scraper.ExtractedMessage(
                    role = "user",
                    segments = listOf(
                        com.multiai.browser.scraper.TranscriptSegment("text", "", "hi")
                    )
                )
            ),
            timestampMs = timestamp,
            extractionTier = PageDataLayer.TIER,
            dataLayerSource = DataLayerMechanism.GEMINI.label
        )
        assertTrue(markdown.contains("- **Read from**: gemini batchexecute hNvQHb"))
        val domMarkdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/c_abc123",
            pageTitle = "Salary",
            messages = emptyList(),
            timestampMs = timestamp
        )
        assertFalse(domMarkdown.contains("**Read from**"))
    }
}
