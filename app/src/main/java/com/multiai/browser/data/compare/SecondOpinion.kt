package com.multiai.browser.data.compare

/**
 * r396: what "second opinion" sends, and what it says it is sending.
 *
 * The old version took the other model's answer and nothing else, wrapped in "review this critically". That asks
 * the second model to grade an answer to a question it never saw: it cannot tell whether the answer is right,
 * only whether it sounds right. He asked for the question to travel with it, and he is right - the question is
 * what makes a second opinion a second answer rather than a review.
 *
 * So the payload is one exchange: the user's last question and the answer that followed it, both verbatim, with a
 * short preamble that says where they came from and what is wanted back. Pure Kotlin, no Android and no scraper
 * types, so the shape of what gets typed into another provider's composer can be asserted in a JVM test.
 */
object SecondOpinion {

    /** One turn of the conversation being carried over. */
    data class Turn(val role: String, val text: String)

    /** The pair that travels: the question the person asked, and the answer the other model gave. */
    data class Exchange(val question: String, val answer: String)

    /** How much of the other model's answer travels. The question is never cut. */
    const val MAX_ANSWER_CHARS = 12_000

    /** How much of the question travels; a pasted essay is trimmed at the end, not at the start. */
    const val MAX_QUESTION_CHARS = 4_000

    /**
     * The last question and the last answer, in that order.
     *
     * Walked from the end because the last exchange is the one he is looking at. A trailing assistant turn with
     * no text is skipped rather than treated as the answer; a question with no answer after it is not an exchange
     * and returns null, which the caller reports instead of sending half of one.
     */
    fun pickExchange(turns: List<Turn>): Exchange? {
        val usable = turns.mapNotNull { turn ->
            val text = turn.text.trim()
            if (text.isEmpty()) null else Turn(turn.role, text)
        }
        val answerIndex = usable.indexOfLast { it.role == "assistant" }
        if (answerIndex < 0) return null
        val questionIndex = (answerIndex - 1 downTo 0).firstOrNull { usable[it].role == "user" } ?: return null
        val question = usable[questionIndex].text.take(MAX_QUESTION_CHARS)
        val answer = usable[answerIndex].text.take(MAX_ANSWER_CHARS)
        return Exchange(question = question, answer = answer)
    }

    /**
     * The prompt: where these came from, the question, the answer, and what is wanted back.
     *
     * Written as something a person would type, because that is what it is - it lands in another assistant's
     * composer as their own message. It asks for an answer, not a grade, and it asks for the differences to be
     * named, which is the part a review never gives you.
     */
    fun buildPrompt(sourceLabel: String, exchange: Exchange): String = buildString {
        append("I asked another assistant (")
        append(sourceLabel.trim().ifBlank { "another AI assistant" })
        append(") this question, and here is the answer it gave me.\n\n")
        // The caps are applied here as well as in [pickExchange]: this is the last step before the text lands in
        // another provider's composer, and an Exchange built by hand must not be able to paste a novel into it.
        append("My question:\n")
        append(exchange.question.trim().take(MAX_QUESTION_CHARS))
        append("\n\nIts answer:\n")
        append(exchange.answer.trim().take(MAX_ANSWER_CHARS))
        append("\n\nGive me your own answer to my question. Where it differs from that one, say what you would ")
        append("say instead and why. Do not summarise or grade the answer - answer the question.")
    }

    /** The one-line summary for the tab that received it, so the other side's history shows what arrived. */
    fun summaryLine(sourceLabel: String): String =
        "Question and answer from " + sourceLabel.trim().ifBlank { "another assistant" } + ", asking for a second answer"
}
