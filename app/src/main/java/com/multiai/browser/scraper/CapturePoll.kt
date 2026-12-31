package com.multiai.browser.scraper

/**
 * r365: the endpoint read's poll, moved out of the ViewModel so a status source that never finishes can be driven
 * by a test.
 *
 * r364 removed the extraction deadline (`EXTRACTION_TIMEOUT_MS = 180_000L`) and the endpoint read's own ceiling
 * (`DataLayerBudget.HARD_CEILING_MS = 30_000L`). What was left was a scan of the ViewModel's text for the constant
 * names. This is the behaviour those clocks used to end.
 *
 * `isFinished(null)` is false, so a status that could not be read is not an ending. That is r358's rule (the old
 * `?: true` treated one failed evaluate as "done"), and it is now something a test drives rather than something a
 * comment claims.
 *
 * r385: that rule, with r364's missing clock, left the poll with **no exit at all** - and his diagnostic file shows
 * exactly what that looks like: `DATA_LAYER_START` at 19:02:37 and then nothing, no completion, no fallback, no
 * ledger line. So the poll now ends on silence as well as on an answer or a cancel, using [CaptureStall]: while the
 * page reports a request of its own in flight the read is progressing and nothing here ends it, and when the page
 * goes quiet for [CaptureStall.SILENT_MS] or answers with nothing running for [CaptureStall.IDLE_MS] the poll
 * returns with the reason instead of waiting for a decision that will never come.
 *
 * [Result.waitedMs] is how long the read ran, which is the number the ledger and the sentence both need.
 */
object CapturePoll {

    enum class Stop {
        /** The page reported its own read finished. */
        FINISHED,

        /** The person stopped it. */
        CANCELLED,

        /** The page stopped answering. */
        STALLED_SILENT,

        /** The page answers and nothing of its own is running. */
        STALLED_IDLE
    }

    data class Result(
        val lastStatus: String?,
        val stop: Stop,
        val waitedMs: Long
    ) {
        /** True when the read ended because the page stopped making progress. */
        val stalled: Boolean get() = stop == Stop.STALLED_SILENT || stop == Stop.STALLED_IDLE

        /** The same ending in [CaptureStall]'s vocabulary, for the status word. */
        val stallStop: CaptureStall.Stop
            get() = when (stop) {
                Stop.STALLED_SILENT -> CaptureStall.Stop.SILENT
                Stop.STALLED_IDLE -> CaptureStall.Stop.IDLE
                else -> CaptureStall.Stop.NONE
            }
    }

    /**
     * Poll until [isFinished] accepts a status, until [isCancelled], or until the page has been quiet for longer
     * than [CaptureStall] allows.
     *
     * [now] is injected so the silence rule is a thing a test drives without sleeping, the same reason
     * [DataLayerBudget.shouldStop] takes an elapsed time it ignores.
     */
    suspend fun untilFinished(
        isCancelled: () -> Boolean,
        readStatus: suspend () -> String?,
        isFinished: (String?) -> Boolean,
        waitOf: (String?) -> CaptureOutcome.Wait,
        pause: suspend (Long) -> Unit,
        now: () -> Long
    ): Result {
        val startedAt = now()
        var lastRaw: String? = null
        var lastProgressAt = startedAt
        while (true) {
            if (isCancelled()) return Result(lastRaw, Stop.CANCELLED, now() - startedAt)
            pause(DataLayerBudget.POLL_INTERVAL_MS)
            val raw = readStatus()
            if (raw != null) lastRaw = raw
            if (isFinished(raw)) return Result(lastRaw, Stop.FINISHED, now() - startedAt)
            val wait = waitOf(raw)
            val at = now()
            if (wait == CaptureOutcome.Wait.IN_FLIGHT) lastProgressAt = at
            when (CaptureStall.evaluate(wait, at - lastProgressAt)) {
                CaptureStall.Stop.SILENT -> return Result(lastRaw, Stop.STALLED_SILENT, at - startedAt)
                CaptureStall.Stop.IDLE -> return Result(lastRaw, Stop.STALLED_IDLE, at - startedAt)
                CaptureStall.Stop.NONE -> Unit
            }
        }
    }
}
