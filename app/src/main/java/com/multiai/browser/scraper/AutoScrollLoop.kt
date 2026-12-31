package com.multiai.browser.scraper

/**
 * r365: the auto-scroll capture's loop, moved out of the ViewModel so it can be driven by a test.
 *
 * r364 removed the loop's step ceiling (`AUTO_SCROLL_MAX_STEPS = 240`) and its budget (`AUTO_SCROLL_BUDGET_MS`).
 * The test that was supposed to pin that only scanned the ViewModel's text for the two constant names, so a ceiling
 * re-introduced under a different name would have passed it. The parent's own mutation proved it: bound the loop to
 * one step and `NoCaptureClockTest` stayed green.
 *
 * The fix is to make the loop a thing that takes its steps from outside. [run] knows nothing about a WebView: the
 * step source, the pause and the two conditions are all parameters, so a test can hand it a step source that never
 * stops and assert it is still stepping a thousand steps later. The loop's only exits are [Exit]'s three, and none
 * of them is a count or a clock.
 *
 * `atTop` survives as an input on purpose: r364 removed the top as an *ending*, not as a fact. The page still
 * reports whether its scroller is at the top, and the loop pauses longer there and while the page is loading,
 * because that is when a page is fetching the previous batch. It changes the pause, never the exit.
 */
object AutoScrollLoop {

    /** The pause between two scroll steps when the page is quiet. r218's value, unchanged. */
    const val STEP_DELAY_MS = 380L

    /** The pause while the page is still loading or sitting at the top, so a batch has time to render. */
    const val LOADING_DELAY_MS = 1_000L

    /** What one scroll step reported. [answered] is false when the page did not answer at all. */
    data class Step(val atTop: Boolean, val pageLoading: Boolean, val answered: Boolean)

    /**
     * The only ways the loop ends.
     *
     * There is no fourth entry and there cannot be one without this enum changing: a ceiling, a deadline or a
     * "reached the top" ending would each have to appear here, and [AutoScrollLoopTest] asserts the set.
     */
    enum class Exit { CANCELLED, SESSION_GONE, PAGE_STOPPED_ANSWERING }

    /** How long to pause after [step]. A value, so a test asserts the milliseconds rather than the branch. */
    fun pauseFor(step: Step): Long =
        if (step.atTop || step.pageLoading) LOADING_DELAY_MS else STEP_DELAY_MS

    /**
     * Step until the person cancels, the capture session is gone, or the page stops answering.
     *
     * No iteration count and no elapsed time is taken, which is the point: there is nothing here for a clock to be
     * compared against.
     */
    suspend fun run(
        isCancelled: () -> Boolean,
        hasSession: () -> Boolean,
        step: suspend () -> Step,
        pause: suspend (Long) -> Unit
    ): Exit {
        while (true) {
            if (isCancelled()) return Exit.CANCELLED
            if (!hasSession()) return Exit.SESSION_GONE
            val next = step()
            if (!next.answered) return Exit.PAGE_STOPPED_ANSWERING
            pause(pauseFor(next))
        }
    }
}
