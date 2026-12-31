package com.multiai.browser.scraper

/**
 * r361, cut down at r364: what a scroll capture is allowed to say about the page while the person scrolls.
 *
 * r361 gave this object a rule for "the capture has reached the top of the conversation": three seconds held at the
 * top with nothing grown, no mutation for 1.5 s and no visible spinner. r364 removes the top as an *ending*: his
 * words are that scrolling up keeps working until he presses the icon, which saves the turns detected at that moment,
 * or X, which stops the mode. A capture no longer ends by itself, so nothing decides a top any more.
 *
 * What survives is the one fact the save sentence needs: was the page still loading when the person stopped. That is
 * a report, not a clock - it does not end anything, it changes the sentence from "saved what you had" to "saved what
 * you had while the page was still fetching older turns".
 */
object ManualCaptureTop {

    /** How recent a DOM mutation or a spinner has to be to count as "still loading". */
    const val LOADING_WINDOW_MS = 1_500L

    /** Whether the page is still fetching or rendering something, whatever the scroll position says. */
    fun pageStillLoading(spinnerVisible: Boolean, msSinceMutation: Long): Boolean =
        spinnerVisible || msSinceMutation < LOADING_WINDOW_MS

    /**
     * The sentence for a capture the person saved while the page was still loading older turns.
     *
     * Separate from the plain save sentence because the two causes need different actions: this one is fixed by
     * waiting a moment and pressing save again, the plain one has no cause to name.
     */
    fun stillLoadingSentence(turns: Int): String =
        "Saved " + turns + " turns. The page was still loading older messages when you saved, so older turns may " +
            "be missing: give it a few more seconds and press save again."
}
