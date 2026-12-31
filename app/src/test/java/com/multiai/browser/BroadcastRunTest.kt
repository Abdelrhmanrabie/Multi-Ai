package com.multiai.browser

import com.multiai.browser.data.export.Broadcast
import com.multiai.browser.data.export.BroadcastResult
import com.multiai.browser.data.export.BroadcastState
import com.multiai.browser.data.export.BroadcastTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r285: broadcast attribution.
 *
 * The failure this round must not ship: an answer that arrives from one provider and is filed under
 * another, or a provider that never answered and simply disappears from the result. Every test below is
 * about who said what, not about how it looks.
 */
class BroadcastRunTest {

    private fun target(tabId: String, id: String, label: String) = BroadcastTarget(tabId, id, label)

    private val gemini = target("tab-a", "gemini", "Gemini")
    private val claude = target("tab-b", "claude", "Claude")
    private val deepseek = target("tab-c", "deepseek", "DeepSeek")

    @Test
    fun anAnswerIsFiledUnderTheTabThatProducedItEvenWhenItArrivesLast() {
        val run = Broadcast.run(
            question = "which is safer?",
            targets = listOf(gemini, claude),
            results = listOf(
                BroadcastResult("tab-b", sent = true, answer = "the claude answer"),
                BroadcastResult("tab-a", sent = true, answer = "the gemini answer")
            ),
            startedAtMs = 1764004484000L
        )
        val byLabel = run.answers.associateBy { it.target.providerLabel }
        assertEquals("the gemini answer", byLabel["Gemini"]!!.answer)
        assertEquals("the claude answer", byLabel["Claude"]!!.answer)
        assertEquals(listOf("Gemini", "Claude"), run.answers.map { it.target.providerLabel })
    }

    @Test
    fun aProviderThatWasNeverSentKeepsItsPlaceAndSaysSo() {
        val run = Broadcast.run(
            question = "q",
            targets = listOf(gemini, claude),
            results = listOf(BroadcastResult("tab-a", sent = true, answer = "only answer")),
            startedAtMs = 1L
        )
        val missing = run.answers.single { it.target.tabId == "tab-b" }
        assertEquals(BroadcastState.NOT_SENT, missing.state)
        assertTrue(missing.reason.contains("no result was recorded"))
        assertEquals(1, run.answeredCount)
        assertEquals(1, run.silentCount)
    }

    @Test
    fun aSendThatFailedIsNotAnEmptyAnswer() {
        val run = Broadcast.run(
            question = "q",
            targets = listOf(gemini),
            results = listOf(BroadcastResult("tab-a", sent = false, answer = "", reason = "the composer never became usable")),
            startedAtMs = 1L
        )
        val answer = run.answers.single()
        assertEquals(BroadcastState.FAILED, answer.state)
        assertTrue(answer.reason.contains("composer"))
    }

    @Test
    fun aSendWithNoAnswerReadBackIsEmptyRatherThanAnswered() {
        val run = Broadcast.run(
            question = "q",
            targets = listOf(gemini),
            results = listOf(BroadcastResult("tab-a", sent = true, answer = "   ")),
            startedAtMs = 1L
        )
        assertEquals(BroadcastState.EMPTY, run.answers.single().state)
        assertEquals(0, run.answeredCount)
    }

    @Test
    fun aResultForATabNobodyAskedIsCountedAndGivenToNoOne() {
        val run = Broadcast.run(
            question = "q",
            targets = listOf(gemini),
            results = listOf(
                BroadcastResult("tab-a", sent = true, answer = "real"),
                BroadcastResult("tab-z", sent = true, answer = "from a tab that was not asked")
            ),
            startedAtMs = 1L
        )
        assertEquals(1, run.answers.size)
        assertEquals("real", run.answers.single().answer)
        assertEquals(1, run.unattributedResults)
        assertFalse(run.markdown().contains("from a tab that was not asked"))
        assertTrue(run.markdown().contains("Unattributed"))
    }

    @Test
    fun aRetryCannotReplaceAnAnswerThatAlreadyArrived() {
        val run = Broadcast.run(
            question = "q",
            targets = listOf(gemini),
            results = listOf(
                BroadcastResult("tab-a", sent = true, answer = "first"),
                BroadcastResult("tab-a", sent = true, answer = "second")
            ),
            startedAtMs = 1L
        )
        assertEquals("first", run.answers.single().answer)
    }

    @Test
    fun theSameTabIsNeverAskedTwice() {
        val targets = Broadcast.targets(listOf(gemini, claude, gemini, target("", "x", "blank")))
        assertEquals(listOf("tab-a", "tab-b"), targets.map { it.tabId })
    }

    @Test
    fun theDocumentPutsTheQuestionOnceAndOneSectionPerProvider() {
        val run = Broadcast.run(
            question = "which is safer?",
            targets = listOf(gemini, claude, deepseek),
            results = listOf(
                BroadcastResult("tab-a", sent = true, answer = "gemini says A"),
                BroadcastResult("tab-b", sent = false, answer = "", reason = "not signed in")
            ),
            startedAtMs = 1764004484000L
        )
        val markdown = run.markdown()
        assertEquals(1, Regex("which is safer").findAll(markdown).count())
        assertEquals(3, Regex("^## ", RegexOption.MULTILINE).findAll(markdown).count())
        assertTrue(markdown.contains("gemini says A"))
        assertTrue(markdown.contains("**Why**: not signed in"))
        assertTrue(markdown.contains("_This provider has no answer in this broadcast._"))
        assertTrue(markdown.contains("- **Asked**: 3 provider(s)"))
        assertTrue(markdown.contains("- **Answered**: 1"))
        assertTrue(markdown.contains("- **Did not answer**: 2"))
    }

