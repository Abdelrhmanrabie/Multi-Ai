package com.multiai.browser

import com.multiai.browser.data.compare.SecondOpinion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r396: what the second opinion actually sends.
 *
 * The defect was that the other model received an answer to a question it never saw, so it could only grade the
 * prose. These tests pin the payload: the question and the answer travel together, both verbatim, and the prompt
 * says where they came from and what is wanted back.
 */
class SecondOpinionTest {

    private fun turns(vararg pairs: Pair<String, String>) =
        pairs.map { (role, text) -> SecondOpinion.Turn(role, text) }

    @Test
    fun theLastQuestionAndItsAnswerAreThePair() {
        val exchange = SecondOpinion.pickExchange(
            turns(
                "user" to "first question",
                "assistant" to "first answer",
                "user" to "second question",
                "assistant" to "second answer"
            )
        )
        assertEquals(SecondOpinion.Exchange("second question", "second answer"), exchange)
    }

    @Test
    fun aTrailingEmptyTurnIsSkippedRatherThanTakenAsTheAnswer() {
        val exchange = SecondOpinion.pickExchange(
            turns("user" to "the question", "assistant" to "the answer", "assistant" to "   ")
        )
        assertEquals(SecondOpinion.Exchange("the question", "the answer"), exchange)
    }

    @Test
    fun aQuestionWithNoAnswerIsNotAnExchange() {
        assertNull(SecondOpinion.pickExchange(turns("user" to "only a question")))
        assertNull(SecondOpinion.pickExchange(turns("assistant" to "only an answer")))
        assertNull(SecondOpinion.pickExchange(emptyList()))
    }

    @Test
    fun thePromptCarriesBothAndSaysWhatItWants() {
        val prompt = SecondOpinion.buildPrompt(
            "Claude #1",
            SecondOpinion.Exchange("what is a closure?", "a closure is a function with its environment")
        )
        assertTrue("it names where the pair came from", prompt.contains("Claude #1"))
        assertTrue("the question travels", prompt.contains("what is a closure?"))
        assertTrue("so does the answer", prompt.contains("a function with its environment"))
        assertTrue("it asks for an answer, not a grade", prompt.contains("Give me your own answer"))
        assertTrue(
            "and it says plainly not to do what the old prompt did",
            prompt.contains("Do not summarise or grade")
        )
        assertTrue(
            "the question comes before the answer, as it was asked",
            prompt.indexOf("My question:") < prompt.indexOf("Its answer:")
        )
    }

    @Test
    fun theAnswerIsCappedAndTheQuestionIsKept() {
        val longAnswer = "a".repeat(SecondOpinion.MAX_ANSWER_CHARS + 500)
        val prompt = SecondOpinion.buildPrompt("X", SecondOpinion.Exchange("q", longAnswer))
        assertFalse("the answer is trimmed", prompt.contains(longAnswer))
        assertTrue(prompt.contains("a".repeat(SecondOpinion.MAX_ANSWER_CHARS)))
    }

    @Test
    fun aBlankSourceLabelStillReadsAsASentence() {
        val prompt = SecondOpinion.buildPrompt("   ", SecondOpinion.Exchange("q", "a"))
        assertTrue(prompt.contains("another AI assistant"))
        assertFalse(prompt.contains("( )"))
    }
}
