package com.multiai.browser

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptIntegrity
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r317: the block-level completeness report, ported from promptfold (MIT, b3a5b94).
 *
 * `packages/core/src/types.ts:103-117` gives the shape, `normalize.ts:140-172` the counting rule,
 * `artifact-parser.ts:41-44` the preview rule, and `drawer.ts:111-116` / `brief/template.ts:47-51` the
 * sentence shown when the report is not complete. What this file pins is that shape, that rule and the one
 * place we are deliberately stricter than the source: a block that is neither classified nor listed as
 * unknown must not read as complete.
 */
class TranscriptIntegrityTest {

    private fun unknown(uuid: String, hint: String, preview: String) =
        TranscriptIntegrity.UnknownBlock(messageUuid = uuid, hint = hint, preview = preview)

    @Test
    fun aCleanCaptureSaysSoInOneLine() {
        val report = TranscriptIntegrity.of(12, 12, emptyList())
        assertTrue(report.complete)
        assertEquals("- **Integrity**: 12 of 12 blocks classified", TranscriptIntegrity.summaryLine(report))
        assertTrue("a clean capture gets no banner", TranscriptIntegrity.warningLines(report).isEmpty())
    }

    @Test
    fun anUnclassifiedBlockMakesTheCaptureIncompleteAndIsNamed() {
        val report = TranscriptIntegrity.of(
            totalBlocks = 12,
            classifiedBlocks = 10,
            unknown = listOf(unknown("m4abcdefgh", "type:mystery_block", "{\"weird\":true}"))
        )
        assertFalse(report.complete)
        assertTrue(TranscriptIntegrity.summaryLine(report).contains("(not complete)"))
        val lines = TranscriptIntegrity.warningLines(report)
        assertTrue(lines.first().contains("2 block(s) could not be parsed"))
        assertTrue(lines.first().contains("nothing was dropped silently"))
        assertTrue(lines.any { it.startsWith("- `type:mystery_block` (message m4abcdef)") })
        assertTrue(lines.any { it.contains("{\"weird\":true}") })
    }

    @Test
    fun aBlockThatIsNeitherClassifiedNorListedIsNotComplete() {
        // Stricter than promptfold, whose rule is `unknown.length === 0`: with that rule a caller that forgot
        // to count a block would certify the capture. The count is the guard against that.
        val report = TranscriptIntegrity.of(totalBlocks = 12, classifiedBlocks = 11, unknown = emptyList())
        assertFalse(report.complete)
        assertTrue(TranscriptIntegrity.summaryLine(report).contains("11 of 12"))
    }

    @Test
    fun thePreviewIsOneLineAndCutAtTwoHundredCharacters() {
        val long = "a".repeat(250)
        val preview = TranscriptIntegrity.preview(long)
        assertEquals(201, preview.length)
        assertTrue(preview.endsWith("\u2026"))
        assertEquals("one line here", TranscriptIntegrity.preview("  one \n line\there  "))
        assertEquals("short", TranscriptIntegrity.preview("short"))
    }

    @Test
    fun aMessageIdIsShortenedTheWayTheAppendixShowsIt() {
        assertEquals("m4abcdef", TranscriptIntegrity.shortUuid("m4abcdefgh-1234"))
        assertEquals("m4", TranscriptIntegrity.shortUuid("m4"))
    }

    @Test
    fun theHeaderCarriesTheReportAndTheBanner() {
        val messages = listOf(
            ExtractedMessage(
                role = "user",
                segments = listOf(TranscriptSegment(type = "text", language = "", content = "hello"))
            )
        )
        val clean = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Claude",
            sourceUrl = "https://claude.ai/chat/abc",
            pageTitle = "A chat",
            messages = messages,
            timestampMs = 1764004484000L,
            integrity = TranscriptIntegrity.of(2, 2, emptyList())
        )
        assertTrue(clean.contains("- **Integrity**: 2 of 2 blocks classified"))
        assertFalse(clean.contains("could not be parsed"))

        val partial = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Claude",
            sourceUrl = "https://claude.ai/chat/abc",
            pageTitle = "A chat",
            messages = messages,
            timestampMs = 1764004484000L,
            integrity = TranscriptIntegrity.of(2, 1, listOf(unknown("m9", "type:weird", "{}")))
        )
        assertTrue(partial.contains("- **Integrity**: 1 of 2 blocks classified (not complete)"))
        assertTrue(partial.contains("1 block(s) could not be parsed"))
        assertTrue(partial.contains("- `type:weird` (message m9): {}"))
    }

    @Test
    fun aHeaderWithoutAReportHasNoIntegrityLine() {
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Claude",
            sourceUrl = "https://claude.ai/chat/abc",
            pageTitle = "A chat",
            messages = listOf(
                ExtractedMessage(
                    role = "user",
                    segments = listOf(TranscriptSegment(type = "text", language = "", content = "hi"))
                )
            ),
            timestampMs = 1764004484000L
        )
        assertFalse(markdown.contains("Integrity"))
    }
}
