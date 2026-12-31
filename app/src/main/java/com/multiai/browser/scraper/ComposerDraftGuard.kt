package com.multiai.browser.scraper

/**
 * r256: the rule that decides whether the app may type into a composer.
 *
 * The app types into a provider's message box in five places (handoff brief, summarizer prompt, in-page
 * tool result, retry, quick summary). Until this round every one of them wrote first and asked nothing,
 * so a paragraph the user had half-typed was silently replaced by a brief. That is the worst kind of
 * failure this app can have: it destroys the user's own words, it is not undoable from the app, and it
 * looks like the user's mistake.
 *
 * The rule is deliberately not "is the composer empty". A composer that holds text *this app* typed is
 * ours to replace: a retry after a failed verification, or a tool result replacing the preamble, both
 * type over our own last message. So the app stamps what it writes, and the stamp is what makes the
 * difference:
 *
 * - [OWNER_ATTRIBUTE] on the composer element holds [OWNER_TOKEN], written at the same moment as the text.
 * - [LENGTH_ATTRIBUTE] holds the length of the text the app wrote, so a brief the user then edited is not
 *   mistaken for an untouched one.
 *
 * Anything else non-empty is the user's, and the app stops with [stopMessage].
 *
 * This object is the rule, and `HandoffInjector.buildInjectPromptScript` carries the same rule into the
 * page as JavaScript. The two are kept in step by tests on both sides: this one on the decision, and a
 * shape test on the script. A decision this important should not exist only inside a string.
 *
 * Known hole, stated rather than hidden: if the user edits our text and the edit leaves the length
 * unchanged, the stamp still matches and the app replaces it. Detecting that properly needs a content
 * comparison of the whole composer, which is exactly what the round's instruction ruled out, so the hole
 * is accepted and written down.
 */
object ComposerDraftGuard {

    /** Attribute the app sets on a composer it has written into. */
    const val OWNER_ATTRIBUTE = "data-multiai-owner"

    /** Attribute holding the length of the text the app wrote, used to notice a later edit. */
    const val LENGTH_ATTRIBUTE = "data-multiai-written-len"

    /** The value of [OWNER_ATTRIBUTE] that marks text as the app's. */
    const val OWNER_TOKEN = "multiai"

    /** The reason string the injected script returns when it refuses to type. */
    const val REASON_DRAFT_PRESENT = "composer-draft-present"

    /** How much of the user's text is quoted back in [stopMessage]. */
    const val PREVIEW_CHARS = 80

    /**
     * What the composer holds, from the app's point of view.
     */
    sealed class Outcome {
        /** Nothing there: type. */
        object Empty : Outcome()

        /**
         * Text this app wrote and the user has not edited since, so replacing it is not destructive.
         * [sameRun] is false when the stamp is from an earlier session.
         */
        data class OursToReplace(val sameRun: Boolean) : Outcome()

        /** The user's own text: do not type. */
        data class UserDraft(val preview: String, val length: Int) : Outcome()
    }

    /**
     * The decision. [existingText] is the composer's current text as the page reads it,
     * [ownerToken] and [writtenLength] come from the two attributes (-1 when absent), and
     * [currentToken] is [OWNER_TOKEN] for this build.
     */
    fun evaluate(
        existingText: String,
        ownerToken: String?,
        writtenLength: Int,
        currentToken: String = OWNER_TOKEN
    ): Outcome {
        val text = normalise(existingText)
        if (text.isEmpty()) return Outcome.Empty
        val ours = ownerToken != null && ownerToken == currentToken
        if (ours && writtenLength == text.length) return Outcome.OursToReplace(sameRun = true)
        return Outcome.UserDraft(preview = previewOf(text), length = text.length)
    }

    /**
     * The sentence the user sees when the guard stops an injection. It names what happened, says the app
     * did not touch the text, and leaves the choice to him.
     */
    fun stopMessage(preview: String): String {
        val quoted = preview.trim().take(PREVIEW_CHARS)
        val shown = if (quoted.isEmpty()) "" else " It starts \"" + quoted + "\"."
        return "There is already text in the message box that this app did not type, so nothing was " +
            "typed over it.$shown Clear it or send it, then start the handoff again."
    }

    /** The same normalisation the injected script applies: zero-width characters, CRLF, surrounding space. */
    fun normalise(raw: String): String =
        raw.replace("\u200B", "").replace("\r\n", "\n").trim()

    private fun previewOf(text: String): String {
        val oneLine = text.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= PREVIEW_CHARS) oneLine else oneLine.substring(0, PREVIEW_CHARS)
    }
}
