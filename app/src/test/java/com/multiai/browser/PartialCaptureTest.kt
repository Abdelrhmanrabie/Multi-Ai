package com.multiai.browser

import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r376: a capture whose own file says pages could not be read is partial, and the app says so where people look.
 *
 * r375 made a lost page visible inside the file. That was one surface: the person has to open the file and read its
 * second line. The library row and the search sentence said nothing, and `isIncomplete` could not help, because a
 * capture that lost a page is internally consistent: the declared count matches the turns that were kept.
 *
 * Three rules are pinned here.
 *
 * - **The file is the only source.** The note is read out of the capture's own header when the file is parsed, and a
 *   capture record carries it through the index. Nothing asks the capture path what happened at capture time.
 * - **Absent is unknown, not complete.** A file with no note is not called partial, and nothing anywhere is called
 *   complete on that basis. A file written before r375 and a complete file written after it look the same from the
 *   inside, so the app adds a warning or says nothing.
 * - **The recognition rule cannot misfire.** Only the header is examined, which is every line before the first
 *   `### Turn ` heading, and the line has to be the whole sentence with usable numbers. A turn that quotes the
 *   sentence, the app's own chronological-order note, and the r361 boundary notes are all tested as not-a-flag.
 *
 * The fixtures are the real writers, not copies of their output: `formatTranscriptHeader` with the note r375's
 * `PageDataLayer.lostPagesNote` produces the file, so a change to either sentence moves these tests. Kilobytes, so this
 * runs in one 2 GB daemon.
 */
class PartialCaptureTest {

    private val now = 1_769_000_000_000L

