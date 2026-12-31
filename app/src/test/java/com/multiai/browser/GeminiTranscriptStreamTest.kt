package com.multiai.browser

import com.multiai.browser.data.export.BulkExport
import com.multiai.browser.data.export.Completeness
import com.multiai.browser.scraper.CaptureRoute
import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.GeminiTranscriptStream
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptIntegrity
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * r389: a long Gemini capture is written to the file while it is read.
 *
 * What is pinned here, and why each one matters to a person holding the phone:
 *
 * 1. The file a streamed run produces is the same document the in-memory formatter produces for the same turns -
 *    same order, same headings, same separators. Streaming must not become a second file format.
 * 2. The pages arrive newest first and the file reads oldest first, which is the only order a conversation makes
 *    sense in.
 * 3. A turn cut at a page boundary is written once, in its own place, in its longer form.
 * 4. A run that dies partway leaves a file that says it did not finish, and does not pretend to be a transcript.
 * 5. The budget is the one he asked for.
 */
class GeminiTranscriptStreamTest {

    private fun message(text: String, role: String = "user") = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun tempDir(): File = Files.createTempDirectory("gemini-stream").toFile()

    /** The header the stream writes at close, built exactly as the view model builds it. */
    /**
     * r390: `partsNote` is a parameter because the header the stream route writes carries the Parts line the
     * stream accumulated. A streamed file without it was the one capture route still silent about what it held.
     */
    private fun headerFor(messages: Int, note: String?, partsNote: String? = null): String =
        TranscriptExtractor.formatTranscriptHeader(
        providerLabel = "Gemini",
        sourceUrl = "https://gemini.google.com/app/abc",
        pageTitle = "A conversation",
        messageCount = messages,
        timestampMs = 1_700_000_000_000L,
        reachedHistoryBoundary = note == null,
        historyBoundaryNote = note,
        duplicateMessageCount = 0,
        extractionTier = PageDataLayer.TIER,
        usedHeuristicFallback = false,
        dataLayerSource = DataLayerMechanism.GEMINI.label,
        captureMode = CaptureRoute.MODE_PAGE_DATA,
        integrityNote = TranscriptIntegrity.noTaxonomyLine(messages),
        partsNote = partsNote
    )

    @Test
    fun theBudgetIsTheOneHeAskedFor() {
        assertEquals(100_000_000, PageDataLayer.GEMINI_MAX_TRANSCRIPT_CHARS)
    }

