package com.multiai.browser.scraper

/**
 * r361: the history sweep's clock, and the sentence it owes when the clock is what stopped it.
 *
 * The sweep ([TranscriptExtractor.buildScrollUpHydrationScript]) had one fixed deadline, 90 s, and it stopped
 * on it with the same reason a page that ran out of iterations gets. Two things were wrong with that:
 *
 * - a page that is still loading older turns at 90 s is not a page that failed, it is a page that is working,
 *   and cutting it there loses history that a few more seconds would have produced. The person who reported it
 *   asked for a longer timer; a longer fixed timer only moves the same cut further out, which is why this is a
 *   deadline that moves on progress instead;
 * - when it does stop on the clock, "hydration limit reached" reads like the sweep finished its job. It has to
 *   say that time stopped it, so the file cannot be read as the whole conversation.
 *
 * The rule is the one [DataLayerBudget] already uses for the endpoint read, with the sweep's own progress
 * signal: turns and scroll height. The deadline is the base budget; every cycle that reports growth pushes the
 * deadline forward; and the deadline never passes [HARD_CEILING_MS].
 *
 * The numbers, and why they are these:
 * - [BASE_MS] is the budget the sweep already had. Nothing that finished before waits longer.
 * - [NO_PROGRESS_MS] is longer than one full sweep cycle (a 1.8 s settle plus a 120 ms step, and up to 3.5 s
 *   when a spinner or a mutation is still visible), so a single quiet cycle does not end the sweep. Twelve
 *   seconds is roughly four quiet cycles: enough to tell "the page paused between batches" from "the page is
 *   done loading".
 * - [HARD_CEILING_MS] is twice the base budget and is the point past which a page is not slow, it is wedged.
 *   A sweep that keeps growing keeps going, but never past this.
 */
object HydrationBudget {

    /** The sweep's own budget when its caller does not pass one. Unchanged from before this round. */
    const val BASE_MS = 90_000L

    /** The longest the sweep may run, however much progress the page keeps reporting. */
    const val HARD_CEILING_MS = 180_000L

    /** How long the page may go without growing a turn or a pixel before the base budget is allowed to stop it. */
    const val NO_PROGRESS_MS = 12_000L

    /**
     * The ceiling for a sweep whose caller gave it [baseBudgetMs].
     *
     * A caller that already allows more than the ceiling keeps its own budget: this raises a short budget, it
     * never shortens a long one. A short budget is doubled rather than raised to the ceiling, so a caller that
     * asked for 20 s is not made to wait 180 s for a page it only meant to glance at.
     */
    fun hardCeilingFor(baseBudgetMs: Long): Long {
        if (baseBudgetMs >= HARD_CEILING_MS) return baseBudgetMs
        val doubled = if (baseBudgetMs > HARD_CEILING_MS / 2) HARD_CEILING_MS else baseBudgetMs * 2
        return minOf(doubled, HARD_CEILING_MS)
    }

    /**
     * Whether the base budget has run out and nothing has moved since.
     *
     * [msSinceProgress] is the age of the last turn count or scroll height change. A page that grew within
     * [NO_PROGRESS_MS] is still working, whatever the clock says.
     */
    fun mayStopOnClock(baseBudgetMs: Long, elapsedMs: Long, msSinceProgress: Long): Boolean =
        elapsedMs >= baseBudgetMs && msSinceProgress >= NO_PROGRESS_MS

    /** Whether the sweep must stop regardless of progress. */
    fun pastCeiling(baseBudgetMs: Long, elapsedMs: Long): Boolean =
        elapsedMs >= hardCeilingFor(baseBudgetMs)

    /**
     * True for the completion reasons that mean the clock stopped the sweep while the page was still loading.
     * The sweep reports these instead of the one "limit reached" reason, so the file can tell the two apart.
     */
    fun stoppedOnClock(completionReason: String): Boolean =
        completionReason.startsWith(CLOCK_REASON_PREFIX)

    /** The reason the sweep reports when the clock, not the page, ended it. */
    const val CLOCK_REASON_PREFIX = "hydration_clock_limit"

    /** The reason the sweep reports when it ran out of its own steps rather than time. */
    const val ITERATION_REASON = "hydration_iteration_limit"

    /** Whether the sweep stopped because it ran out of steps. */
    fun stoppedAtIterationLimit(completionReason: String): Boolean = completionReason == ITERATION_REASON

    /**
     * The note the transcript file carries when the sweep stopped on its clock.
     *
     * The header's usual boundary note says the oldest turns may be missing, which is true but does not say
     * why. This one names the time limit and the seconds it ran, so a file that is short because of time cannot
     * be read as a file that is short because the conversation ended.
     */
    fun clockLimitNote(elapsedMs: Long): String =
        "The history sweep stopped on its time limit after " + (elapsedMs / 1000L) +
            " s while the page was still loading older turns; the turns above the last one it rendered are " +
            "not in this file."

    /**
     * The note for a sweep that ran out of steps rather than time.
     *
     * The sweep has a step ceiling (200, raised to 400 while the page keeps growing). A page that reaches it has
     * not been read to its top, and the file must say which ceiling stopped it and how far it got - a note that
     * says only "the oldest turns may be missing" is the same silence at a smaller size.
     */
    fun iterationLimitNote(iterations: Int, turns: Int): String =
        "The history sweep stopped at its own step limit after " + iterations + " steps with " + turns +
            " turn(s) rendered, so the turns above those are not in this file."
}
