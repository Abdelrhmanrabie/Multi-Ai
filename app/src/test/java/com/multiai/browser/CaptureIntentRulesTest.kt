package com.multiai.browser

import com.multiai.browser.data.settings.CaptureIntent
import com.multiai.browser.data.settings.CaptureIntentRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The capture Save rules, tested without a screen.
 *
 * r240: he reported that summarizing a chat downloaded it instead of summarizing it. The drawing was
 * never the problem; the dispatch was. A manual capture is passive and outlives the press that started
 * it, so the press has to be recorded and the Save control has to continue it. These are those rules,
 * in the same shape as r239's SummarizerTabChoices: pure functions in their own file, JVM tests.
 */
class CaptureIntentRulesTest {

    @Test
    fun aSummarizePressRecordsASummarizeIntent() {
        assertEquals(
            CaptureIntent.SUMMARIZE,
            CaptureIntentRules.intentFor(openTargetPicker = false, autoTargetTabId = null)
        )
    }

    @Test
    fun aTransferPressRecordsATransferIntent() {
        assertEquals(
            CaptureIntent.HANDOFF,
            CaptureIntentRules.intentFor(openTargetPicker = true, autoTargetTabId = null)
        )
    }

    @Test
    fun anAutomaticContinueRecordsATransferIntent() {
        // Auto-continue carries its own target and never opens the picker, but it is still a transfer:
        // the finished brief is injected into that tab, so the capture must not end as a summary dialog.
        assertEquals(
            CaptureIntent.HANDOFF,
            CaptureIntentRules.intentFor(openTargetPicker = false, autoTargetTabId = "chatgpt-2")
        )
    }

    @Test
    fun aSummarizeSaveFinishesAsASummaryAndWritesNoFile() {
        val route = CaptureIntentRules.saveRoute(CaptureIntent.SUMMARIZE)
        assertFalse(route.openTargetPicker)
        assertFalse(route.downloadRawTranscript)
    }

    @Test
    fun aTransferSaveFinishesAsATransferAndWritesNoRawFile() {
        val route = CaptureIntentRules.saveRoute(CaptureIntent.HANDOFF)
        assertTrue(route.openTargetPicker)
        assertFalse(route.downloadRawTranscript)
    }

    @Test
    fun onlyAnExplicitDownloadSaveWritesARawFile() {
        // The regression itself: the old binding sent every Save press down the download path, so a
        // summarize press produced a .md in Documents and no summary. This is that assertion, over
        // every intent, so a future press that forgets to route fails here instead of on his phone.
        CaptureIntent.entries.forEach { intent ->
            assertEquals(
                "only a Download press may write the raw transcript, and $intent did",
                intent == CaptureIntent.DOWNLOAD,
                CaptureIntentRules.saveRoute(intent).downloadRawTranscript
            )
        }
    }

    @Test
    fun aSummarizePressPublishesNothingToDocuments() {
        assertFalse(
            CaptureIntentRules.publishesRawTranscript(
                openTargetPicker = false,
                autoTargetTabId = null
            )
        )
    }

    @Test
    fun aTransferPressStillPublishesTheRawTranscript() {
        assertTrue(
            CaptureIntentRules.publishesRawTranscript(
                openTargetPicker = true,
                autoTargetTabId = null
            )
        )
        assertTrue(
            CaptureIntentRules.publishesRawTranscript(
                openTargetPicker = false,
                autoTargetTabId = "chatgpt-2"
            )
        )
    }

    @Test
    fun theSaveControlIsNamedAfterThePressThatStartedIt() {
        assertEquals("Summarize Captured Chat", CaptureIntentRules.menuLabel(CaptureIntent.SUMMARIZE))
        assertEquals(
            "Summarize & Transfer Captured Chat",
            CaptureIntentRules.menuLabel(CaptureIntent.HANDOFF)
        )
        assertEquals("Save Captured Chat", CaptureIntentRules.menuLabel(CaptureIntent.DOWNLOAD))
        // No capture running: the item is not shown, and the fallback must still be the honest one.
        assertEquals("Save Captured Chat", CaptureIntentRules.menuLabel(null))
    }

    @Test
    fun theHintPillAndTheInstructionAgreeWithTheIntent() {
        assertEquals("summarize", CaptureIntentRules.hintVerb(CaptureIntent.SUMMARIZE))
        assertEquals("summarize", CaptureIntentRules.hintVerb(CaptureIntent.HANDOFF))
        assertEquals("save", CaptureIntentRules.hintVerb(CaptureIntent.DOWNLOAD))
        assertEquals("save", CaptureIntentRules.hintVerb(null))

        assertEquals("Summarize", CaptureIntentRules.instructionVerb(CaptureIntent.SUMMARIZE))
        assertEquals("Summarize", CaptureIntentRules.instructionVerb(CaptureIntent.HANDOFF))
        assertEquals("Save", CaptureIntentRules.instructionVerb(CaptureIntent.DOWNLOAD))
    }
}
