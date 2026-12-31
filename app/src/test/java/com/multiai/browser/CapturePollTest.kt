package com.multiai.browser

import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.CapturePoll
import com.multiai.browser.scraper.CaptureStall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r365: the endpoint read's poll is driven here instead of being read.
 *
 * r385 changed what the poll is allowed to wait for, because his diagnostic file showed a read that started and then
 * produced nothing at all: `DATA_LAYER_START` at 19:02:37, no completion, no fallback, no ledger line. Two rules made
 * that possible - r358's "an unreadable status is not an ending" and r364's "no clock ends a capture" - and the
 * second test below is the one that used to say so approvingly.
 *
 * The rule now: a read that is progressing is never cut, and a read that has gone quiet is ended with a reason.
 * "Progressing" is the page saying a request of its own is in flight, which is a fact the page produced, not time
 * passing. No device is needed for any of this: the status source and the clock are both lambdas.
 */
class CapturePollTest {

    private fun poll(
        clock: () -> Long,
        readStatus: suspend () -> String?,
        isCancelled: () -> Boolean = { false }
    ): CapturePoll.Result = runBlocking {
        CapturePoll.untilFinished(
            isCancelled = isCancelled,
            readStatus = readStatus,
            isFinished = { raw -> CaptureOutcome.isFinished(raw) },
            waitOf = { raw -> CaptureOutcome.waitOf(raw) },
            pause = { },
            now = clock
        )
    }

    @Test
    fun aReadWithARequestOfThePagesOwnInFlightIsNeverCutByTime() {
        // Ten minutes of waiting, five seconds at a time, and the only thing that ends it is the person's cancel.
        var clock = 0L
        var polls = 0
        val result = poll(
            clock = { clock },
            readStatus = {
                polls++
                clock += 5_000L
                "{\"done\":false,\"inFlight\":true}"
            },
            isCancelled = { polls >= 120 }
        )
        assertEquals(CapturePoll.Stop.CANCELLED, result.stop)
        assertEquals(120, polls)
        assertEquals(600_000L, result.waitedMs)
    }

    @Test
    fun aPageThatAnswersNothingIsEndedByTheSilenceWindow() {
        var clock = 0L
        var polls = 0
        val result = poll(
            clock = { clock },
            readStatus = {
                polls++
                clock += 5_000L
                null
            }
        )
        assertEquals(CapturePoll.Stop.STALLED_SILENT, result.stop)
        assertEquals(4, polls)
        assertEquals(CaptureStall.SILENT_MS, result.waitedMs)
        assertTrue(result.stalled)
        assertEquals(CaptureStall.Stop.SILENT, result.stallStop)
    }

    @Test
    fun aPageThatAnswersWithNothingRunningIsEndedByTheIdleWindow() {
        var clock = 0L
        var polls = 0
        val result = poll(
            clock = { clock },
            readStatus = {
                polls++
                clock += 5_000L
                "{\"done\":false,\"inFlight\":false}"
            }
        )
        assertEquals(CapturePoll.Stop.STALLED_IDLE, result.stop)
        assertEquals(4, polls)
        assertEquals(CaptureStall.Stop.IDLE, result.stallStop)
    }

    @Test
    fun theWindowIsMeasuredFromTheLastSignOfProgressNotFromTheStart() {
        // Nine minutes of a request in flight, then silence. The read must survive the nine minutes and still end
        // four polls after the page goes quiet - a total budget would have ended it long before.
        var clock = 0L
        var polls = 0
        val result = poll(
            clock = { clock },
            readStatus = {
                polls++
                clock += 5_000L
                if (polls <= 108) "{\"done\":false,\"inFlight\":true}" else null
            }
        )
        assertEquals(CapturePoll.Stop.STALLED_SILENT, result.stop)
        assertEquals(112, polls)
        assertTrue(result.waitedMs > 500_000L)
    }

    @Test
    fun thePollReturnsTheStatusThePageFinishedWith() {
        var clock = 0L
        var polls = 0
        val result = poll(
            clock = { clock },
            readStatus = {
                polls++
                clock += 1_000L
                if (polls == 3) "{\"done\":true}" else "{\"done\":false,\"inFlight\":true}"
            }
        )
        assertEquals(CapturePoll.Stop.FINISHED, result.stop)
        assertEquals("{\"done\":true}", result.lastStatus)
        assertEquals(3, polls)
        assertFalse(result.stalled)
    }

    @Test
    fun cancellingBeforeTheFirstPollReturnsCancelled() {
        var polls = 0
        val result = poll(
            clock = { 0L },
            readStatus = { polls++; "{\"done\":false}" },
            isCancelled = { true }
        )
        assertEquals(CapturePoll.Stop.CANCELLED, result.stop)
        assertNull(result.lastStatus)
        assertEquals(0, polls)
    }

    @Test
    fun theStatusAWebViewActuallyReturnsIsUnderstood() {
        // `WebView.evaluateJavascript` hands back a JSON-encoded **string**: quotes and escapes included. r358's
        // isFinished parsed the raw value, so `JSONObject` threw on every real answer, `done` was never true, and
        // every data-layer read polled forever. This is the exact shape the phone sends.
        val quoted = "\"{\\\"done\\\":true,\\\"ok\\\":true,\\\"payload\\\":\\\"[]\\\"}\""
        assertTrue(CaptureOutcome.isFinished(quoted))
        assertEquals(CaptureOutcome.Wait.IDLE, CaptureOutcome.waitOf(quoted))
        // And a bare object, which is what the tests above and the start-answer readers use, still works.
        assertTrue(CaptureOutcome.isFinished("{\"done\":true}"))
        assertEquals(CaptureOutcome.Wait.SILENT, CaptureOutcome.waitOf(null))
        assertEquals(CaptureOutcome.Wait.SILENT, CaptureOutcome.waitOf("null"))
    }
}
