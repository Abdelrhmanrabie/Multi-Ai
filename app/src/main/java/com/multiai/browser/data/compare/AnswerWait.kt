package com.multiai.browser.data.compare

/**
 * r397: how long the compare waits for an answer, and what it is allowed to say when none arrives.
 *
 * The comparison used to send the prompt and read the tab once, immediately. A model that takes a second to
 * answer was therefore reported as "the prompt was sent, and no answer was read back" - and his screenshot shows
 * exactly that: Duck.ai had answered "Hi! What can I help you with?" while the app told him it had not. A single
 * look is not a wait, and a failure sentence for a success is the worst thing this app can print.
 *
 * The other half is the difference between two facts that the old sentence ran together:
 *
 *  - **the model did not answer**: nothing appeared on the page, so there was nothing to read;
 *  - **the model answered and this app could not read it**: the page grew, so something was written, and the
 *    profile's selectors found no turn in it.
 *
 * Only the second one is the app's own fault, and the sentence says which of the two it is.
 */
object AnswerWait {

    /** How often the page is asked whether it has grown. */
    const val POLL_INTERVAL_MS = 2_000L

    /** How long an answer may take before the app stops waiting. */
    const val ANSWER_WINDOW_MS = 60_000L

    /** How long a send may take before the app stops waiting for it. A hung page must not hang the row. */
    const val SEND_CEILING_MS = 45_000L

    /** Characters of growth that count as "the page wrote something". Below this a clock or a badge could trip it. */
    const val GROWTH_THRESHOLD = 24

    /** What one side's wait came to. */
    sealed class Verdict {
        /** A reply was read, and [text] is it. */
        data class Read(val text: String) : Verdict()

        /** The page grew after the send, and no turn could be read out of it. The answer exists; the reader missed it. */
        data class AnsweredUnreadable(val growth: Int, val waitedMs: Long) : Verdict()

        /** The page never grew: nothing was answered while the app was watching. */
        data class Silent(val growth: Int, val waitedMs: Long) : Verdict()

        /** The send itself did not finish inside [SEND_CEILING_MS]. */
        data class SendTimedOut(val waitedMs: Long) : Verdict()

        /** The send path refused, with its own reason. */
        data class SendFailed(val reason: String) : Verdict()

        /** r412: the target tab was closed while the app was waiting for its answer. */
        data object TabClosed : Verdict()
    }

    /**
     * Turns the evidence into a verdict.
     *
     * [growth] is how many characters the page gained since the prompt was sent, [answer] the text the reader
     * produced on the last attempt, and [waitedMs] how long the wait actually ran.
     */
    fun verdict(answer: String?, growth: Int, waitedMs: Long): Verdict = when {
        !answer.isNullOrBlank() -> Verdict.Read(answer.trim())
        growth >= GROWTH_THRESHOLD -> Verdict.AnsweredUnreadable(growth, waitedMs)
        else -> Verdict.Silent(growth, waitedMs)
    }

    /** The sentence for a side that has no answer, in the words the person needs to tell the two facts apart. */
    fun sentence(verdict: Verdict): String = when (verdict) {
        is Verdict.Read -> ""
        is Verdict.AnsweredUnreadable ->
            "the model answered, but this app could not read the reply: the page changed and no turn could be " +
                "read from it. The answer is on that tab."
        is Verdict.Silent ->
            "no answer appeared on the page in " + seconds(verdict.waitedMs) + "s, so there was nothing to read. " +
                "The model may still be working - open that tab to check."
        is Verdict.SendTimedOut ->
            "the send did not finish in " + seconds(verdict.waitedMs) + "s, so the app stopped waiting. The " +
                "prompt may be sitting in that tab's box, unsent."
        is Verdict.SendFailed -> verdict.reason.ifBlank { "the send failed and gave no reason" }
        is Verdict.TabClosed -> "the tab was closed before an answer was read."
    }

    /** Seconds, rounded to something a person would say. */
    fun seconds(waitedMs: Long): Long = ((waitedMs + 999L) / 1000L).coerceAtLeast(1L)

    /**
     * The last assistant turn of a conversation, which is the reply the compare is waiting for.
     *
     * The whole transcript is not the answer: a tab that was already in use would put every earlier turn into the
     * card. The last assistant turn is what was just written.
     */
    fun lastAnswer(turns: List<Pair<String, String>>): String? = turns
        .lastOrNull { (role, text) -> role == "assistant" && text.isNotBlank() }
        ?.second
        ?.trim()
}
