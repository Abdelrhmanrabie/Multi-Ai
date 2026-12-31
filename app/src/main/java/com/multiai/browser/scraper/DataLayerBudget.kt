package com.multiai.browser.scraper

/**
 * r364: how long a page-data read is allowed to run - which is now "until it answers or the user stops it".
 *
 * This object used to hold a deadline: a per-mechanism base budget, a step that walked it forward while the page
 * reported a request still open, and a hard ceiling past which the read was declared dead. He removed it. His words:
 * remove any timeout entirely, in both endpoint and scroll capture, and give endpoint mode a Cancel button so a
 * capture that would run forever can be stopped by the person holding the phone.
 *
 * What is left is the rule that replaced it, and it has no clock in it at all:
 *
 * - a read is over when the page says it is over ([shouldStop] with `done`), or
 * - when the user cancelled ([shouldStop] with `cancelled`).
 *
 * Nothing else ends it. [shouldStop] takes the elapsed time as a parameter **on purpose**: the test that proves the
 * clock is gone passes `Long.MAX_VALUE` and expects `false`. A rule that ignored time could not be tested that way.
 *
 * The one thing that stays is the retry: a read that *fails* (the page's own fetch errors, or its status says the
 * read did not finish) is retried once. That is not a clock - it fires on an answer, not on a wait.
 */
object DataLayerBudget {

    /** The same cadence the tiers below use: 250 ms is invisible to a person and far fewer IPC calls. */
    const val POLL_INTERVAL_MS = 250L

    /** One attempt, one retry on a failure the page reported. A third attempt is not a budget, it is a delay. */
    const val MAX_ATTEMPTS = 2

    /**
     * Whether the read is over.
     *
     * [elapsedMs] is accepted and ignored: it is here so that "the clock cannot end this" is a thing a test can
     * assert, rather than a thing a reader has to believe. `done` is the page's own answer and `cancelled` is the
     * person's; those are the only two exits.
     */
    fun shouldStop(done: Boolean, cancelled: Boolean, elapsedMs: Long): Boolean = done || cancelled

    /**
     * r384: whether a status the page produced is a failure the page itself reported, which is the only thing the
     * retry above fires on.
     *
     * The retry has been described in this file's header since r364 and was never implemented: the loop in
     * `BrowserViewModel.readPageDataLayer` never advanced its attempt counter and left the loop after the first poll
     * whatever the page had said. A read the page reported as failed - an HTTP 400 from a rotated `at` token is the
     * common one on Gemini - therefore ended the endpoint attempt on its first answer and dropped the capture into
     * the scroll route, with no second try and no sentence. The predicate lives here rather than in the loop so a
     * test can drive it, which is the same reason [shouldStop] is a function.
     *
     * `error:` is [PageDataLayer.describeStatus]'s prefix for "the page reported its own read failed". An empty
     * payload is an answer, not a failure; a skip is this build declining to start; a cancelled read never reaches
     * this function.
     */
    fun retryAfterFailure(status: String): Boolean = status.startsWith("error:")

    /**
     * What the person sees when they cancel an endpoint read.
     *
     * [pageAnswered] is whether the page had answered its own request by then. That is the fact the app actually
     * holds: a cancelled read has no message count to report, because the payload is only parsed once it is whole,
     * and inventing a number would be worse than saying which of the two states it was in.
     */
    fun cancelMessage(providerLabel: String, pageAnswered: Boolean): String = if (pageAnswered) {
        "Cancelled the " + providerLabel + " read after the page answered. The transcript was not built, so " +
            "nothing was saved."
    } else {
        "Cancelled the " + providerLabel + " read before it answered, so nothing was read and nothing was saved."
    }

    /** What the person sees when the scroll capture then found nothing at all. */
    fun emptyScrollMessage(providerLabel: String): String =
        "The scroll capture read nothing from this " + providerLabel + " page, so nothing was saved."
}
