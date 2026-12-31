package com.multiai.browser

import com.multiai.browser.data.compare.ComparePlan
import com.multiai.browser.data.compare.CompareRules
import com.multiai.browser.data.compare.CompareSession
import com.multiai.browser.data.compare.CompareSide
import com.multiai.browser.data.compare.CompareSideStatus
import com.multiai.browser.data.compare.SendOutcome
import com.multiai.browser.data.export.BroadcastState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r354: the compare view's send results and its document.
 *
 * The r353 rule tests are untouched; this file covers what r354 added on top: a failed send's reason reaching the
 * side, both sides read back into one session, and the one document built from a session.
 */
class CompareSessionTest {

    private fun session(): CompareSession {
        val plan = ComparePlan(prompt = "Which answer is right?\n", leftProviderId = "chatgpt", rightProviderId = "claude")
        return CompareRules.session(plan) { id -> id.uppercase() }.copy(
            left = CompareSide(providerId = "chatgpt", providerLabel = "CHATGPT", tabId = "tab-1"),
            right = CompareSide(providerId = "claude", providerLabel = "CLAUDE", tabId = "tab-2")
        )
    }

    @Test
    fun aFailedSendPutsItsReasonUnderThatSide() {
        val side = session().left
        val failed = CompareRules.fromSend(
            side,
            SendOutcome.Failed("the composer never became usable, so nothing was typed"),
            answer = null
        )
        assertEquals(CompareSideStatus.FAILED, failed.status)
        assertEquals("the composer never became usable, so nothing was typed", failed.failureReason)
        assertEquals("", failed.answer)
        // The pane has text where the answer would be, which is the point of carrying the reason.
        assertTrue(failed.failureReason.isNotBlank())
    }

    @Test
    fun aSendThatCarriedNoAnswerSaysSoInsteadOfShowingAnEmptyAnswer() {
        val blank = CompareRules.fromSend(session().left, SendOutcome.Sent, answer = "   ")
        assertEquals(CompareSideStatus.FAILED, blank.status)
        assertEquals(CompareRules.NO_ANSWER_READ, blank.failureReason)
        assertEquals("the prompt was sent, and no answer was read back", blank.failureReason)

        val nothing = CompareRules.fromSend(session().left, SendOutcome.Sent, answer = null)
        assertEquals(CompareSideStatus.FAILED, nothing.status)
    }

    @Test
    fun bothSidesAreReadBackIntoOneSession() {
        val started = session()
        val left = CompareRules.fromSend(started.left, SendOutcome.Sent, answer = "  first answer  ")
        val right = CompareRules.fromSend(started.right, SendOutcome.Failed("the send button did not respond"), answer = null)
        val settled = started.copy(left = left, right = right)

        assertEquals(CompareSideStatus.ANSWERED, settled.left.status)
        assertEquals("  first answer  ", settled.left.answer)
        assertEquals(CompareSideStatus.FAILED, settled.right.status)
        assertEquals("the send button did not respond", settled.right.failureReason)
        assertTrue(settled.settled)
        // Each side keeps its own tab and provider, so the document can attribute the answer to the right one.
        assertEquals("tab-1", settled.left.tabId)
        assertEquals("tab-2", settled.right.tabId)
        assertFalse(started.settled)
    }

    @Test
    fun theDocumentIsBuiltFromTheSessionAndSaysWhatHappened() {
        val started = session()
        val settled = started.copy(
            left = CompareRules.fromSend(started.left, SendOutcome.Sent, answer = "answer from chatgpt"),
            right = CompareRules.fromSend(started.right, SendOutcome.Failed("the composer never became usable"), null)
        )
        val run = CompareRules.document(settled, startedAtMs = 1_700_000_000_000L)
        val markdown = run.markdown()

        // The question once, the answer under its own provider, and the reason under the other - never two answers.
        assertTrue(markdown.contains(settled.prompt.trim()))
        assertTrue(markdown.contains("CHATGPT"))
        assertTrue(markdown.contains("CLAUDE"))
        assertTrue(markdown.contains("answer from chatgpt"))
        assertTrue(markdown.contains("the composer never became usable"))
        assertEquals(1, run.answeredCount)
        assertEquals(1, run.silentCount)
        assertEquals("2 provider(s) asked, 1 answered, 1 did not", run.summaryLine())

        // And the failed side is a failure in the document, not an empty answer.
        val rightAnswer = run.answers.first { it.target.tabId == "tab-2" }
        assertEquals(BroadcastState.FAILED, rightAnswer.state)
        assertEquals("the composer never became usable", rightAnswer.reason)
        assertEquals("", rightAnswer.answer)
        val leftAnswer = run.answers.first { it.target.tabId == "tab-1" }
        assertEquals(BroadcastState.ANSWERED, leftAnswer.state)
        assertEquals("answer from chatgpt", leftAnswer.answer)
    }
}
