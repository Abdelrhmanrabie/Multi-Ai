package com.multiai.browser

import com.multiai.browser.scraper.CaptureRouteLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r384: a capture press leaves one line, always, saying which mode it ran in and which route produced the file.
 * r385: and an attempt that never reaches a decision leaves two - a start with no end under it.
 *
 * The claims this file pins:
 *
 * 1. The line carries the facts a report about "endpoint mode stopped working" needs: the mode the app was actually
 *    in, what the endpoint attempt answered, how many messages it produced, how long it waited, what it was waiting
 *    on, and the decision.
 * 2. A start line and an end line are distinguishable, because a start with no end under it is the record of a read
 *    that never finished - the case his diagnostic file showed and the ledger could not describe.
 * 3. It is one line. A ledger whose records wrap is a ledger a person cannot read out and a program cannot split,
 *    and the whole point of this file is that it can be sent as-is.
 */
class CaptureRouteLedgerTest {

    private fun attempt(
        providerId: String = "gemini",
        mode: String = "endpoint_only",
        endpointStatus: String = "skipped:no_at_token",
        endpointMessages: Int = 0,
        decision: String = CaptureRouteLedger.DECISION_FELL_BACK,
        phase: String = CaptureRouteLedger.PHASE_END,
        waitedMs: Long = 0L,
        waitingOn: String = ""
    ) = CaptureRouteLedger.Attempt(
        providerId = providerId,
        mode = mode,
        endpointStatus = endpointStatus,
        endpointMessages = endpointMessages,
        decision = decision,
        phase = phase,
        waitedMs = waitedMs,
        waitingOn = waitingOn
    )

    @Test
    fun theLineNamesTheModeTheAnswerAndTheDecision() {
        assertEquals(
            "2026-12-25 18:40:12 provider=gemini mode=endpoint_only phase=end endpoint=skipped:no_at_token " +
                "messages=0 waited_ms=0 waiting_on=- decision=fell_back_to_scroll",
            CaptureRouteLedger.line(attempt(), "2026-12-25 18:40:12")
        )
    }

    @Test
    fun aStartLineSaysTheAttemptHasNotDecidedYet() {
        val line = CaptureRouteLedger.line(
            attempt(
                endpointStatus = "pending",
                decision = CaptureRouteLedger.DECISION_PENDING,
                phase = CaptureRouteLedger.PHASE_START,
                waitingOn = "endpoint_read"
            ),
            "2026-12-25 19:02:37"
        )
        assertEquals(
            "2026-12-25 19:02:37 provider=gemini mode=endpoint_only phase=start endpoint=pending messages=0 " +
                "waited_ms=0 waiting_on=endpoint_read decision=pending",
            line
        )
    }

    @Test
    fun aStartAndItsEndAreDifferentLinesForTheSamePress() {
        // A start with no end under it is the finding: the attempt began and never reached a decision.
        val start = CaptureRouteLedger.line(
            attempt(
                endpointStatus = "pending",
                decision = CaptureRouteLedger.DECISION_PENDING,
                phase = CaptureRouteLedger.PHASE_START,
                waitingOn = "endpoint_read"
            ),
            "2026-12-25 19:02:37"
        )
        val end = CaptureRouteLedger.line(
            attempt(
                endpointStatus = "stalled_silent:24000",
                decision = CaptureRouteLedger.DECISION_FELL_BACK,
                waitedMs = 24_000L,
                waitingOn = "page_status"
            ),
            "2026-12-25 19:03:01"
        )
        assertNotEquals(start, end)
        assertTrue(start.contains("phase=start"))
        assertTrue(end.contains("phase=end"))
        assertTrue(end.contains("waited_ms=24000"))
        assertTrue(end.contains("waiting_on=page_status"))
    }

    @Test
    fun aSuccessfulEndpointReadRecordsTheTierAndTheMessagesItProduced() {
        val line = CaptureRouteLedger.line(
            attempt(
                endpointStatus = "page_data",
                endpointMessages = 214,
                decision = CaptureRouteLedger.DECISION_ENDPOINT,
                waitedMs = 4_100L,
                waitingOn = "page_answer"
            ),
            "2026-12-25 18:41:00"
        )
        assertTrue(line.contains("endpoint=page_data"))
        assertTrue(line.contains("messages=214"))
        assertTrue(line.contains("waited_ms=4100"))
        assertTrue(line.contains("decision=endpoint"))
    }

    @Test
    fun aScrollCaptureTheModeAskedForSaysTheEndpointWasNeverTried() {
        val line = CaptureRouteLedger.line(
            attempt(
                mode = "manual_scroll",
                endpointStatus = "not_attempted",
                decision = CaptureRouteLedger.DECISION_SCROLL_ONLY
            ),
            "2026-12-25 18:42:00"
        )
        assertTrue(line.contains("endpoint=not_attempted"))
        assertTrue(line.contains("decision=manual_scroll"))
    }

    @Test
    fun anEmptyFieldIsNamedRatherThanLeftBlank() {
        val line = CaptureRouteLedger.line(
            attempt(providerId = "  ", endpointStatus = "", waitingOn = " "),
            "2026-12-25 18:43:00"
        )
        assertTrue(line.contains("provider=unknown"))
        assertTrue(line.contains("endpoint=not_attempted"))
        assertTrue(line.contains("waiting_on=-"))
    }

    @Test
    fun aLineNeverWraps() {
        val line = CaptureRouteLedger.line(attempt(), "2026-12-25 18:44:00")
        assertFalse("a ledger record that wraps cannot be split", line.contains("\n"))
        assertFalse(line.contains("\r"))
    }

    @Test
    fun theCapKeepsDaysOfPressesRatherThanOneSession() {
        // A press is a person's action, so this is not a per-second buffer. The number is asserted because a
        // ledger that silently keeps one press is a ledger that loses the report it was added for.
        assertEquals(200, CaptureRouteLedger.MAX_LINES)
        assertEquals("capture-routes.log", CaptureRouteLedger.FILE_NAME)
    }
}
