package com.multiai.browser

import com.multiai.browser.data.export.BulkExport
import com.multiai.browser.data.export.BulkExportItem
import com.multiai.browser.data.export.Completeness
import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r378: the archive says which kind of shortfall each file has, in the file's own words, and never calls a file whole.
 *
 * Three facts were flattened into one before this round: a read that could not parse some pages, a capture that
 * stopped before the conversation's start, and a header that claims more turns than the body holds. Each is a
 * different thing to a person opening the archive a year later, so each gets its own kind and the reason quotes the
 * sentence the conversation's own file wrote.
 *
 * The fourth case is the one that matters most: a file that says nothing is `unknown`, not `complete`. Nothing in a
 * saved conversation says it is whole, and a file written before the notes existed looks the same from the inside as a
 * whole one written after them.
 *
 * Fixtures are kilobytes and are produced by the real writers - the header writer, the turn writer, r375's
 * `lostPagesNote` and r361's `historyBoundaryNote` - so a change to any of those sentences moves these tests.
 */
class BulkExportCompletenessTest {

    private val now = 1_769_000_000_000L

    private fun turn(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun file(turns: List<ExtractedMessage>, note: String? = null): String {
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/7",
            pageTitle = "A conversation",
            messageCount = turns.size,
            timestampMs = now,
            reachedHistoryBoundary = note == null,
            historyBoundaryNote = note
        )
        return header + turns.mapIndexed { index, message ->
            TranscriptExtractor.formatTurnBlock(index, message)
        }.joinToString("")
    }

    private fun item(id: Long, markdown: String, messageCount: Int = 2) = BulkExportItem(
        id = id,
        providerId = "gemini",
        providerLabel = "Gemini",
        title = "Chat $id",
        sourceUrl = "https://example.com/$id",
        createdAtEpochMs = now + id,
        messageCount = messageCount,
        codeBlockCount = 0,
        markdown = markdown
    )

    private fun twoTurns() = listOf(turn("user", "question"), turn("assistant", "answer"))

    // ── the three facts, kept apart ──────────────────────────────────────────────────────────────

    @Test
    fun aFileThatSaysPagesWereLostIsPartialWithItsOwnSentence() {
        val note = PageDataLayer.lostPagesNote("Gemini", 1, 2)
        val verdict = BulkExport.assess(2, file(twoTurns(), note = note))

        assertEquals(Completeness.State.PARTIAL, verdict.state)
        assertEquals(Completeness.Kind.PAGES, verdict.kind)
        // The reason is the file's sentence, numbers and provider included - not a paraphrase of it.
        assertEquals(note, verdict.reason)
    }

    @Test
    fun aFileThatStoppedAtItsCeilingIsPartialWithItsOwnSentence() {
        val ceiling = CaptureOutcome.historyBoundaryNote(
            pageStillLoading = false,
            limitReached = true,
            turnCeiling = 200
        )!!
        val verdict = BulkExport.assess(2, file(twoTurns(), note = ceiling))

        assertEquals(Completeness.State.PARTIAL, verdict.state)
        assertEquals(Completeness.Kind.STOPPED, verdict.kind)
        assertEquals(ceiling, verdict.reason)
    }

    @Test
    fun aHeaderThatClaimsMoreTurnsThanTheFileHoldsIsPartialWithBothNumbers() {
        val full = file((1..4).map { turn("user", "turn " + it) })
        val cut = full.indexOf("### Turn 3").takeIf { it > 0 } ?: full.length
        val truncated = full.substring(0, cut)

        val verdict = BulkExport.assess(4, truncated)

        assertEquals(Completeness.State.PARTIAL, verdict.state)
        assertEquals(Completeness.Kind.TURNS, verdict.kind)
        assertTrue("the reason must give both numbers: " + verdict.reason, verdict.reason.contains("claims 4 turns"))
        assertTrue("the reason must give both numbers: " + verdict.reason, verdict.reason.contains("holds 2"))
    }

    @Test
    fun aFileThatSaysNothingIsUnknownNotComplete() {
        val verdict = BulkExport.assess(2, file(twoTurns()))

        assertEquals(Completeness.State.UNKNOWN, verdict.state)
        assertEquals(Completeness.Kind.NOT_STATED, verdict.kind)
        assertTrue(
            "the reason must say the file does not say: " + verdict.reason,
            verdict.reason.contains("does not say whether it is whole")
        )
    }

    // ── what must not be read as a shortfall ────────────────────────────────────────────────────

    @Test
    fun theChronologicalNoteInTheHeaderIsNotAStop() {
        val text = file(twoTurns())
        // The writer puts its own note in the header of every file. It is below the metadata fields and says nothing
        // about the capture stopping, so it must not be read as one.
        assertTrue(
            "this test is only worth anything while the writer still writes that line",
            text.contains("> **Note:** Messages are listed")
        )
        assertEquals(Completeness.Kind.NOT_STATED, BulkExport.assess(2, text).kind)
    }

    @Test
    fun aTurnThatQuotesTheCeilingSentenceDoesNotMarkTheFilePartial() {
        // A conversation whose own text contains the ceiling sentence. Only the header is read, so this cannot be
        // mistaken for the file's account of itself.
        val text = file(listOf(turn("user", TranscriptExtractor.HISTORY_BOUNDARY_WARNING + "; oldest turns may be omitted")))
        assertEquals(Completeness.Kind.NOT_STATED, BulkExport.assess(1, text).kind)
    }

    // ── what the archive carries for a reader who does not have the app ─────────────────────────

    @Test
    fun theManifestNamesTheKindOfEveryShortfall() {
        val pages = PageDataLayer.lostPagesNote("Gemini", 1, 2)
        val ceiling = CaptureOutcome.historyBoundaryNote(false, true, 200)!!
        val archive = BulkExport.buildArchive(
            listOf(
                item(1, file(twoTurns(), note = pages)),
                item(2, file(twoTurns(), note = ceiling)),
                item(3, file(twoTurns()))
            ),
            now
        )

        val manifest = JSONObject(archive.manifestJson)
        assertEquals(2, manifest.getInt("format_version"))
        val records = manifest.getJSONArray("conversations")
        val byTitle = (0 until records.length()).associate { index ->
            val record = records.getJSONObject(index)
            record.getString("title") to
                (record.getString("completeness") to record.getString("completeness_kind"))
        }
        assertEquals("partial" to "pages", byTitle["Chat 1"])
        assertEquals("partial" to "stopped", byTitle["Chat 2"])
        assertEquals("unknown" to "not_stated", byTitle["Chat 3"])
        // Nothing in the archive claims a conversation is whole.
        assertFalse("no record may say complete", archive.manifestJson.contains("\"complete\""))
        assertEquals(0, archive.completeCount)
        assertEquals(2, archive.partialCount)
        assertEquals(1, archive.unknownCount)
    }

    @Test
    fun theReadmeExplainsEveryKindInPlainWords() {
        val archive = BulkExport.buildArchive(listOf(item(1, file(twoTurns()))), now)
        val readme = BulkExport.readEntry(archive.bytes, BulkExport.README_ENTRY) ?: ""

        for (kind in listOf("pages", "stopped", "turns", "not_stated")) {
            assertTrue("the README must explain the kind " + kind, readme.contains(kind))
        }
        assertTrue(
            "the README must say that a file which says nothing is not called whole",
            readme.contains("not the same as complete")
        )
        assertTrue("the README must say where the reason comes from", readme.contains("the file's words") ||
            readme.contains("the note the file carries"))
    }
}
