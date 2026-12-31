package com.multiai.browser

import com.multiai.browser.data.export.ExportDestination
import com.multiai.browser.data.export.ExportHistoryLog
import com.multiai.browser.data.export.ExportKind
import com.multiai.browser.data.export.ExportRecord
import com.multiai.browser.data.export.ExportState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r287: the export history.
 *
 * Two things are under test and both are about not lying later: a record says the write happened and never
 * that the file is still there, and one unreadable line cannot hide the records after it.
 */
class ExportHistoryTest {

    private fun record(
        file: String = "Chat_Gemini_20261223_001000.md",
        destination: ExportDestination = ExportDestination.DOWNLOADS,
        state: ExportState = ExportState.WRITTEN,
        at: Long = 1764004484000L
    ) = ExportRecord(
        atMs = at,
        kind = ExportHistoryLog.kindOf(file),
        fileName = file,
        bytes = 1234,
        destination = destination,
        state = state,
        label = "Gemini"
    )

    @Test
    fun aRecordSurvivesTheRoundTripThroughTheLogFormat() {
        val line = record().toJsonLine()
        val parsed = ExportHistoryLog.parse(line)
        assertEquals(1, parsed.records.size)
        assertEquals(0, parsed.skipped)
        val read = parsed.records.single()
        assertEquals("Chat_Gemini_20261223_001000.md", read.fileName)
        assertEquals(ExportKind.TRANSCRIPT, read.kind)
        assertEquals(ExportDestination.DOWNLOADS, read.destination)
        assertEquals(ExportState.WRITTEN, read.state)
        assertEquals(1234, read.bytes)
        assertEquals("Gemini", read.label)
    }

    @Test
    fun theKindsAreReadFromWhatTheFileIsRatherThanFromTheCaller() {
        assertEquals(ExportKind.ARCHIVE, ExportHistoryLog.kindOf("MultiAI_chats_20261223_001000.zip"))
        assertEquals(ExportKind.IMAGE, ExportHistoryLog.kindOf("salary-question_20261223-0010_page1.png"))
        assertEquals(ExportKind.DOCUMENT, ExportHistoryLog.kindOf("broadcast_20261223-0010.md"))
        assertEquals(ExportKind.TRANSCRIPT, ExportHistoryLog.kindOf("Chat_Gemini_20261223_001000.md"))
        assertEquals(ExportKind.OTHER, ExportHistoryLog.kindOf("something.bin"))
    }

    @Test
    fun oneUnreadableLineDoesNotHideTheRecordsAfterIt() {
        val text = buildString {
            appendLine(record(file = "a.md").toJsonLine())
            appendLine("this line is not json")
            appendLine(record(file = "b.md").toJsonLine())
        }
        val parsed = ExportHistoryLog.parse(text)
        assertEquals(2, parsed.records.size)
        assertEquals(1, parsed.skipped)
        assertEquals(listOf("a.md", "b.md"), parsed.records.map { it.fileName })
    }

    @Test
    fun theSummaryNeverClaimsAFileStillExists() {
        val parsed = ExportHistoryLog.parse(
            record(destination = ExportDestination.PICKER).toJsonLine() + "\n" + record(file = "x.zip").toJsonLine()
        )
        val summary = ExportHistoryLog.summarize(parsed)
        assertTrue(summary.contains("2 export(s) recorded"))
        assertTrue("the picker destination must be stated as unseen", summary.contains("cannot see where they are"))
        assertFalse("no summary may claim a file exists", summary.lowercase().contains("exists"))
        assertFalse(summary.lowercase().contains("still there"))
    }

    @Test
    fun anEmptyHistorySaysSoWithoutInventingOne() {
        assertTrue(ExportHistoryLog.summarize(ExportHistoryLog.parse("")).contains("No export has been recorded yet"))
    }

    @Test
    fun aFailedWriteIsCountedAsFailed() {
        val parsed = ExportHistoryLog.parse(record(state = ExportState.FAILED).toJsonLine())
        assertEquals(1, parsed.records.count { it.state == ExportState.FAILED })
        assertTrue(ExportHistoryLog.summarize(parsed).contains("1 failed"))
    }

    @Test
    fun aLineWithoutAFileNameIsSkippedRatherThanRecordedAsAnEmptyExport() {
        val parsed = ExportHistoryLog.parse("""{"at":1,"kind":"transcript","bytes":10}""")
        assertEquals(0, parsed.records.size)
        assertEquals(1, parsed.skipped)
    }

    @Test
    fun anUnknownKindOrStateFallsBackToSomethingHonestRatherThanThrowing() {
        val parsed = ExportHistoryLog.parse("""{"at":1,"file":"z.md","kind":"nonsense","destination":"nowhere","state":"???"}""")
        val read = parsed.records.single()
        assertEquals(ExportKind.TRANSCRIPT, read.kind)
        assertEquals(ExportDestination.INTERNAL, read.destination)
        assertEquals(ExportState.WRITTEN, read.state)
    }

