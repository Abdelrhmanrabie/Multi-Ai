package com.multiai.browser.scraper

/**
 * r385: when a read that has stopped making progress is over.
 *
 * This object exists because of one diagnostic file. At 19:02:37 the app entered the endpoint path for Gemini, logged
 * `DATA_LAYER_START`, and then logged nothing at all: no completion, no fallback, no ledger line. The read had
 * started and never reached a decision. Two rules combined to make that possible and neither is wrong on its own:
 *
 * - r358: a status that could not be read is **not** a finished read, so a failed evaluate must not end anything
 *   (`CaptureOutcome.isFinished`).
 * - r364: no clock ends a capture, because he asked for a capture that is never cut by a deadline.
 *
 * Together they left a read with no exit at all: `evaluateJavascriptAsync` gives up after five seconds and answers
 * null, null is not "done", and there was nothing else to stop the loop. A read that stalls was therefore invisible
 * and permanent, which is the worst of both.
 *
 * The rule here is not a clock on the read, and it is deliberately not a total budget: a long conversation takes as
 * long as it takes, and while the page reports a request of its own in flight it is making progress and nothing here
 * fires. What ends is **silence**. Two kinds, both of them facts the page produced rather than time passing:
 *
 * - [SILENT_MS]: the page answered nothing at all for this long. Its JS is not running for this tab, or the evaluate
 *   calls are failing.
 * - [IDLE_MS]: the page answered, said it was not done, and said no request of its own was open for this long. The
 *   script it installed is wedged.
 *
 * Twenty seconds is four five-second evaluates, which is long enough that a busy main thread is not mistaken for a
 * dead one, and short enough that a person does not sit in front of a spinner wondering whether the app has frozen.
 */
object CaptureStall {

    /** How long a page may answer nothing at all before the read is over. */
    const val SILENT_MS = 20_000L

    /** How long a page may answer "not done, nothing in flight" before the read is over. */
    const val IDLE_MS = 20_000L

    enum class Stop {
        /** Keep waiting: the page is progressing, or it has not been quiet long enough yet. */
        NONE,

        /** The page stopped answering. */
        SILENT,

        /** The page answers, and nothing is running. */
        IDLE
    }

    /**
     * Whether [wait] has lasted long enough to end the read.
     *
     * [sinceProgressMs] is time since the last sign of progress, not since the read started, so a read that runs for
     * ten minutes and then goes quiet is ended by the same rule as one that never got going.
     */
    fun evaluate(wait: CaptureOutcome.Wait, sinceProgressMs: Long): Stop = when (wait) {
        // A request of the page's own is open. That is progress, and no clock here may cut it.
        CaptureOutcome.Wait.IN_FLIGHT -> Stop.NONE
        CaptureOutcome.Wait.SILENT -> if (sinceProgressMs >= SILENT_MS) Stop.SILENT else Stop.NONE
        CaptureOutcome.Wait.IDLE -> if (sinceProgressMs >= IDLE_MS) Stop.IDLE else Stop.NONE
    }

    /**
     * The status word a stalled read leaves behind, in the vocabulary `PageDataLayer.describeStatus` uses:
     * `stalled_silent:<ms>` or `stalled_idle:<ms>`, and empty for [Stop.NONE].
     *
     * The number is what the read waited, so the sentence the person reads can say it and the ledger can be added up.
     */
    fun statusWord(stop: Stop, waitedMs: Long): String = when (stop) {
        Stop.SILENT -> "stalled_silent:" + waitedMs
        Stop.IDLE -> "stalled_idle:" + waitedMs
        Stop.NONE -> ""
    }
}
