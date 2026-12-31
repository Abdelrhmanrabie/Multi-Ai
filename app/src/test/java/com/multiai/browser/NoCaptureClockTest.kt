package com.multiai.browser

import com.multiai.browser.scraper.AutoScrollLoop
import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.CapturePoll
import com.multiai.browser.scraper.DataLayerBudget
import com.multiai.browser.scraper.PageDataLayer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r364: no clock ends a capture. r365: and that is now driven rather than scanned.
 *
 * The parent's mutation is the reason this file changed shape. r364 asserted that the auto-scroll has no ceiling by
 * scanning the ViewModel's text for `AUTO_SCROLL_MAX_STEPS` and `AUTO_SCROLL_BUDGET_MS`, so bounding the loop to a
 * single step left the test green. Both loops are now separate objects with their steps and statuses injected
 * ([AutoScrollLoop], [CapturePoll]), and this file drives them past the ceilings that were removed instead of looking
 * for their names. The loop-specific cases live in [AutoScrollLoopTest] and [CapturePollTest]; what is here is the
 * round's own claim, the sentences, and the one piece of wiring that has no value-level expression.
 */
class NoCaptureClockTest {

    @Test
    fun elapsedTimeCannotEndAnEndpointRead() {
        // The rule takes the elapsed time on purpose: the clock is a parameter so this test can prove it is ignored.
        assertFalse(DataLayerBudget.shouldStop(done = false, cancelled = false, elapsedMs = 0L))
        assertFalse(DataLayerBudget.shouldStop(done = false, cancelled = false, elapsedMs = 90_000L))
        assertFalse(
            DataLayerBudget.shouldStop(done = false, cancelled = false, elapsedMs = Long.MAX_VALUE)
        )
        // The only two exits.
        assertTrue(DataLayerBudget.shouldStop(done = true, cancelled = false, elapsedMs = 0L))
        assertTrue(DataLayerBudget.shouldStop(done = false, cancelled = true, elapsedMs = 0L))
    }

    @Test
    fun bothCaptureLoopsRunPastTheCeilingsThatWereRemoved() = runBlocking {
        // 300 steps and 300 polls, against 240 (the step ceiling r364 removed) and 180,000 ms (the extraction
        // deadline). A ceiling put back under any name stops one of these before its cancel, and the count fails.
        val target = 300
        var steps = 0
        var polls = 0
        var cancelled = false
        val scrollExit = AutoScrollLoop.run(
            isCancelled = { cancelled },
            hasSession = { true },
            step = {
                steps++
                if (steps >= target) cancelled = true
                AutoScrollLoop.Step(atTop = false, pageLoading = false, answered = true)
            },
            pause = { }
        )
        assertEquals(AutoScrollLoop.Exit.CANCELLED, scrollExit)
        assertEquals(target, steps)

        // r385: the status says a request of the page's own is in flight, which is what makes "nothing may stop this"
        // true of a read that is progressing. Silence is a different case and it is [CapturePollTest]'s.
        var pollCancelled = false
        val pollResult = CapturePoll.untilFinished(
            isCancelled = { pollCancelled },
            readStatus = {
                polls++
                if (polls >= target) pollCancelled = true
                "{\"done\":false,\"inFlight\":true}"
            },
            isFinished = { raw -> CaptureOutcome.isFinished(raw) },
            waitOf = { raw -> CaptureOutcome.waitOf(raw) },
            pause = { },
            now = { 0L }
        )
        assertEquals(CapturePoll.Stop.CANCELLED, pollResult.stop)
        assertEquals(target, polls)
    }

    @Test
    fun cancellingSaysWhichOfTheTwoStatesTheReadWasIn() {
        val before = DataLayerBudget.cancelMessage("Gemini", pageAnswered = false)
        assertTrue(before, before.contains("Gemini"))
        assertTrue(before, before.contains("before it answered"))
        assertTrue(before, before.contains("nothing was saved"))
        val after = DataLayerBudget.cancelMessage("Gemini", pageAnswered = true)
        assertTrue(after, after.contains("after the page answered"))
        assertTrue(after, after.contains("nothing was saved"))
        // The two are different sentences, because they are different facts.
        assertFalse(after == before)
    }

