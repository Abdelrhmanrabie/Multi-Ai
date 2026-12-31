package com.multiai.browser

import com.multiai.browser.data.compare.AnswerWait
import com.multiai.browser.data.compare.CompareRules
import com.multiai.browser.data.compare.CompareSide
import com.multiai.browser.data.compare.CompareSideStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r397: the wait, and the difference between two facts that used to read the same.
 *
 * His screenshot: Duck.ai had answered on the page while the app said "the prompt was sent, and no answer was read
 * back". These tests pin the three things that fix it - the verdicts are distinguishable, the sentences say which
 * fact they are, and a reply that was read is never reported as a failure.
 */
class AnswerWaitTest {

    @Test
    fun aReplyThatWasReadIsAnAnswerAndNothingElse() {
        val verdict = AnswerWait.verdict("Hi! What can I help you with?", growth = 40, waitedMs = 2000)
        assertTrue(verdict is AnswerWait.Verdict.Read)
        assertEquals("", AnswerWait.sentence(verdict))
    }

    @Test
    fun aPageThatGrewWithNoReadableTurnIsNotReportedAsNoAnswer() {
        val verdict = AnswerWait.verdict(null, growth = 120, waitedMs = 8000)
        assertTrue(verdict is AnswerWait.Verdict.AnsweredUnreadable)
        val sentence = AnswerWait.sentence(verdict)
        assertTrue("it must say the model answered", sentence.contains("the model answered"))
        assertTrue("and that the app could not read it", sentence.contains("could not read the reply"))
    }

    @Test
    fun aPageThatNeverGrewIsReportedAsNoAnswerAppearing() {
        val verdict = AnswerWait.verdict(null, growth = 3, waitedMs = 60_000)
        assertTrue(verdict is AnswerWait.Verdict.Silent)
        val sentence = AnswerWait.sentence(verdict)
        assertTrue(sentence.contains("no answer appeared"))
        assertTrue("it says how long it waited", sentence.contains("60s"))
    }

    @Test
    fun theTwoFactsDoNotShareASentence() {
        val unreadable = AnswerWait.sentence(AnswerWait.verdict(null, growth = 120, waitedMs = 8000))
        val silent = AnswerWait.sentence(AnswerWait.verdict(null, growth = 0, waitedMs = 60_000))
        assertNotEquals("a reader miss and a silent model must read differently", unreadable, silent)
    }

    @Test
    fun aSendThatHangsGetsASentenceInsteadOfStayingOnSending() {
        val verdict = AnswerWait.Verdict.SendTimedOut(AnswerWait.SEND_CEILING_MS)
        val sentence = AnswerWait.sentence(verdict)
        assertTrue(sentence.contains("did not finish"))
        assertTrue("it names the ceiling", sentence.contains(AnswerWait.seconds(AnswerWait.SEND_CEILING_MS).toString()))
        assertTrue("and it does not claim the prompt was lost", sentence.contains("may be sitting"))
    }

    @Test
    fun aRefusedSendKeepsItsOwnReason() {
        assertEquals("the composer never became usable, so nothing was typed",
            AnswerWait.sentence(AnswerWait.Verdict.SendFailed("the composer never became usable, so nothing was typed")))
    }

    @Test
    fun theSideSettlesFromTheVerdictRatherThanFromOneLook() {
        val side = CompareSide(
            providerId = "duckai",
            providerLabel = "Duck AI",
            modelLabel = "model not reported by the page",
            status = CompareSideStatus.SENDING,
            answer = "",
            failureReason = "",
            tabId = "duckai-1"
        )
        val answered = CompareRules.fromVerdict(side, AnswerWait.Verdict.Read("hello"))
        assertEquals(CompareSideStatus.ANSWERED, answered.status)
        assertEquals("hello", answered.answer)

        val failed = CompareRules.fromVerdict(side, AnswerWait.Verdict.AnsweredUnreadable(120, 8000))
        assertEquals(CompareSideStatus.FAILED, failed.status)
        assertTrue(failed.failureReason.contains("could not read the reply"))
    }

    @Test
    fun theLastAssistantTurnIsTheAnswerNotTheWholeConversation() {
        val turns = listOf(
            "user" to "an older question",
            "assistant" to "an older answer",
            "user" to "hi",
            "assistant" to "Hi! What can I help you with?"
        )
        assertEquals("Hi! What can I help you with?", AnswerWait.lastAnswer(turns))
        assertEquals(null, AnswerWait.lastAnswer(listOf("user" to "only a question")))
    }
}
