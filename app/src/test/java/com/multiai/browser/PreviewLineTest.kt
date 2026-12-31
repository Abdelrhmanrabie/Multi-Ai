package com.multiai.browser

import com.multiai.browser.data.export.PreviewLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r303: the list row's preview line.
 *
 * Three rules: the row shows the same reading the document does, the budget holds after rendering, and an
 * unsupported construct stays TeX without a reason line - a row has no room for one.
 */
class PreviewLineTest {

    @Test
    fun inlineMathIsRenderedWithTheSameConverterAsTheDocument() {
        assertEquals(
            "so x² is the square of it",
            PreviewLine.of("so \$x^2\$ is the square of it")
        )
        assertEquals("α is the first letter", PreviewLine.of("\$\\alpha\$ is the first letter"))
    }

    @Test
    fun displayMathIsRenderedToo() {
        assertEquals("it is (a)/(b) exactly", PreviewLine.of("it is \$\$\\frac{a}{b}\$\$ exactly"))
    }

    @Test
    fun theBudgetHoldsAfterRendering() {
        // Rendering lengthens this: \frac{a}{b} is 10 characters, (a)/(b) is 7 - and a long inline
        // expression grows more. Whatever happens, the line must not exceed the budget.
        val text = (1..40).joinToString(" ") { "word\$\\alpha_{$it}\$" }
        val line = PreviewLine.of(text)
        assertTrue("the row budget must hold: ${line.length} > ${PreviewLine.LIMIT}", line.length <= PreviewLine.LIMIT)
        assertTrue("a cut must say so", line.endsWith("..."))
    }

    @Test
    fun aCutLandsOnAWordBoundaryRatherThanMidSymbol() {
        val text = (1..80).joinToString(" ") { "word$it" }
        val line = PreviewLine.of(text)
        assertTrue(line.length <= PreviewLine.LIMIT)
        assertTrue(line.endsWith("..."))
        assertFalse("a cut must not leave half a word", line.removeSuffix("...").endsWith("wor"))
    }

    @Test
    fun aShortPreviewIsLeftWhole() {
        assertEquals("a short answer", PreviewLine.of("a short answer"))
    }

    @Test
    fun pricesAndShellVariablesAreNotMath() {
        assertEquals("it costs \$5, not \$10", PreviewLine.of("it costs \$5, not \$10"))
        assertEquals("echo \$HOME", PreviewLine.of("echo \$HOME"))
    }

    @Test
    fun anUnsupportedConstructStaysTexAndPrintsNoReasonLine() {
        val line = PreviewLine.of("here: \$\\foobar{x}\$ and the rest")
        assertTrue("the TeX stays visible", line.contains("\\foobar{x}"))
        assertFalse("a row has no room for a reason", line.contains("not converted"))
        assertFalse(line.contains("unknown-command"))
    }

    @Test
    fun newlinesBecomeSpacesBecauseARowIsOneLine() {
        assertEquals("line one line two", PreviewLine.of("line one\nline two"))
    }

    @Test
    fun anEmptyPreviewStaysEmpty() {
        assertEquals("", PreviewLine.of(""))
        assertEquals("", PreviewLine.of("   \n  "))
    }

    @Test
    fun aTinyBudgetStillReturnsSomethingReadableRatherThanThrowing() {
        val line = PreviewLine.of("some long text that will not fit", limit = 3)
        assertEquals("...", line)
    }

    // ── r304: the capture header ─────────────────────────────────────────────────────────────────────

    /**
     * r307: the header comes out of the real writer, not out of this file.
     *
     * The r304 tests built their own copy of the header from the shape of `formatTranscriptHeader`. That
     * made them unable to fail: change the writer's grammar and the strip stops working while the tests keep
     * passing on the copy. `formatTranscriptHeader` is a pure function - no Android, no WebView, no clock
     * beyond the timestamp it is handed - so a JVM test can call it directly, and this is that call.
     */
    private fun header(
        reachedHistoryBoundary: Boolean = true,
        dataLayerSource: String? = "gemini batchexecute hNvQHb"
    ): String = com.multiai.browser.scraper.TranscriptExtractor.formatTranscriptHeader(
        providerLabel = "Gemini",
        sourceUrl = "https://gemini.google.com/app/c_abc",
        pageTitle = "Comparing sodium in electrolyte mixes",
        messageCount = 4,
        timestampMs = 1764004484000L,
        reachedHistoryBoundary = reachedHistoryBoundary,
        extractionTier = "page_data",
        dataLayerSource = dataLayerSource
    )

    /** The `header` name is used by the tests below as a value; this keeps them reading the same. */
    private val headerText: String get() = header()

    @Test
    fun aCaptureHeaderIsStrippedAndTheFirstTurnShows() {
        val preview = PreviewLine.of(headerText + "**User**\n\nwhich mix has less sodium?\n")
        assertEquals("**User** which mix has less sodium?", preview)
        assertFalse("the title must not be the row's content", preview.contains("# Comparing"))
    }

