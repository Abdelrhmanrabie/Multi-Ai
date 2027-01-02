package com.multiai.browser

import com.multiai.browser.data.compare.AnswerWait
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r412: regression guards for the broadcast / queue round.
 *
 * 1. Broadcast asked and awaited providers one after another, so a slow provider delayed every later
 *    provider's send and bias showed up in the latency comparison. It now fans out with coroutineScope + async.
 * 2. Waiting for an answer did not notice a tab closed mid-wait and sat out the whole answer window.
 * 3. Cancellation inside the send path was caught as a send failure, so Pausing the prompt queue showed
 *    "Stopped: Job was cancelled" over the Paused status.
 * 4. Adding prompts past MAX_ITEMS grew the in-memory queue but persistence silently dropped the tail.
 */
class R412BroadcastFanOutTest {

    private fun source(relative: String): String {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/multiai/browser/$relative")
            if (candidate.isFile) return candidate.readText().replace("\r\n", "\n")
            dir = dir.parentFile
        }
        throw AssertionError("could not locate $relative")
    }

    @Test
    fun closedTabEndsTheAnswerWaitWithItsOwnReason() {
        val sentence = AnswerWait.sentence(AnswerWait.Verdict.TabClosed)
        assertTrue(sentence.contains("tab was closed", ignoreCase = true))
        assertTrue(sentence.contains("answer", ignoreCase = true))
    }

    @Test
    fun broadcastFansOutAllTargetsInsteadOfOneLoopOverTargets() {
        val vm = source("ui/BrowserViewModel.kt")
        assertTrue(
            "broadcast must run its targets concurrently",
            vm.contains("async<com.multiai.browser.data.export.BroadcastResult?>")
        )
        assertTrue(
            "broadcast must await every target job",
            vm.contains("jobs.mapNotNull { it.await() }")
        )
        assertTrue(
            "all targets must be marked busy before any send so the pool keeps them alive",
            vm.contains("webViewPool.setSummarizingTabs(targets.map { it.tabId }.toSet())")
        )
    }

    @Test
    fun closedTabStopsWaitingAndPromptQueueStopsOnIt() {
        val vm = source("ui/BrowserViewModel.kt")
        assertTrue(
            "awaitAnswer must check whether the tab still exists inside the poll loop",
            vm.contains("if (tabId !in _uiState.value.tabs) {\n                DiagnosticRecorder.logSync(\"COMPARE\", \"tab closed while waiting for \" + providerId)\n                return AnswerWait.Verdict.TabClosed")
        )
        assertTrue(
            "prompt queue must not count a closed tab as a completed prompt",
            vm.contains("if (verdict is AnswerWait.Verdict.TabClosed) {")
        )
    }

    @Test
    fun sendCancellationIsRethrownAndQueueHonoursTheStoredCap() {
        val vm = source("ui/BrowserViewModel.kt")
        assertTrue(
            "sendPromptToTabOutcome must rethrow CancellationException",
            vm.contains("} catch (e: CancellationException) {\n            // r412: cancellation is not a send failure.")
        )
        assertTrue(
            "addPromptToQueue must enforce MAX_ITEMS before accepting",
            vm.contains("if (_uiState.value.promptQueue.size >= PromptQueueCodec.MAX_ITEMS)")
        )
        assertTrue(
            "startPromptQueue must resolve its target tab inside the coroutine",
            vm.contains("val tab = _uiState.value.tabs[_uiState.value.activeTabId]\n            if (tab == null) {")
        )
    }
}