    private fun turn(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    /** The lost-pages sentence r375 writes, by its own function rather than typed out here. */
    private fun lostPagesNote(lost: Int = 1, requested: Int = 2) =
        PageDataLayer.lostPagesNote("Gemini", lost, requested)

    /**
     * One capture file, produced by the header and turn writers.
     *
     * [note] is written the way r375 writes it: a header note line, which the writer only emits when the capture is
     * partial. Null means a header with no note at all, which is what a complete capture and every pre-r375 capture
     * have.
     */
    private fun captureText(turns: List<ExtractedMessage>, note: String? = null): String {
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/9",
            pageTitle = "A long conversation",
            messageCount = turns.size,
            timestampMs = now,
            reachedHistoryBoundary = note == null,
            historyBoundaryNote = note
        )
        return header + turns.mapIndexed { index, message ->
            TranscriptExtractor.formatTurnBlock(index, message)
        }.joinToString("")
    }

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-partial-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        return dir
    }

    private fun write(dir: File, name: String, text: String): File {
        val file = File(dir, name)
        file.writeText(text, Charsets.UTF_8)
        return file
    }

    private fun parseOf(text: String): TranscriptLibrary.Capture? {
        val dir = tempDir()
        val file = write(dir, "capture.md", text)
        return TranscriptLibrary.parse(file.absolutePath, text)
    }

    // ── the file is the source ────────────────────────────────────────────────────────────────────

    @Test
    fun aFileThatSaysPagesWereLostIsPartial() {
        val text = captureText(listOf(turn("user", "how do I get paid?")), note = lostPagesNote())
        val capture = parseOf(text)!!

        assertEquals(lostPagesNote(), capture.partialNote)
        assertTrue(TranscriptLibrary.isPartial(capture))
        // The row shows exactly the file's own sentence, numbers and provider included.
        assertEquals(lostPagesNote(), TranscriptLibrary.shortfall(capture))
        // The count is honest: nothing was truncated at the end, so the r372 check stays quiet.
        assertEquals(1, capture.declaredMessageCount)
        assertEquals(1, capture.turns.size)
        assertFalse(TranscriptLibrary.isIncomplete(capture))
    }

    @Test
    fun aFileWithNoNoteIsNotCalledPartial() {
        val text = captureText(listOf(turn("user", "how do I get paid?")))
        val capture = parseOf(text)!!

        assertNull(capture.partialNote)
        assertFalse(TranscriptLibrary.isPartial(capture))
        // Absent means unknown: the app says nothing, and in particular does not say "complete".
        assertNull(TranscriptLibrary.shortfall(capture))
    }

    @Test
    fun theIndexCarriesTheNoteWithoutReadingTheFileAgain() {
        val dir = tempDir()
        val text = captureText(listOf(turn("user", "how do I get paid?")), note = lostPagesNote(2, 3))
        write(dir, "partial.md", text)

        val first = TranscriptLibrary.load(dir)
        assertEquals(lostPagesNote(2, 3), first.captures[0].partialNote)

        // The second open takes the record from the index instead of the file, and the note survives that.
        val second = TranscriptLibrary.load(dir)
        assertEquals(1, second.reused)
        assertEquals(lostPagesNote(2, 3), second.captures[0].partialNote)
        assertTrue(TranscriptLibrary.isPartial(second.captures[0]))
    }

    @Test
    fun anIndexThatCannotSayItIsRebuiltRatherThanTrusted() {
        val dir = tempDir()
        val text = captureText(listOf(turn("user", "how do I get paid?")), note = lostPagesNote())
        val captureFile = write(dir, "partial.md", text)
        // This build's version line, but the old record shape: nine fields, no note. A reader that trusted it would
        // answer "no note" for a file that has one, which is the whole failure this round exists to prevent.
        val oldRecord = listOf(
            "C",
            captureFile.absolutePath,
            captureFile.length().toString(),
            captureFile.lastModified().toString(),
            "",
            "Gemini",
            "A long conversation",
            "1",
            "https://gemini.google.com/app/9"
        ).joinToString("\t")
        write(
            dir,
            TranscriptLibrary.INDEX_FILE_NAME,
            "MULTIAI-INDEX\t" + TranscriptLibrary.INDEX_VERSION + "\n" + oldRecord + "\nE\t1\n"
        )

        val index = TranscriptLibrary.load(dir)

        assertTrue("an index that cannot answer must be rebuilt", index.rebuilt)
        assertEquals(1, index.reindexed)
        assertEquals(lostPagesNote(), index.captures[0].partialNote)
    }

    // ── the recognition rule cannot misfire ───────────────────────────────────────────────────────

    @Test
    fun theChronologicalOrderNoteInTheHeaderIsNotAPartialFlag() {
        val text = captureText(listOf(turn("user", "how do I get paid?")))
        // The writer puts its own `> **Note:**` line in the same header block. It must not read as a lost page.
        assertTrue(
            "this test is only worth anything while the writer still writes that line",
            text.contains("> **Note:** Messages are listed")
        )
        assertNull(parseOf(text)!!.partialNote)
    }

    @Test
    fun aTurnThatQuotesTheSentenceIsNotAPartialFlag() {
        // A person pasting the app's own sentence into a chat: the line is in a turn, after the first turn heading,
        // which is outside the header the reader examines.
        val text = captureText(listOf(turn("user", "> **Note:** " + lostPagesNote())))
        assertTrue(text.contains("### Turn 1"))
        assertNull(parseOf(text)!!.partialNote)
    }

    @Test
    fun theR361BoundaryNoteIsNotReadAsLostPages() {
        val ceiling = CaptureOutcome.historyBoundaryNote(
            pageStillLoading = false,
            limitReached = true,
            turnCeiling = 200
        )!!
        val text = captureText(listOf(turn("user", "how do I get paid?")), note = ceiling)

        assertTrue(text.contains("> **Note:** The capture stopped at its own ceiling of 200 turns"))
        val capture = parseOf(text)!!
        assertNull(capture.partialNote)
        assertFalse(TranscriptLibrary.isPartial(capture))
        // This round recognises the lost-pages note only. A scroll capture that stopped at a ceiling is a different
        // fact with its own sentence, and folding it in would widen what "partial" means without a decision for it.
        assertNull(TranscriptLibrary.shortfall(capture))
    }

    @Test
    fun theRecogniserAcceptsTheWritersSentenceAndNothingElse() {
        assertEquals(
            lostPagesNote(),
            TranscriptLibrary.lostPagesNoteIn("> **Note:** " + lostPagesNote())
        )
        // Impossible numbers: five pages lost out of two.
        assertNull(
            TranscriptLibrary.lostPagesNoteIn(
                "> **Note:** 5 of 2 pages of this Gemini conversation could not be read, " +
                    "so turns may be missing from this file."
            )
        )
        // Nothing lost is not a loss.
        assertNull(
            TranscriptLibrary.lostPagesNoteIn(
                "> **Note:** 0 of 2 pages of this Gemini conversation could not be read, " +
                    "so turns may be missing from this file."
            )
        )
        // The marker without the sentence, and the sentence without the marker.
        assertNull(TranscriptLibrary.lostPagesNoteIn("> **Note:** Messages are listed in chronological order."))
        assertNull(TranscriptLibrary.lostPagesNoteIn(lostPagesNote()))
    }

    // ── the row and the search sentence agree ────────────────────────────────────────────────────

    @Test
    fun theSearchSentenceAndTheRowsCountTheSamePartialCaptures() {
        val dir = tempDir()
        write(
            dir,
            "partial.md",
            captureText(listOf(turn("user", "the quota ran out")), note = lostPagesNote())
        )
        write(dir, "clean.md", captureText(listOf(turn("user", "the quota came back"))))

        val index = TranscriptLibrary.load(dir)
        val result = TranscriptLibrary.search(index, "quota")

        assertEquals(2, result.matches.size)
        assertEquals(1, result.partial)
        assertTrue(result.sentence(), result.sentence().contains("1 saved capture is missing pages"))
        // The rows come from the same records: one row says it, one does not, and the row that says it says the
        // file's own sentence. The count in the sentence is the same predicate, over the same records.
        val rows = index.captures.map { TranscriptLibrary.shortfall(it) }
        assertEquals(1, rows.count { it != null })
        assertEquals(lostPagesNote(), rows.first { it != null })
        assertEquals(result.partial, index.captures.count { TranscriptLibrary.isPartial(it) })
    }

    @Test
    fun aSearchThatFindsNothingStillSaysACaptureIsPartial() {
        val dir = tempDir()
        write(dir, "partial.md", captureText(listOf(turn("user", "the quota ran out")), note = lostPagesNote(2, 3)))

        val result = TranscriptLibrary.search(TranscriptLibrary.load(dir), "nothingmatchesthis")

        assertTrue(result.isEmpty)
        assertEquals(1, result.partial)
        assertTrue(result.sentence(), result.sentence().contains("1 saved capture is missing pages"))
    }

    @Test
    fun aCompleteLibrarySaysNothingAboutMissingPages() {
        val dir = tempDir()
        write(dir, "clean.md", captureText(listOf(turn("user", "the quota came back"))))

        val result = TranscriptLibrary.search(TranscriptLibrary.load(dir), "quota")

        assertEquals(1, result.matches.size)
        assertEquals(0, result.partial)
        assertFalse(result.sentence(), result.sentence().contains("missing pages"))
        assertNull(result.matches.first().capture.partialNote)
    }
}
