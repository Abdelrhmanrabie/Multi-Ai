package com.multiai.browser

import com.multiai.browser.data.compare.ComparePlanResult
import com.multiai.browser.data.compare.CompareRules
import com.multiai.browser.data.compare.CompareSide
import com.multiai.browser.data.compare.CompareSideStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r353: the comparison's rules - the same text to both sides, a failed side that says why, and which two
 * providers a comparison may use.
 *
 * Every expectation is a value this code produces; the strings are the ones in `CompareRules`, and the prompt
 * assertions are on the exact characters, which is the whole point of the round.
 */
class CompareRulesTest {

    private val catalogue = listOf("chatgpt", "claude", "gemini", "generic")

    private fun ready(result: ComparePlanResult) =
        (result as? ComparePlanResult.Ready)?.plan ?: throw AssertionError("expected a plan, got $result")

    private fun refused(result: ComparePlanResult) =
        (result as? ComparePlanResult.Refused)?.reason ?: throw AssertionError("expected a refusal, got $result")

    @Test
    fun theSameTextGoesToBothSidesCharacterForCharacter() {
        // Trailing spaces, a trailing newline, an emoji and an Arabic word: nothing here may be trimmed,
        // rewrapped or cut on the way to either side.
        val prompt = "  Compare these two answers.\n\nSecond line.\t\nرأيك إيه؟ 🙂  \n"
        val plan = ready(CompareRules.plan(prompt, "chatgpt", "claude", catalogue))
        assertEquals(prompt, plan.prompt)

        val session = CompareRules.session(plan) { id -> id.uppercase() }
        assertEquals(prompt, session.prompt)
        assertEquals(prompt, CompareRules.textSentTo(session, session.left))
        assertEquals(prompt, CompareRules.textSentTo(session, session.right))
        // And both sides carry the catalogue label, not the id, so the pane can say who answered.
        assertEquals("CHATGPT", session.left.providerLabel)
        assertEquals("CLAUDE", session.right.providerLabel)
    }

    @Test
    fun anEmptyPromptIsRefusedBeforeAnythingOpens() {
        assertEquals("A comparison needs a prompt.", refused(CompareRules.plan("", "chatgpt", "claude", catalogue)))
        assertEquals(
            "A comparison needs a prompt.",
            refused(CompareRules.plan("   \n\t ", "chatgpt", "claude", catalogue))
        )
    }

    @Test
    fun thePairingRuleIsTwoDifferentProvidersFromTheCatalogue() {
        assertEquals(
            "A comparison needs two different providers.",
            refused(CompareRules.plan("hi", "chatgpt", "chatgpt", catalogue))
        )
        assertEquals(
            "'claude-2' is not in the provider list.",
            refused(CompareRules.plan("hi", "chatgpt", "claude-2", catalogue))
        )
        assertEquals(
            "The generic profile has no site of its own, so it cannot be one side of a comparison.",
            refused(CompareRules.plan("hi", "chatgpt", "generic", catalogue))
        )
        assertEquals(
            "Choose two providers to compare.",
            refused(CompareRules.plan("hi", "chatgpt", null, catalogue))
        )
        assertEquals(
            "Choose two providers to compare.",
            refused(CompareRules.plan("hi", " ", "claude", catalogue))
        )
        // The accepted pair is trimmed, so a picker that carries whitespace still names the right provider.
        val plan = ready(CompareRules.plan("hi", " chatgpt ", "claude\n", catalogue))
        assertEquals("chatgpt", plan.leftProviderId)
        assertEquals("claude", plan.rightProviderId)
    }

    @Test
    fun oneSideFailingSaysWhyAndTheOtherStillReads() {
        val plan = ready(CompareRules.plan("which is right?", "chatgpt", "claude", catalogue))
        val session = CompareRules.session(plan) { id -> id }
        val answeredLeft = CompareRules.answered(session.left, "the first answer")
        val failedRight = CompareRules.failed(session.right, "the composer never became usable")

        assertEquals(CompareSideStatus.ANSWERED, answeredLeft.status)
        assertEquals("the first answer", answeredLeft.answer)
        assertEquals("", answeredLeft.failureReason)

        assertEquals(CompareSideStatus.FAILED, failedRight.status)
        assertEquals("", failedRight.answer)
        assertEquals("the composer never became usable", failedRight.failureReason)

        // A failed side never leaves an empty pane: the reason is the pane's text.
        assertTrue(failedRight.failureReason.isNotBlank())
        // The pair is settled once each side has finished, whichever way it finished.
        val settled = session.copy(left = answeredLeft, right = failedRight)
        assertTrue(settled.settled)
        assertFalse(session.settled)
    }

    @Test
    fun aFailureWithNoReasonStillSaysSomething() {
        val plan = ready(CompareRules.plan("hi", "chatgpt", "claude", catalogue))
        val side = CompareRules.failed(CompareRules.session(plan) { it }.right, "   ")
        assertEquals("the send failed and gave no reason", side.failureReason)
    }

    @Test
    fun anAnswerIsKeptExactlyAsThePageGaveIt() {
        val plan = ready(CompareRules.plan("hi", "chatgpt", "claude", catalogue))
        val side = CompareRules.answered(CompareRules.session(plan) { it }.left, "  line one\nline two  ")
        assertEquals("  line one\nline two  ", side.answer)
    }

    @Test
    fun theModelLineIsHonestWhenThePageDoesNotSay() {
        // A web page does not report which model answered, so the side says so rather than guessing a name.
        val plan = ready(CompareRules.plan("hi", "chatgpt", "claude", catalogue))
        val session = CompareRules.session(plan) { it }
        assertEquals(CompareSide.MODEL_NOT_REPORTED, session.left.modelLabel)
        assertEquals("model not reported by the page", session.left.modelLabel)
        // And a caller that does know fills it in.
        assertEquals("gpt-4o", session.left.copy(modelLabel = "gpt-4o").modelLabel)
    }

    @Test
    fun judgePromptIncludesQuestionAndBothAnswersWhenBothSettled() {
        val plan = ready(CompareRules.plan("Why is the sky blue?", "chatgpt", "claude", catalogue))
        val session = CompareRules.session(plan) { it.uppercase() }
        assertEquals(null, CompareRules.judgePrompt(session))

        val settled = session.copy(
            left = CompareRules.answered(session.left, "Rayleigh scattering.", latencyMs = 1200L),
            right = CompareRules.answered(session.right, "Short wavelengths scatter more.", latencyMs = 950L)
        )
        val prompt = CompareRules.judgePrompt(settled)!!
        assertTrue(prompt.contains("Why is the sky blue?"))
        assertTrue(prompt.contains("CHATGPT"))
        assertTrue(prompt.contains("CLAUDE"))
        assertTrue(prompt.contains("Rayleigh scattering."))
        assertTrue(prompt.contains("Short wavelengths scatter more."))
    }
}