    // ── r293: the system-picker path, and the cap ────────────────────────────────────────────────────

    /**
     * The picker path wrote through the launcher and left no record, so a transcript saved through the
     * system dialog was missing from the history entirely. This pins the record it leaves now.
     */
    @Test
    fun aPickerExportIsRecordedWithItsDestinationAndThePickersOwnOutcome() {
        val written = ExportHistoryLog.pickerRecord(
            fileName = "Chat_Gemini_20261223_001000.md",
            bytes = 2048,
            label = "Gemini",
            atMs = 1764004484000L
        )
        assertEquals(ExportDestination.PICKER, written.destination)
        assertEquals(ExportState.WRITTEN, written.state)
        assertEquals(ExportKind.TRANSCRIPT, written.kind)
        assertEquals(2048, written.bytes)
        assertEquals("Gemini", written.label)
        assertTrue(written.note.contains("system picker"))

        val failed = ExportHistoryLog.pickerRecord(
            fileName = "Chat_Gemini_20261223_001000.md",
            bytes = 2048,
            label = "Gemini",
            atMs = 1764004484000L,
            state = ExportState.FAILED
        )
        assertEquals(ExportState.FAILED, failed.state)
        assertTrue("a failed picker write must say nothing was saved", failed.note.contains("nothing was saved"))

        val readBack = ExportHistoryLog.parse(written.toJsonLine()).records.single()
        assertEquals(ExportDestination.PICKER, readBack.destination)
        assertEquals(2048, readBack.bytes)
    }

    @Test
    fun compactionKeepsTheNewestRecordsAndSaysWhatItFolded() {
        val text = (1..12).joinToString("") {
            record(file = "Chat_Gemini_20261223_00$it.md", at = 1764004484000L + it * 1000L).toJsonLine() + "\n"
        }
        val compacted = ExportHistoryLog.compact(text, cap = 5)
        assertTrue("a file over the cap must be rewritten", compacted != null)
        val firstLine = compacted!!.lineSequence().first()
        assertTrue("the fold must be visible in the file", firstLine.contains("\"folded\""))
        assertTrue(firstLine.contains("\"cap\":5"))

        val parsed = ExportHistoryLog.parse(compacted)
        assertEquals(5, parsed.records.size)
        assertEquals(7, parsed.folded?.records)
        assertEquals(5, parsed.folded?.cap)
        assertEquals(1764004484000L + 1000L, parsed.folded?.oldestMs)
        assertEquals(1764004484000L + 7000L, parsed.folded?.newestMs)
        assertEquals(0, parsed.skipped)
        assertEquals(
            "the newest record must survive verbatim",
            "Chat_Gemini_20261223_0012.md",
            parsed.records.last().fileName
        )
    }

    @Test
    fun aSecondCompactionAddsToTheCountRatherThanLosingTheFirstFold() {
        val text = (1..12).joinToString("") {
            record(file = "Chat_Gemini_20261223_00$it.md", at = 1764004484000L + it * 1000L).toJsonLine() + "\n"
        }
        val once = ExportHistoryLog.compact(text, cap = 5)!!
        val twice = ExportHistoryLog.compact(once, cap = 3)!!
        val parsed = ExportHistoryLog.parse(twice)
        assertEquals(3, parsed.records.size)
        assertEquals("7 folded the first time plus 2 the second", 9, parsed.folded?.records)
        assertEquals(1764004484000L + 1000L, parsed.folded?.oldestMs)
        assertEquals(1764004484000L + 9000L, parsed.folded?.newestMs)
    }

    @Test
    fun aFileUnderTheCapIsNotRewritten() {
        val text = (1..3).joinToString("") { record(at = 1764004484000L + it).toJsonLine() + "\n" }
        assertTrue("nothing to fold, nothing to rewrite", ExportHistoryLog.compact(text, cap = 5) == null)
    }

    @Test
    fun theSummarySaysHowManyWereFoldedAndOverWhatDates() {
        val text = (1..12).joinToString("") {
            record(at = 1764004484000L + it * 1000L).toJsonLine() + "\n"
        }
        val summary = ExportHistoryLog.summarize(ExportHistoryLog.parse(ExportHistoryLog.compact(text, cap = 5)!!))
        assertTrue(summary.contains("5 export(s) recorded"))
        assertTrue(summary.contains("7 older export(s) from"))
        assertTrue(summary.contains("keeps the newest 5"))
        assertFalse("no summary may claim a file exists", summary.lowercase().contains("exists"))
    }
}