    @Test
    fun aStreamedFileIsTheDocumentTheWholeFileFormatterWrites() {
        val newest = listOf(message("newest question"), message("newest answer", "assistant"))
        val older = listOf(message("older question"), message("older answer", "assistant"))
        val dir = tempDir()
        val stream = GeminiTranscriptStream.open(dir, "streamed.md", "Gemini")!!
        stream.acceptPage(newest)
        stream.acceptPage(older)
        val turns = stream.finish()

        val merged = PageDataLayer.mergePages(listOf(newest, older))
        assertEquals(merged.size, turns)
        assertTrue(stream.close(headerFor(turns, null, stream.partsNote())))

        val expected = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/abc",
            pageTitle = "A conversation",
            messages = merged,
            timestampMs = 1_700_000_000_000L,
            reachedHistoryBoundary = true,
            historyBoundaryNote = null,
            duplicateMessageCount = 0,
            extractionTier = PageDataLayer.TIER,
            usedHeuristicFallback = false,
            dataLayerSource = DataLayerMechanism.GEMINI.label,
            captureMode = CaptureRoute.MODE_PAGE_DATA,
            integrityNote = TranscriptIntegrity.noTaxonomyLine(turns)
        )
        assertEquals(expected, File(dir, "streamed.md").readText(Charsets.UTF_8))
    }

    @Test
    fun theFileReadsOldestFirstEvenThoughTheNewestPageArrivesFirst() {
        val newest = listOf(message("NEWEST"))
        val older = listOf(message("OLDEST"))
        val dir = tempDir()
        val stream = GeminiTranscriptStream.open(dir, "order.md", "Gemini")!!
        stream.acceptPage(newest)
        stream.acceptPage(older)
        val turns = stream.finish()
        assertTrue(stream.close(headerFor(turns, null)))

        val text = File(dir, "order.md").readText(Charsets.UTF_8)
        assertTrue("the older turn comes first", text.indexOf("OLDEST") < text.indexOf("NEWEST"))
        assertTrue("and it is the first turn of the file", text.contains("### Turn 1\n\n**User**\n\nOLDEST"))
    }

    @Test
    fun aTurnCutAtThePageBoundaryIsWrittenOnceInItsLongerForm() {
        // The same assistant turn, cut where one page ends and the older one begins. The newer page carries the
        // longer text, so that is the version the file must hold, at the boundary's own position.
        val cutShort = "The first half of one long answer that the server split at the page boundary."
        val cutLong = cutShort + " And this is the rest of it, which the newer page carries."
        // A page is oldest-first inside itself, so the newer page begins with the continuation of the cut turn.
        val newest = listOf(message(cutLong, "assistant"), message("newest question"))
        val older = listOf(message("older question"), message(cutShort, "assistant"))
        val dir = tempDir()
        val stream = GeminiTranscriptStream.open(dir, "boundary.md", "Gemini")!!
        stream.acceptPage(newest)
        stream.acceptPage(older)
        val turns = stream.finish()
        assertTrue(stream.close(headerFor(turns, null)))

        val text = File(dir, "boundary.md").readText(Charsets.UTF_8)
        assertFalse("the short half is not in the file", text.contains(cutShort + "\n"))
        assertTrue("the long half is", text.contains(cutLong))
        assertEquals("and it appears exactly once", 1, Regex(Regex.escape(cutLong)).findAll(text).count())
        assertEquals("three turns, not four", 3, Regex("### Turn ").findAll(text).count())
        assertTrue("in the boundary's place, before the newest turn", text.indexOf(cutLong) < text.indexOf("newest question"))
    }

    @Test
    fun aTruncatedNewerHeadIsDroppedWhenTheOlderPageCarriesTheWholeTurn() {
        // The other half of the same boundary: the page read first carries the truncated head, and the older page
        // holds the whole turn. The newer page's head block is the one that must come out of the file.
        val cutShort = "The first half of one long answer that the server split at the page boundary."
        val cutLong = cutShort + " And this is the rest of it, which the older page carries."
        val newest = listOf(message(cutShort, "assistant"), message("newest question"))
        val older = listOf(message("older question"), message(cutLong, "assistant"))
        val dir = tempDir()
        val stream = GeminiTranscriptStream.open(dir, "head.md", "Gemini")!!
        stream.acceptPage(newest)
        stream.acceptPage(older)
        val turns = stream.finish()
        assertTrue(stream.close(headerFor(turns, null)))

        val text = File(dir, "head.md").readText(Charsets.UTF_8)
        assertEquals("three turns, not four", 3, Regex("### Turn ").findAll(text).count())
        assertEquals("the whole turn once", 1, Regex(Regex.escape(cutLong)).findAll(text).count())
        assertFalse("and the truncated head is gone", text.contains(cutShort + "\n"))
        assertTrue("in the boundary's place", text.indexOf(cutLong) < text.indexOf("newest question"))
    }

    @Test
    fun aCaptureThatReachedTheEndSaysSoAndIsVerdictedComplete() {
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/abc",
            pageTitle = "A conversation",
            messages = listOf(message("one"), message("two", "assistant")),
            timestampMs = 1_700_000_000_000L,
            reachedHistoryBoundary = true,
            historyBoundaryNote = null,
            endNote = PageDataLayer.GEMINI_END_NOTE,
            extractionTier = PageDataLayer.TIER,
            dataLayerSource = DataLayerMechanism.GEMINI.label,
            captureMode = CaptureRoute.MODE_PAGE_DATA,
            integrityNote = TranscriptIntegrity.noTaxonomyLine(2)
        )
        assertTrue("the file states the fact", markdown.contains(PageDataLayer.GEMINI_END_NOTE))
        assertFalse("and it is not a warning", markdown.contains("partial capture"))

        val verdict = BulkExport.assess(messageCount = 2, markdown = markdown)
        assertEquals(Completeness.State.COMPLETE, verdict.state)
        assertEquals(Completeness.Kind.END, verdict.kind)
        assertEquals(PageDataLayer.GEMINI_END_NOTE, verdict.reason)
    }

    @Test
    fun aFileThatSaysNothingIsStillUnknown() {
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/abc",
            pageTitle = "A conversation",
            messages = listOf(message("one"), message("two", "assistant")),
            timestampMs = 1_700_000_000_000L,
            reachedHistoryBoundary = true,
            historyBoundaryNote = null,
            extractionTier = PageDataLayer.TIER,
            dataLayerSource = DataLayerMechanism.GEMINI.label,
            captureMode = CaptureRoute.MODE_PAGE_DATA,
            integrityNote = TranscriptIntegrity.noTaxonomyLine(2)
        )
        val verdict = BulkExport.assess(messageCount = 2, markdown = markdown)
        assertEquals(Completeness.State.UNKNOWN, verdict.state)
        assertEquals(Completeness.Kind.NOT_STATED, verdict.kind)
    }

    @Test
    fun aRunThatDiesPartwayLeavesAFileThatSaysItDidNotFinish() {
        val dir = tempDir()
        val stream = GeminiTranscriptStream.open(dir, "unfinished.md", "Gemini")!!
        stream.acceptPage(listOf(message("a turn that arrived")))
        stream.finish()
        stream.abort(delete = false)

        val text = File(dir, "unfinished.md").readText(Charsets.UTF_8)
        assertTrue("it says it is in progress", text.contains("# Capture in progress"))
        assertTrue("and that a file still carrying that header never finished", text.contains("did not finish"))
        assertTrue("and that the older end is missing", text.contains("older end of the conversation is missing"))
        assertTrue("the turn that arrived is there", text.contains("a turn that arrived"))
        assertFalse("but it makes no claim to be a numbered transcript", text.contains("### Turn 1"))
    }

    @Test
    fun aStreamThatWroteNothingIsDeletedRatherThanLeftBehind() {
        val dir = tempDir()
        val stream = GeminiTranscriptStream.open(dir, "empty.md", "Gemini")!!
        assertEquals(0, stream.finish())
        stream.abort(delete = true)
        assertFalse(File(dir, "empty.md").exists())
    }
}
