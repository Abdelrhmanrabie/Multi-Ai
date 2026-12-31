package com.multiai.browser

import com.multiai.browser.scraper.DataLayerRoutes
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r327: the routes the readers ask, asserted as URLs rather than as fragments.
 *
 * r326 shipped the HuggingChat reader with tests that asserted the script *contains* `/api/conversation/`.
 * That pins the fragment and nothing around it: the `/chat` prefix, the order of the two routes and the query
 * suffix could each be mutated with the suite still green, because no assertion ever looked at the assembled
 * address - and the page script cannot be executed by a JVM test, so the address only becomes visible to a test
 * when it is a value the script interpolates.
 *
 * The script now builds its URLs from [DataLayerRoutes], so the URL a reader asks is a value a test can spell
 * out. Each test here does two things: it pins the assembled URL for a concrete id, and it pins the assembly
 * in the script text so the script cannot drift away from the value.
 */
class DataLayerRoutesTest {

    private val hfId = "65f1a2b3c4d5e6f708192a3b"

    @Test
    fun theHuggingChatRoutesAreTheUrlsTheScriptAsks() {
        assertEquals(
            "the plain route first, then the v2 route, under the /chat mount (promptfold hf-chat-api.ts:78-81)",
            listOf(
                "/chat/api/conversation/65f1a2b3c4d5e6f708192a3b",
                "/chat/api/v2/conversations/65f1a2b3c4d5e6f708192a3b"
            ),
            DataLayerRoutes.huggingChatRoutes("huggingface.co", hfId)
        )
    }

    @Test
    fun aHuggingChatForkAsksTheRoutesWithoutTheChatPrefix() {
        assertEquals(
            "capture.ts:213 - only huggingface.co itself mounts chat-ui under /chat",
            listOf(
                "/api/conversation/65f1a2b3c4d5e6f708192a3b",
                "/api/v2/conversations/65f1a2b3c4d5e6f708192a3b"
            ),
            DataLayerRoutes.huggingChatRoutes("eu.huggingface.co", hfId)
        )
    }

    @Test
    fun theScriptAssemblesTheHuggingChatUrlsFromThoseValues() {
        val script = PageDataLayer.buildReadScript("huggingchat")
        assertTrue(
            "the prefix must be the value, not a literal the test cannot see",
            script.contains("host === 'huggingface.co' ? '/chat' : ''")
        )
        assertTrue(
            "the first route must be the prefix plus the conversation path plus the encoded id",
            script.contains("hfBase + '/api/conversation/' + encodeURIComponent(hfId)")
        )
        assertTrue(
            "the second route must be the prefix plus the v2 path plus the encoded id",
            script.contains("hfBase + '/api/v2/conversations/' + encodeURIComponent(hfId)")
        )
        assertTrue(
            "the plain route is asked before the v2 route",
            script.indexOf("hfBase + '/api/conversation/'") < script.indexOf("hfBase + '/api/v2/conversations/'")
        )
    }

    @Test
    fun theGrokUrlKeepsTheResponsesQuery() {
        assertEquals(
            "/rest/app-chat/conversations/abc-123/responses?includeThreads=true",
            DataLayerRoutes.grokResponses("abc-123")
        )
        val script = PageDataLayer.buildReadScript("grok")
        assertTrue(
            "the suffix is what makes the endpoint answer with responses; it must be in the script",
            script.contains("'/responses?includeThreads=true'")
        )
        assertTrue(script.contains("encodeURIComponent(grokMatch[1])"))
    }

    @Test
    fun theClaudeUrlKeepsItsTreeAndToolsQuery() {
        assertEquals(
            "/api/organizations/org-uuid/chat_conversations/conv-uuid" +
                "?tree=True&rendering_mode=messages&render_all_tools=true",
            DataLayerRoutes.claudeConversation("org-uuid", "conv-uuid")
        )
        val script = PageDataLayer.buildReadScript("claude")
        assertTrue(
            "a dropped query changes the payload - no tree, no tool blocks - not just the address",
            script.contains("'?tree=True&rendering_mode=messages&render_all_tools=true'")
        )
        assertTrue(script.contains("'/chat_conversations/'"))
        assertTrue(script.contains("'/api/organizations'"))
    }

    @Test
    fun theGeminiUrlKeepsItsSourcePathAndRpcId() {
        assertEquals(
            "/_/BardChatUi/data/batchexecute?rpcids=hNvQHb&source-path=%2Fapp&_reqid=123456&rt=c&hl=en",
            DataLayerRoutes.geminiBatchexecute(123456L, "en")
        )
        assertEquals(
            "the language is the page's, so it is the one part that may be absent",
            "/_/BardChatUi/data/batchexecute?rpcids=hNvQHb&source-path=%2Fapp&_reqid=123456&rt=c",
            DataLayerRoutes.geminiBatchexecute(123456L, null)
        )
        val script = PageDataLayer.buildReadScript("gemini")
        assertTrue(
            "the fixed head of the query must be the value, not a literal the test cannot see",
            script.contains("'rpcids=hNvQHb&source-path=%2Fapp&_reqid='")
        )
        assertTrue(script.contains("'&rt=c'"))
        assertTrue(script.contains("'/_/BardChatUi/data/batchexecute?'"))
    }

    @Test
    fun theTierOneClaudeReadAsksTheSameQueryAsTheDataLayer() {
        // The tier-1 reader builds the same URL in a second place; a dropped query there changes the payload
        // (no tree, no tool blocks) exactly as it would in the data layer, and no test pinned it.
        val script = TranscriptExtractor.buildSessionApiFetchScript("claude")
        assertTrue(
            "the tier-1 Claude read must ask for the tree and the tool blocks",
            script.contains("'?tree=True&rendering_mode=messages&render_all_tools=true'")
        )
    }
}
