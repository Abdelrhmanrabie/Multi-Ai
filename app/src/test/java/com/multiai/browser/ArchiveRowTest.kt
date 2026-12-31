package com.multiai.browser

import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.data.local.ChatTranscriptEntity
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.ui.ArchiveRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r381: the archive's rows, as a value and as a list.
 *
 * The archive used to compose every row at once: 300 saved conversations meant 300 row surfaces on the main thread,
 * each with its preview rendered, before the dialog could be read. Two things are testable without a device, and this
 * file pins both:
 *
 * - **What a row says.** [ArchiveRow.of] is a pure function of the record and the file's own shortfall sentence, so a
 *   JVM test can state a row's heading, its time and count, its preview line and its partial sentence.
 * - **That the list is lazy.** A composable cannot be called from a JVM test, so the list is read from the screen's own
 *   function body: a `LazyColumn` with keyed `items`, no `forEach` over the whole library, and no preview rendered by
 *   the dialog itself.
 *
 * What this file cannot show: that Compose composes only the rows on screen. That is the platform's behaviour, and the
 * round report says so.
 */
class ArchiveRowTest {

    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "could not find $relative from ${root.absolutePath}; tried " +
                    candidates.joinToString { it.absolutePath }
            )
    }

    private fun flat(text: String) = text.replace(Regex("\\s+"), " ")

    /** One function's text, from its declaration to the next one at the same indentation. */
    private fun functionBody(source: String, name: String): String {
        val start = source.indexOf("fun " + name + "(")
        assertTrue("$name must exist in the file", start >= 0)
        val next = Regex("\\n {4}(private |internal |public )?(suspend )?fun ").find(source, start + 1)
        return source.substring(start, next?.range?.first ?: source.length)
    }

    private val archive: String
        get() = flat(
            functionBody(
                repoFile("src/main/java/com/multiai/browser/ui/BrowserScreen.kt").readText(),
                "SavedBriefsArchiveDialog"
            )
        )

    private fun entity(
        preview: String = "a short answer",
        messages: Int = 2
    ) = ChatTranscriptEntity(
        id = 1L,
        providerId = "gemini",
        providerLabel = "Gemini",
        sourceUrl = "https://gemini.google.com/app/1",
        pageTitle = "Term sketches",
        messageCount = messages,
        codeBlockCount = 0,
        transcriptFilePath = "/data/user/0/com.multiai.browser/files/transcripts/2026-12-23-a.md",
        previewText = preview,
        rawTranscriptPath = "",
        handoffBriefPath = null,
        handoffBriefContent = null,
        publicDownloadUri = null,
        publicHandoffUri = null,
        hopNumber = 2,
        createdAtEpochMs = 1_700_000_000_000L
    )

    /** A capture file as the app writes it, built by the app's own header writer. */
    private fun headerText(
        messageCount: Int,
        reachedHistoryBoundary: Boolean = true,
        historyBoundaryNote: String? = null
    ): String = TranscriptExtractor.formatTranscriptHeader(
        providerLabel = "Gemini",
        sourceUrl = "https://gemini.google.com/app/1",
        pageTitle = "Term sketches",
        messageCount = messageCount,
        timestampMs = 1_700_000_000_000L,
        reachedHistoryBoundary = reachedHistoryBoundary,
        historyBoundaryNote = historyBoundaryNote
    )

    @Test
    fun aRowReadsItsProviderItsHopItsTimeAndItsCount() {
        val row = ArchiveRow.of(entity(messages = 7), shortfall = null) { "Dec 23, 22:10" }
        assertEquals("Gemini · Hop #2", row.title)
        assertEquals("Dec 23, 22:10 · 7 msgs", row.meta)
    }

    @Test
    fun aRowsPreviewIsTheReadingOfTheStoredTextNotTheStoredText() {
        // The stored preview is TeX; the row shows what the document would show. The expected line is the one
        // PreviewLineTest already pins, so this asserts the value a person reads, not a copy of the converter's input.
        val row = ArchiveRow.of(entity(preview = "so \$x^2\$ is the square of it"), shortfall = null) { "" }
        assertEquals("so x² is the square of it", row.previewLine)
    }

    @Test
    fun aCaptureThatStoredNoPreviewHasNoPreviewLine() {
        assertEquals("", ArchiveRow.of(entity(preview = ""), shortfall = null) { "" }.previewLine)
    }

    @Test
    fun aPartialCapturesRowSaysWhatItsOwnFileSays() {
        // The sentence is the writer's, the file is the header writer's, and the shortfall rule is the library's:
        // nothing in this test types the sentence the row is expected to show.
        val sentence = PageDataLayer.lostPagesNote("Gemini", 2, 5)
        val capture = TranscriptLibrary.parse(
            entity().transcriptFilePath,
            headerText(
                messageCount = 0,
                reachedHistoryBoundary = false,
                historyBoundaryNote = sentence
            )
        ) ?: throw AssertionError("a header with a title must parse as a capture")
        assertEquals(sentence, TranscriptLibrary.shortfall(capture))

        val row = ArchiveRow.of(entity(), shortfall = TranscriptLibrary.shortfall(capture)) { "" }
        assertEquals(sentence, row.shortfall)
        assertTrue("the sentence names what was lost", sentence.contains("2 of 5 pages"))
    }

    @Test
    fun aHeaderThatClaimsMoreTurnsThanTheFileHoldsSaysSoOnItsRow() {
        val capture = TranscriptLibrary.parse(entity().transcriptFilePath, headerText(messageCount = 4))
            ?: throw AssertionError("a header with a title must parse as a capture")
        val shortfall = TranscriptLibrary.shortfall(capture)
        assertEquals("incomplete: the header claims 4 turns and the file holds 0", shortfall)
        assertEquals(shortfall, ArchiveRow.of(entity(), shortfall = shortfall) { "" }.shortfall)
    }

    @Test
    fun aCaptureWhoseHeaderAndFileAgreeSaysNothingAboutBeingShort() {
        val capture = TranscriptLibrary.parse(entity().transcriptFilePath, headerText(messageCount = 0))
            ?: throw AssertionError("a header with a title must parse as a capture")
        assertNull("a complete capture gets no sentence", TranscriptLibrary.shortfall(capture))
        assertNull(ArchiveRow.of(entity(), shortfall = TranscriptLibrary.shortfall(capture)) { "" }.shortfall)
    }

    @Test
    fun aBlankSentenceIsNotARowSentence() {
        assertNull(ArchiveRow.of(entity(), shortfall = "   ") { "" }.shortfall)
    }

    @Test
    fun theArchiveListIsLazyAndKeyed() {
        assertTrue(
            "the archive must compose only the rows on screen",
            archive.contains("LazyColumn(")
        )
        assertTrue(
            "and key them, so a row keeps its identity as the list changes",
            archive.contains("items(visibleTranscripts, key = { it.id })")
        )
        assertFalse(
            "the eager loop is what built every row before the dialog could be read",
            archive.contains("visibleTranscripts.forEach")
        )
    }

    @Test
    fun aRowsTextIsBuiltInsideTheItemSoOnlyComposedRowsBuildIt() {
        val itemsAt = archive.indexOf("items(visibleTranscripts")
        val ofAt = archive.indexOf("ArchiveRow.of(")
        assertTrue("the list must be an items call", itemsAt >= 0)
        assertTrue("the row's text must be built inside the item lambda", ofAt > itemsAt)
        assertEquals(
            "and only there: one construction, inside the loop, not a second one over the whole list",
            1,
            Regex("ArchiveRow\\.of\\(").findAll(archive).count()
        )
        assertFalse(
            "the dialog must not render a preview itself any more",
            archive.contains("PreviewLine.of(")
        )
        assertTrue("the heading comes from the value", archive.contains("text = row.title"))
        assertTrue("and so does the line under it", archive.contains("text = row.meta"))
        assertTrue("and the preview", archive.contains("text = row.previewLine"))
        assertTrue("and the partial sentence", archive.contains("text = shortfall"))
    }

    @Test
    fun theArchiveReadsTheLibraryForTheRowSentences() {
        assertTrue(
            "each row's sentence must come from the library's own rule",
            archive.contains("TranscriptLibrary.shortfall(capture)")
        )
        assertTrue(
            "and be looked up by the path the row itself names",
            archive.contains("shortfalls[entry.transcriptFilePath]")
        )
    }
}
