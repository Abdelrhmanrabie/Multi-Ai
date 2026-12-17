package com.multiai.browser

import com.multiai.browser.scraper.DiagnosticRecorder
import com.multiai.browser.scraper.HarRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The text log and the .har are written by one action, and the .txt names the .har. r145 found the .txt
 * claiming that file before the write was even attempted, so a failed write left a log pointing at
 * something that does not exist.
 */
class DiagnosticLogSectionTest {

    @Test
    fun aMissingHarSaysWhichOfTheTwoReasonsItIs() {
        // r148: the section used to vanish when there was no .har, so a reader could not tell "no calls were
        // recorded" from "the write failed" — silent absence, the same defect r141 fixed for truncation.
        val noCalls = DiagnosticRecorder.httpCallsSection(
            DiagnosticRecorder.HarStatus.NO_CALLS, "diagnostic.har", null
        )
        assertTrue(noCalls.contains("========== HTTP CALLS =========="))
        assertTrue(noCalls.contains("No HTTP calls were recorded"))
        assertTrue("it must not name a file it did not write", !noCalls.contains("Saved next to this file"))

        val failed = DiagnosticRecorder.httpCallsSection(
            DiagnosticRecorder.HarStatus.WRITE_FAILED, "diagnostic.har", null
        )
        assertTrue(failed.contains("could not be written"))
        assertTrue("it must not name a file it did not write", !failed.contains("Saved next to this file"))

        // A truncated recording is truncated whether or not a file was written.
        val truncated = DiagnosticRecorder.httpCallsSection(
            DiagnosticRecorder.HarStatus.NO_CALLS, "diagnostic.har", "3 earlier call(s) were dropped"
        )
        assertTrue(truncated.contains("3 earlier call(s) were dropped"))
    }

    @Test
    fun theSectionNamesTheFileAndSaysWhatItIs() {
        val section = DiagnosticRecorder.httpCallsSection(
            DiagnosticRecorder.HarStatus.WRITTEN, "diagnostic_2026-12-17_01-00-00.har", null
        )
        assertTrue(section.contains("========== HTTP CALLS =========="))
        assertTrue(section.contains("diagnostic_2026-12-17_01-00-00.har"))
        assertTrue(section.contains("opens in Chrome DevTools"))
        assertTrue("no truncation note when nothing was dropped", !section.contains("dropped"))
    }

    @Test
    fun theSectionCarriesTheTruncationNoteWhenThereIsOne() {
        val section = DiagnosticRecorder.httpCallsSection(
            DiagnosticRecorder.HarStatus.WRITTEN, "diagnostic.har", "7 earlier call(s) were dropped"
        )
        assertTrue(section.contains("7 earlier call(s) were dropped"))
    }

    @Test
    fun aNewRecordingStartsFromAnEmptyHttpBuffer() = kotlinx.coroutines.runBlocking {
        // r150: HarRecorder is a process-lifetime singleton and nothing ever cleared it, so the .har written
        // for a recording held every call since the app launched, and the .txt beside it introduced that file
        // as this session's. Both the samples and the drop count now start again when recording starts.
        val before = HarRecorder.snapshot().size
        HarRecorder.record(
            com.multiai.browser.scraper.HarSample(
                startedAtEpochMs = 1_000L,
                method = "POST",
                url = "https://api.example.com/v1/chat",
                requestHeaders = emptyList(),
                status = 200,
                statusText = "OK",
                responseHeaders = emptyList(),
                mimeType = "application/json",
                responseBytes = 12,
                waitMs = 40
            )
        )
        assertTrue("the sample is in the buffer", HarRecorder.snapshot().size > before)

        DiagnosticRecorder.startRecording()
        DiagnosticRecorder.stopRecording()

        assertTrue(
            "a recording starts with an empty HTTP buffer, not with the app's history",
            HarRecorder.snapshot().isEmpty()
        )
        assertEquals("and the drop count starts at zero too", 0L, HarRecorder.droppedCount())
    }

    @Test
    fun aCappedTextLogSaysItWasCapped() {
        // r153: the text log keeps the newest 2000 entries and dropping the rest was silent, so a reader could
        // not tell a short session from a truncated one — the defect r141 fixed for the .har, in the other
        // artifact.
        assertEquals("", DiagnosticRecorder.entryCapNote(0))
        assertEquals("", DiagnosticRecorder.entryCapNote(-1))

        val note = DiagnosticRecorder.entryCapNote(37)
        assertTrue(note.contains("TRUNCATED LOG"))
        assertTrue(note.contains("37 earlier entries were dropped"))
        assertTrue("it says what the reader is missing", note.contains("keeps the newest 2000"))
    }
}