    @Test
    fun theSummaryLineCountsWhatActuallyHappened() {
        val run = Broadcast.run(
            question = "q",
            targets = listOf(gemini, claude),
            results = listOf(BroadcastResult("tab-a", sent = true, answer = "a")),
            startedAtMs = 1L
        )
        assertEquals("2 provider(s) asked, 1 answered, 1 did not", run.summaryLine())
    }

    @Test
    fun anEmptyBroadcastIsStillAHonestDocument() {
        val run = Broadcast.run(question = "q", targets = emptyList(), results = emptyList(), startedAtMs = 1L)
        assertEquals(0, run.answers.size)
        assertTrue(run.markdown().contains("- **Asked**: 0 provider(s)"))
        assertFalse(run.markdown().contains("## "))
    }

    @Test
    fun theFileNameIsAsciiAndCarriesTheTime() {
        val name = Broadcast.fileName(1764004484000L)
        assertTrue(name, name.startsWith("broadcast_"))
        assertTrue(name, name.endsWith(".md"))
        assertTrue(name.all { it.code < 128 })
    }

    // ── r294: the deadline ───────────────────────────────────────────────────────────────────────────

    @Test
    fun aProviderTheDeadlineNeverReachedKeepsItsSectionAsNotSentAndSaysWhy() {
        val run = Broadcast.run(
            question = "which is safer?",
            targets = listOf(gemini, claude, deepseek),
            results = listOf(BroadcastResult("tab-a", sent = true, answer = "the gemini answer")),
            startedAtMs = 1764004484000L,
            stoppedAtDeadline = true
        )
        val byLabel = run.answers.associateBy { it.target.providerLabel }
        assertEquals(BroadcastState.ANSWERED, byLabel["Gemini"]!!.state)
        assertEquals(BroadcastState.NOT_SENT, byLabel["Claude"]!!.state)
        assertEquals(BroadcastState.NOT_SENT, byLabel["DeepSeek"]!!.state)
        assertTrue(
            "an unreached provider must name the time limit, not vanish",
            byLabel["Claude"]!!.reason.contains("time limit")
        )
        assertTrue(byLabel["DeepSeek"]!!.reason.contains("before this provider was asked"))
        assertEquals(3, run.answers.size)
        val document = run.markdown()
        assertTrue(document.contains("## Claude"))
        assertTrue(document.contains("## DeepSeek"))
        assertTrue(document.contains("- **Stopped at its time limit**: after 10 minutes"))
    }

    @Test
    fun aProviderStillAnsweringWhenTheDeadlinePassedIsTimedOutAndKeepsWhatArrived() {
        val run = Broadcast.run(
            question = "which is safer?",
            targets = listOf(gemini, claude),
            results = listOf(
                BroadcastResult("tab-a", sent = true, answer = "the gemini answer"),
                BroadcastResult(
                    tabId = "tab-b",
                    sent = true,
                    answer = "the claude answer, half written",
                    reason = "the broadcast stopped at its time limit while this provider was still answering",
                    timedOut = true
                )
            ),
            startedAtMs = 1764004484000L,
            stoppedAtDeadline = true
        )
        val byLabel = run.answers.associateBy { it.target.providerLabel }
        assertEquals(BroadcastState.TIMED_OUT, byLabel["Claude"]!!.state)
        assertEquals("timed_out", byLabel["Claude"]!!.stateLabel)
        assertEquals(
            "whatever had arrived is kept, not discarded",
            "the claude answer, half written",
            byLabel["Claude"]!!.answer
        )
        assertEquals("the gemini answer", byLabel["Gemini"]!!.answer)
        assertEquals(1, run.timedOutCount)
        assertEquals("a timed-out provider is not an answer", 1, run.answeredCount)
        assertEquals(1, run.silentCount)
    }

    @Test
    fun aTimeoutIsNotTheSameFactAsNeverBeingAsked() {
        val run = Broadcast.run(
            question = "q",
            targets = listOf(gemini, claude),
            results = listOf(
                BroadcastResult(
                    tabId = "tab-a",
                    sent = false,
                    answer = "",
                    reason = "the broadcast stopped at its time limit while this provider was still being " +
                        "sent the question",
                    timedOut = true
                ),
                BroadcastResult("tab-b", sent = true, answer = "later")
            ),
            startedAtMs = 1764004484000L,
            stoppedAtDeadline = true
        )
        val byLabel = run.answers.associateBy { it.target.providerLabel }
        assertEquals(BroadcastState.TIMED_OUT, byLabel["Gemini"]!!.state)
        assertTrue(byLabel["Gemini"]!!.reason.contains("still being sent the question"))
        assertEquals(BroadcastState.ANSWERED, byLabel["Claude"]!!.state)
    }

    @Test
    fun theDeadlineIsOneStatedNumberAndTheDocumentNamesIt() {
        assertEquals("the deadline is a stated judgement call, not a scattered constant", 600_000L, Broadcast.DEADLINE_MS)
        val run = Broadcast.run(
            question = "q",
            targets = listOf(gemini),
            results = listOf(BroadcastResult("tab-a", sent = true, answer = "a")),
            startedAtMs = 1764004484000L,
            stoppedAtDeadline = true
        )
        assertTrue(run.markdown().contains("10 minutes"))
        assertFalse(
            "a run that did not stop at its limit must not claim it did",
            Broadcast.run(
                question = "q",
                targets = listOf(gemini),
                results = listOf(BroadcastResult("tab-a", sent = true, answer = "a")),
                startedAtMs = 1764004484000L
            ).markdown().contains("Stopped at its time limit")
        )
    }
}
