package com.multiai.browser.scraper

/**
 * r276: how the raw transcript file is handed to a provider page, as a rule rather than a burst of JavaScript.
 *
 * Their injector (`MoveChat src/content/injectors/chatgpt.ts:96-127`, MIT) rotates over three ways of delivering a
 * file - the page's file input, a paste event carrying the file, and a drop event - and waits `uploadGraceMs`
 * between them, because an upload is asynchronous: the page has not drawn the attachment the instant the event is
 * dispatched. This is that rule, with two things they do not do:
 *
 *  * a method that has been tried is never tried again, so a paste that quietly worked and then a drop cannot put
 *    two copies of the brief in one chat;
 *  * the decision to stop is the file's **name** appearing on the page, not the event being accepted. A paste the
 *    page cancelled is not a paste that attached anything.
 *
 * The first method is the native picker, which is what our app already does on Android: clicking the page's input
 * opens `onShowFileChooser` and we hand the page a real content URI. Paste and drop are the fallbacks for pages
 * that render no usable input.
 */
enum class AttachMethod { CHOOSER, PASTE, DROP }

data class AttachmentRotationState(
    /** Every method already dispatched, in order. Never re-entered. */
    val attempted: List<AttachMethod> = emptyList(),
    /** When the last method was dispatched, so the next one waits for the upload to show or not. */
    val lastAttemptAtMs: Long = 0L,
    /** The method the file's name appeared after, or null. Set means done. */
    val verifiedBy: AttachMethod? = null
) {
    val finished: Boolean
        get() = verifiedBy != null || attempted.size >= AttachmentRotation.ORDER.size
}

object AttachmentRotation {

    /** The order: the picker we already use, then the two synthetic paths. */
    val ORDER: List<AttachMethod> = listOf(AttachMethod.CHOOSER, AttachMethod.PASTE, AttachMethod.DROP)

    /**
     * How long a method is given to show its result before the next one is tried. Their value is 4 s; ours is a
     * little shorter because a handoff is a spinner in front of the user, and the name check is cheap enough to run
     * at the end of it as well.
     */
    const val UPLOAD_GRACE_MS = 2_500L

    /** The whole rotation's budget. Their loop runs 20 s; ours is shorter for the same reason. */
    const val TOTAL_BUDGET_MS = 15_000L

    /**
     * The method to try now, or null when there is nothing left to try or the last one has not had its grace yet.
     * A verified state returns null for ever.
     */
    fun nextMethod(
        state: AttachmentRotationState,
        nowMs: Long,
        graceMs: Long = UPLOAD_GRACE_MS
    ): AttachMethod? {
        if (state.verifiedBy != null) return null
        val next = ORDER.firstOrNull { it !in state.attempted } ?: return null
        if (state.attempted.isEmpty()) return next
        return if (nowMs - state.lastAttemptAtMs >= graceMs) next else null
    }

    fun recordAttempt(
        state: AttachmentRotationState,
        method: AttachMethod,
        nowMs: Long
    ): AttachmentRotationState {
        if (method in state.attempted) return state
        return state.copy(attempted = state.attempted + method, lastAttemptAtMs = nowMs)
    }

    fun recordVerified(state: AttachmentRotationState, method: AttachMethod): AttachmentRotationState =
        state.copy(verifiedBy = method)

    /** The sentence the user sees when the file landed, naming the way it landed and the provider it landed on. */
    fun successSentence(providerLabel: String, method: AttachMethod): String = when (method) {
        AttachMethod.CHOOSER -> "Attached through $providerLabel's own file picker."
        AttachMethod.PASTE -> "Attached by pasting the file into $providerLabel."
        AttachMethod.DROP -> "Attached by dropping the file onto $providerLabel."
    }

    /** And when it did not: the brief still goes, and the user is told the file did not. */
    fun failureSentence(providerLabel: String, fileName: String): String =
        "$providerLabel did not show $fileName after all three ways of sending it, so the brief goes without the file."
}
