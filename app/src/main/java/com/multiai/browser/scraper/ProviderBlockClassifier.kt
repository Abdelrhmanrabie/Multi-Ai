package com.multiai.browser.scraper

import org.json.JSONObject

/**
 * r318: what a block of each provider's payload is, so every reader can report what it understood.
 *
 * `TranscriptIntegrity` and `ClaudeBlockClassifier` (r317) gave the Claude reader a block-level report. This
 * file gives the same answer for the four other readers whose payloads have a block taxonomy of their own.
 * Each function answers one question about one wire type, which is why it can be tested without a page.
 *
 * Sources, per provider:
 *
 * - **ChatGPT**: promptfold, MIT, `b3a5b949a9d00d56740cea61e8527bed17f4355e`,
 *   `packages/core/src/capture/platforms/chatgpt/chatgpt-api.ts:241-270` (hidden nodes and the system role
 *   are not the conversation, only user and assistant prose addressed to `all` is, canvas nodes are
 *   replayed, tool nodes are plumbing).
 * - **DeepSeek**: this app's own fragment handling, `TranscriptExtractor.parseDeepSeekHistoryJson`
 *   (`THINK`, `SEARCH`, `FILE`, everything else as text). The fragment types are DeepSeek's own wire types,
 *   so there is no third-party classifier to adopt here.
 * - **Kimi**: ophel, **GPL-3.0**, `cc7decd3`, `src/adapters/kimi-history-export.ts:558-600` (a `think` block
 *   is reasoning, a `text` block is the answer, file and image blocks are attachments). Copied as code under
 *   the user's 04:36 decision that the app stays private; the KDoc names the source.
 * - **Grok**: promptfold, MIT, `.../grok/grok-api.ts:37-70` (an `isControl` or `partial` record is not a
 *   turn; the sender value for the answer side is `grok`).
 */
object ProviderBlockClassifier {

    /** Every block is exactly one of these. [Content] and [Noise] are both "understood". */
    sealed interface Verdict {
        /** Prose the user read. */
        object Content : Verdict

        /** A known block that is not prose: plumbing, search results, reasoning, a control record. */
        object Noise : Verdict

        /** A block this app cannot account for. Named, so the file can say what it was. */
        data class Unknown(val hint: String, val preview: String) : Verdict
    }

    /**
     * ChatGPT's `content.content_type`.
     *
     * The types the app renders are `text` and `multimodal_text`. The ones it knows and drops are the
     * thinking and context carriers (`thoughts`, `reasoning_recap`, `model_editable_context`,
     * `user_editable_context`, `tether_browsing_code`) and the tool outputs (`code`, `execution_output`).
     * Anything else is a type this app has never seen and is named rather than dropped.
     */
    fun chatGpt(contentType: String, preview: String = ""): Verdict {
        return when (contentType.lowercase()) {
            "text", "multimodal_text" -> Verdict.Content
            "thoughts", "reasoning_recap", "model_editable_context", "user_editable_context",
            "tether_browsing_code", "code", "execution_output" -> Verdict.Noise
            else -> Verdict.Unknown(
                hint = if (contentType.isBlank()) "content_type:blank" else "content_type:" + contentType,
                preview = TranscriptIntegrity.preview(preview)
            )
        }
    }

    /** DeepSeek's fragment `type`. Everything that is not a known carrier is the answer text. */
    fun deepSeek(fragmentType: String): Verdict {
        return when (fragmentType.uppercase()) {
            "REQUEST", "RESPONSE" -> Verdict.Content
            // Reasoning, search results and files: known, and not part of the prose this reader writes.
            "THINK", "SEARCH", "FILE" -> Verdict.Noise
            else -> Verdict.Content
        }
    }

    /** One Kimi `blocks[]` entry. */
    fun kimi(block: JSONObject): Verdict {
        return when {
            block.has("text") -> Verdict.Content
            block.has("think") -> Verdict.Noise
            // An attachment the page showed and this reader does not render: named, so the file says so.
            block.has("file") -> Verdict.Unknown("block:file", TranscriptIntegrity.preview(block.toString()))
            block.has("image") -> Verdict.Unknown("block:image", TranscriptIntegrity.preview(block.toString()))
            else -> Verdict.Unknown("block:unknown", TranscriptIntegrity.preview(block.toString()))
        }
    }

    /** One Grok `responses[]` entry. */
    fun grok(item: JSONObject): Verdict {
        if (item.optBoolean("isControl", false) || item.optBoolean("partial", false)) return Verdict.Noise
        val sender = item.optString("sender").lowercase()
        return when (sender) {
            "human", "grok", "assistant", "" -> Verdict.Content
            else -> Verdict.Unknown(
                hint = "sender:" + sender,
                preview = TranscriptIntegrity.preview(item.toString())
            )
        }
    }
}