    @Test
    fun everyFailureSentenceThatNamesARealCauseIsStillReachable() {
        // r364 removed only the sentences that named a clock. These are the ones that name a cause, and they all
        // still come out of the same two functions.
        assertTrue(
            CaptureOutcome.reasonForStatus("Gemini", "empty_payload", scrollRan = false, scrollMessageCount = 0)
                .contains("held no messages")
        )
        assertTrue(
            CaptureOutcome.reasonForStatus("Gemini", "not_finished", scrollRan = false, scrollMessageCount = 0)
                .contains("never reported its own read as finished")
        )
        assertTrue(
            CaptureOutcome.reasonForStatus("Gemini", "no_status", scrollRan = false, scrollMessageCount = 0)
                .contains("did not answer the read at all")
        )
        assertTrue(
            CaptureOutcome.reasonForStatus("Gemini", "unreadable_status", scrollRan = false, scrollMessageCount = 0)
                .contains("cannot parse")
        )
        assertTrue(
            CaptureOutcome.reasonForStatus("Gemini", "error:boom", scrollRan = false, scrollMessageCount = 0)
                .contains("boom")
        )
        assertTrue(
            CaptureOutcome.reasonForStatus(
                "Gemini", "payload_too_large:30000000", scrollRan = false, scrollMessageCount = 0
            ).contains("30000000")
        )
        // The page-boundary sentence from r360 is untouched.
        assertTrue(CaptureOutcome.onePageMessage("Gemini", 200).contains("one full page"))
        // And the empty-scroll sentence still exists for the case it describes.
        assertTrue(DataLayerBudget.emptyScrollMessage("Gemini").contains("read nothing"))
    }

    @Test
    fun noCaptureSentenceNamesAClock() {
        // The other half of "every failure sentence still reachable": the ones that are left must not blame time.
        val sentences = listOf(
            CaptureOutcome.reasonFor("Gemini", endpointAnswered = true, endpointMessageCount = 0, scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.reasonFor("Gemini", endpointAnswered = false, endpointMessageCount = 0, scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.reasonFor("Gemini", endpointAnswered = false, endpointMessageCount = 0, scrollRan = true, scrollMessageCount = 0),
            CaptureOutcome.reasonForStatus("Gemini", "payload_too_large:30000000", scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.reasonForStatus("Gemini", "empty_payload", scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.reasonForStatus("Gemini", "not_finished", scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.reasonForStatus("Gemini", "no_status", scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.reasonForStatus("Gemini", "unreadable_status", scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.reasonForStatus("Gemini", "error:http 429", scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.reasonForStatus("Gemini", "something_new", scrollRan = false, scrollMessageCount = 0),
            CaptureOutcome.manualCaptureSaveMessage(400, 20_000, limitReached = false, pageStillLoading = false, rejectedTurns = 0),
            CaptureOutcome.manualCaptureSaveMessage(400, 20_000, limitReached = true, pageStillLoading = false, rejectedTurns = 0),
            CaptureOutcome.manualCaptureSaveMessage(400, 20_000, limitReached = false, pageStillLoading = true, rejectedTurns = 0),
            DataLayerBudget.cancelMessage("Gemini", pageAnswered = false),
            DataLayerBudget.cancelMessage("Gemini", pageAnswered = true),
            DataLayerBudget.emptyScrollMessage("Gemini")
        )
        for (sentence in sentences) {
            assertFalse(sentence, sentence.contains("timed out"))
            assertFalse(sentence, sentence.contains("time limit"))
            assertFalse(sentence, sentence.contains("3 minutes"))
        }
    }

    @Test
    fun thePageBoundaryAndOnePageRulesSurvivedTheChange() {
        // A guard against a refactor quietly taking the r360 findings with it.
        assertTrue(PageDataLayer.looksLikeOnePage("gemini", 200))
        assertFalse(PageDataLayer.looksLikeOnePage("gemini", 198))
        assertEquals(200, PageDataLayer.GEMINI_PAGE_MESSAGES)
    }

    /**
     * The one claim in this file that is still a read of the source, and it is here because the wiring has no
     * value-level expression to call: which function a Compose button invokes, and which flag the button sets. The
     * *word* on the button is [com.multiai.browser.scraper.CaptureControl] and is tested by value in
     * [CaptureControlTest]; the *sentence* is [DataLayerBudget.cancelMessage] and is tested by value above. This is
     * only the seam between them, and it is named as such rather than presented as behaviour.
     */
    @Test
    fun theEndpointReadIsWiredToTheCancelFlag() {
        val viewModel = source("ui/BrowserViewModel.kt")
        assertTrue(viewModel, viewModel.contains("captureCancelRequested = true"))
        assertTrue(viewModel, viewModel.contains("DataLayerBudget.cancelMessage(label, answered)"))
        assertTrue(viewModel, viewModel.contains("isCancelled = { captureCancelRequested }"))
        val screen = source("ui/BrowserScreen.kt")
        assertTrue(screen, screen.contains("viewModel::stopCurrentOperation"))
        assertTrue(screen, screen.contains("CaptureControl.stopButtonLabel("))
    }

    private fun source(relative: String): String {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            for (candidate in listOf(
                File(dir, "app/src/main/java/com/multiai/browser/" + relative),
                File(dir, "src/main/java/com/multiai/browser/" + relative)
            )) {
                if (candidate.isFile) return candidate.readText()
            }
            dir = dir.parentFile
        }
        throw AssertionError(relative + " not found above " + File("").absolutePath)
    }
}
