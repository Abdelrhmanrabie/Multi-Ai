package com.multiai.browser

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.ManualCaptureAssembler
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The manual capture writes each turn to disk as the user scrolls past it, so the file is in
 * capture order (newest first) and has no turn numbers. These tests cover the pass that turns that
 * into the same file the endpoint path produces.
 */
class ManualCaptureAssemblerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun message(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun spool(vararg entries: Triple<Int, Int, ExtractedMessage>): File {
        val file = folder.newFile("capture.md")
        file.writeText(
            buildString {
                entries.forEach { entry ->
                    appendLine("<!--multi-ai-turn pos=${entry.first} seq=${entry.second}-->")
                    append(TranscriptExtractor.formatTurnBody(entry.third))
                }
            },
            Charsets.UTF_8
        )
        return file
    }

    @Test
    fun turnsCapturedWhileScrollingUpAreWrittenInReadingOrder() {
        // Captured newest first, because that is what scrolling up finds.
        val file = spool(
            Triple(3000, 1, message("assistant", "third")),
            Triple(1000, 2, message("user", "first")),
            Triple(2000, 3, message("assistant", "second"))
        )

        val result = ManualCaptureAssembler.assemble(file, "# Chat\n\n")

        assertEquals(3, result.turnCount)
        val first = result.markdown.indexOf("first")
        val second = result.markdown.indexOf("second")
        val third = result.markdown.indexOf("third")
        assertTrue("first turn should come before the second", first in 0 until second)
        assertTrue("second turn should come before the third", second in 0 until third)
        assertTrue(result.markdown.contains("### Turn 1"))
        assertTrue(result.markdown.contains("### Turn 3"))
        assertTrue(!result.markdown.contains(ManualCaptureAssembler.TURN_MARKER_PREFIX))
    }

    @Test
    fun theAssembledFileMatchesWhatTheEndpointPathProduces() {
        val messages = listOf(
            message("user", "hello"),
            message("assistant", "hi there")
        )
        val file = spool(
            Triple(200, 1, messages[1]),
            Triple(100, 2, messages[0])
        )
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini #1",
            sourceUrl = "https://gemini.google.com/app/x",
            pageTitle = "T",
            messageCount = messages.size,
            timestampMs = 0L,
            reachedHistoryBoundary = true,
            duplicateMessageCount = 0,
            extractionTier = "manual_scroll",
            usedHeuristicFallback = false
        )

        val assembled = ManualCaptureAssembler.assemble(file, header)
        val expected = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini #1",
            sourceUrl = "https://gemini.google.com/app/x",
            pageTitle = "T",
            messages = messages,
            timestampMs = 0L,
            reachedHistoryBoundary = true,
            duplicateMessageCount = 0,
            extractionTier = "manual_scroll",
            usedHeuristicFallback = false
        )

        assertEquals(expected, assembled.markdown)
    }

    @Test
    fun aCaptureWithNoUsablePositionsIsReversedRatherThanLeftUpsideDown() {
        val file = spool(
            Triple(0, 1, message("assistant", "last")),
            Triple(0, 2, message("user", "first"))
        )

        val result = ManualCaptureAssembler.assemble(file, "# Chat\n\n")

        assertTrue(result.markdown.indexOf("first") < result.markdown.indexOf("last"))
    }

    @Test
    fun theFileFormatIsUnchanged() {
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "P",
            sourceUrl = "U",
            pageTitle = "T",
            messages = listOf(message("user", "one"), message("assistant", "two")),
            timestampMs = 0L,
            reachedHistoryBoundary = true,
            duplicateMessageCount = 0,
            extractionTier = "dom_hydrated",
            usedHeuristicFallback = false
        )

        assertTrue(markdown.startsWith("# T\n\n"))
        assertTrue(
            markdown.contains(
                "---\n\n### Turn 1\n\n**User**\n\none\n\n---\n\n### Turn 2\n\n**Assistant**\n\ntwo"
            )
        )
        assertTrue(markdown.endsWith("two\n"))
        assertTrue(markdown.contains("- **Extraction**: dom_hydrated (heuristic fallback: no)"))
    }

    @Test
    fun anEmptySpoolProducesNoFileContent() {
        val file = folder.newFile("empty.md")
        file.writeText("", Charsets.UTF_8)

        val result = ManualCaptureAssembler.assemble(file, "# Chat\n\n")

        assertEquals(0, result.turnCount)
        assertEquals("", result.markdown)
    }
}