    @Test
    fun aHeaderCarryingTheBoundaryNoteIsStrippedToo() {
        val withNote = headerText.replaceFirst(
            "---",
            "> **Note:** You've reached the start of this conversation.\n\n---"
        )
        val preview = PreviewLine.of(withNote + "**Assistant**\n\nthe LMNT one.\n")
        assertEquals("**Assistant** the LMNT one.", preview)
    }

    @Test
    fun aPlainConversationPreviewKeepsEveryCharacter() {
        val plain = "which mix has less sodium? the LMNT one, at 1000mg."
        assertEquals(plain, PreviewLine.of(plain))
    }

    @Test
    fun aConversationThatMerelyStartsWithAHeadingIsNotTreatedAsAHeader() {
        val text = "# My notes on sodium\n\nthe LMNT one has 1000mg per stick."
        assertEquals("# My notes on sodium the LMNT one has 1000mg per stick.", PreviewLine.of(text))
    }

    @Test
    fun aHeaderWithNothingAfterItSaysSoRatherThanShowingAnEmptyRow() {
        assertEquals(PreviewLine.HEADER_ONLY, PreviewLine.of(headerText))
        assertTrue(PreviewLine.HEADER_ONLY.contains("header"))
    }

    @Test
    fun aHeaderTruncatedByTheStoredLimitIsStillStripped() {
        // The store keeps ~500 characters, so a long header can end mid-line with no separator at all.
        val full = headerText
        val truncated = full.substring(0, full.indexOf("- **Messages**"))
        val preview = PreviewLine.of(truncated + "which mix has less sodium?")
        assertEquals("which mix has less sodium?", preview)
    }

    @Test
    fun theHeaderIsStrippedAndTheMathInTheFirstTurnIsStillRendered() {
        val preview = PreviewLine.of(headerText + "**User**\n\nthe ratio is $\\frac{1}{2}$ of it")
        assertTrue(preview.contains("(1)/(2)"))
        assertFalse(preview.contains("# Comparing"))
    }

    @Test
    fun theBudgetIsUnchangedByThisRound() {
        assertEquals("r304 must not move the number", 140, PreviewLine.LIMIT)
        val long = headerText + (1..60).joinToString(" ") { "word$it" }
        assertTrue(PreviewLine.of(long).length <= PreviewLine.LIMIT)
    }

    @Test
    fun theHeaderIsStillInTheDocumentSoNothingWasLost() {
        // Requirement 2: the strip is a display cut. The document keeps the header the preview drops.
        val facts = com.multiai.browser.data.export.ConversationDocumentFacts(
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Comparing sodium in electrolyte mixes",
            sourceUrl = "https://gemini.google.com/app/c_abc",
            savedAtMs = 1764004484000L,
            messageCount = 2,
            codeBlockCount = 0,
            extractionTier = "page_data",
            dataLayerSource = "gemini batchexecute hNvQHb",
            selectorTier = null,
            selectorVersion = null,
            healedSelector = null,
            streamedTurnCount = 0,
            completeness = com.multiai.browser.data.export.Completeness.complete("every turn was captured"),
            messages = listOf(
                com.multiai.browser.scraper.ExtractedMessage(
                    "user",
                    listOf(com.multiai.browser.scraper.TranscriptSegment("text", "", "which mix has less sodium?"))
                ),
                com.multiai.browser.scraper.ExtractedMessage(
                    "assistant",
                    listOf(com.multiai.browser.scraper.TranscriptSegment("text", "", "the LMNT one."))
                )
            )
        )
        val document = com.multiai.browser.data.export.ConversationDocument.build(facts)
        assertTrue(document.contains("# Comparing sodium in electrolyte mixes"))
        assertTrue(document.contains("which mix has less sodium?"))
    }

    // ── r307: the tests are tied to the writer ───────────────────────────────────────────────────────

    /**
     * The coupling, both ways. If the strip is removed this fails on the first assertion; if the writer
     * changes its grammar this fails on the second, telling the next person that the strip's signature needs
     * updating with it - which is the whole point of building the header instead of copying it.
     */
    @Test
    fun aHeaderFromTheRealWriterIsStrippedAndTheWriterStillWritesTheSignatureTheStripLooksFor() {
        val generated = header()
        // The writer's own output must still look like a capture header to the strip.
        assertTrue("the header must start with a # heading", generated.lines().first().startsWith("# "))
        assertTrue(
            "the strip looks for the Provider field or the closing note; the writer must still write one",
            generated.contains("- **Provider**:") || generated.contains("> **Note:**")
        )
        val preview = PreviewLine.of(generated + "**User**\n\nwhich mix has less sodium?\n")
        assertEquals("**User** which mix has less sodium?", preview)
        assertFalse("no header line may survive into the row", preview.contains("# Comparing"))
        assertFalse(preview.contains("- **Provider**"))
    }

    @Test
    fun everyVariantTheWriterCanProduceIsStripped() {
        val variants = listOf(
            header(reachedHistoryBoundary = false),
            header(dataLayerSource = null),
            header(reachedHistoryBoundary = false, dataLayerSource = null)
        )
        for (variant in variants) {
            val preview = PreviewLine.of(variant + "**User**\n\nthe first thing said\n")
            assertEquals("**User** the first thing said", preview)
        }
    }
}
