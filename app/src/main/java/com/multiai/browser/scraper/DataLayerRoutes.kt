package com.multiai.browser.scraper

/**
 * r327: the URLs the data-layer readers ask, as values.
 *
 * Why this exists: every reader's route was assembled inside the page script, and the tests could only assert
 * that the script *contains* a path fragment. That pins the fragment and nothing around it - r326 shipped with
 * exactly that hole, where the `/chat` prefix could become anything and every HuggingChat request would 404
 * with the suite still green. The script now interpolates these constants, and the tests assert the assembled
 * URL for a concrete id, so a changed route fails a test.
 *
 * Each builder mirrors the concatenation in [PageDataLayer.buildReadScript] one for one, including the parts
 * that are not a path: the host-dependent prefix and the query suffixes the endpoints need. The script applies
 * `encodeURIComponent` to the id it reads from the page; the builders take an id that is already in that form.
 *
 * Only the routes whose surrounding pieces were unpinned live here. A reader whose whole URL was already
 * asserted somewhere is left as it was - the r327 report names each one and the line that pins it.
 */
object DataLayerRoutes {

    // ── HuggingFace Chat ────────────────────────────────────────────────────────────────────────────
    //
    // chat-ui is under /chat on huggingface.co; a fork on another huggingface host has no prefix - the same
    // rule the source's adapter uses (promptfold@b3a5b949 apps/extension/src/content/capture.ts:213).

    /** The path chat-ui is mounted under on huggingface.co. */
    const val HUGGINGCHAT_PREFIX = "/chat"

    /** The plain conversation route (`hf-chat-api.ts:7`). */
    const val HUGGINGCHAT_CONVERSATION = "/api/conversation/"

    /** The v2 route, which answers with superjson (`hf-chat-api.ts:78-81`). */
    const val HUGGINGCHAT_CONVERSATION_V2 = "/api/v2/conversations/"

    /**
     * The two routes in the order the source tries them: the plain one first, the v2 one when the first
     * answers without messages (`hf-chat-api.ts:78-93`).
     */
    fun huggingChatRoutes(host: String, id: String): List<String> {
        val base = if (host == "huggingface.co") HUGGINGCHAT_PREFIX else ""
        return listOf(
            base + HUGGINGCHAT_CONVERSATION + id,
            base + HUGGINGCHAT_CONVERSATION_V2 + id
        )
    }

    // ── Grok ───────────────────────────────────────────────────────────────────────────────────────

    /** The conversation prefix; the id goes between this and [GROK_RESPONSES_SUFFIX]. */
    const val GROK_CONVERSATIONS = "/rest/app-chat/conversations/"

    /** The suffix without which the endpoint does not answer with the thread's responses. */
    const val GROK_RESPONSES_SUFFIX = "/responses?includeThreads=true"

    fun grokResponses(id: String): String = GROK_CONVERSATIONS + id + GROK_RESPONSES_SUFFIX

    // ── Claude ─────────────────────────────────────────────────────────────────────────────────────

    /** The organization list, and the prefix of the conversation route that follows it. */
    const val CLAUDE_ORGANIZATIONS = "/api/organizations"

    /** Between the organization id and the conversation id. */
    const val CLAUDE_CHAT_CONVERSATIONS = "/chat_conversations/"

    /** The query that asks for the tree, the messages rendering and every tool block. */
    const val CLAUDE_CONVERSATION_QUERY = "?tree=True&rendering_mode=messages&render_all_tools=true"

    fun claudeConversation(orgId: String, conversationId: String): String =
        CLAUDE_ORGANIZATIONS + "/" + orgId + CLAUDE_CHAT_CONVERSATIONS + conversationId +
            CLAUDE_CONVERSATION_QUERY

    // ── Gemini ─────────────────────────────────────────────────────────────────────────────────────
    //
    // batchexecute is a POST endpoint; the query carries the RPC id, the page source path and a request
    // id the page itself randomises. Only the random id and the page's language vary, so those are the
    // parts this builder takes and the rest is a value.

    /** The endpoint the page's own UI posts its RPCs to. */
    const val GEMINI_BATCHEXECUTE = "/_/BardChatUi/data/batchexecute"

    /** The fixed head of the query: the RPC id and the page's source path. */
    const val GEMINI_RPC_PREFIX = "rpcids=hNvQHb&source-path=%2Fapp&_reqid="

    /** The fixed tail: the streaming flag. */
    const val GEMINI_RPC_SUFFIX = "&rt=c"

    fun geminiBatchexecute(reqid: Long, lang: String?): String =
        GEMINI_BATCHEXECUTE + "?" + GEMINI_RPC_PREFIX + reqid + GEMINI_RPC_SUFFIX +
            (if (lang.isNullOrBlank()) "" else "&hl=" + lang)
}
