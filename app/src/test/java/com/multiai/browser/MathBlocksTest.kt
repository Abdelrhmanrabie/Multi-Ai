package com.multiai.browser

import com.multiai.browser.data.export.Completeness
import com.multiai.browser.data.export.ConversationDocument
import com.multiai.browser.data.export.ConversationDocumentFacts
import com.multiai.browser.data.export.ConversationOutlineBuilder
import com.multiai.browser.data.export.OutlineEntry
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r283: math.
 *
 * What the page actually delivers is decided by the extraction script, which writes display math as
 * `$$\ntex\n$$` and inline math as `$tex$` (TranscriptExtractor, the KaTeX branch of the turn walker).
 * These tests are written against those two forms and nothing else, and one of them pins the decision
 * that `\[ ... \]` / `\( ... \)` are *not* treated as math here, because this app never produces them.
 */
class MathBlocksTest {

    private fun types(text: String) = TranscriptExtractor.classifyTextBlocks(text).map { it.type }

    @Test
    fun aClosedDisplayBlockIsOneMathBlock() {
        val text = "$$\n\\int_0^1 x\\,dx = \\frac{1}{2}\n$$"
        val blocks = TranscriptExtractor.classifyTextBlocks(text)
        assertEquals(listOf("math"), blocks.map { it.type })
        assertEquals(text, blocks[0].content)
    }

    @Test
    fun theFormTheExtractionScriptEmitsIsClassifiedAsOneMathBlock() {
        // Exactly what the turn walker appends for a .katex-display node: blank lines around the fence.
        val text = "Before the equation.\n\n$$\nE = mc^2\n$$\n\nAfter the equation."
        val blocks = TranscriptExtractor.classifyTextBlocks(text)
        assertEquals(listOf("text", "math", "text"), blocks.map { it.type })
        assertEquals("$$\nE = mc^2\n$$", blocks[1].content)
    }

    @Test
    fun anUnclosedOpeningFenceDoesNotSwallowTheRestOfTheTurn() {
        // A line that opens with `$$` and never closes used to make every following line math. Nothing is
        // math now, and the prose after it is still prose.
        val text = "$$ x = 1\nand here is the explanation.\nA second paragraph that must stay prose."
        val blocks = TranscriptExtractor.classifyTextBlocks(text)
        assertFalse(blocks.any { it.type == "math" })
        val all = blocks.joinToString("\n") { it.content }
        assertTrue(all.contains("here is the explanation"))
        assertTrue(all.contains("must stay prose"))
    }

    @Test
    fun inlineMathStaysInsideTheProseItBelongsTo() {
        // The walker writes inline math as $tex$; splitting a sentence to make it its own block would
        // break the turn into fragments, which is the one thing a block splitter must not do.
        val text = "When \$x > 0\$ the series converges, and that is the whole argument."
        assertEquals(listOf("text"), types(text))
    }

    @Test
    fun mathInsideACodeBlockStaysCode() {
        val segments = TranscriptExtractor.splitMarkdownIntoSegments("```latex\n$$\nx = 1\n$$\n```")
        assertEquals(listOf("code"), segments.map { it.type })
        assertEquals("latex", segments[0].language)
    }

    @Test
    fun theOtherLatexDelimitersAreDeliberatelyNotMath() {
        // \[ ... \] and \( ... \) are the forms another exporter's own renderer expects (chatgpt-exporter
        // configures KaTeX auto-render with exactly those two). This app's converter never emits them, so
        // treating them as math would be code no capture can reach. If a future converter does emit them,
        // this test is the one to change, and this comment says why.
        assertFalse(types("\\[\nx = 1\n\\]").contains("math"))
        assertFalse(types("The value \\(x\\) is small.").contains("math"))
    }

    @Test
    fun aMathBlockIsWrittenBackUnchangedInTheTranscript() {
        val math = TranscriptSegment("math", "", "$$\nE = mc^2\n$$")
        val rendered = TranscriptExtractor.formatTurnBody(ExtractedMessage("assistant", listOf(math)))
        assertTrue(rendered.contains("$$\nE = mc^2\n$$"))
        assertFalse("a math block must not be fenced again", rendered.contains("```"))
    }

    @Test
    fun theDocumentCountsItsMathBlocks() {
        val messages = listOf(
            ExtractedMessage("user", listOf(TranscriptSegment("text", "", "explain the integral"))),
            ExtractedMessage(
                "assistant",
                listOf(
                    TranscriptSegment("text", "", "Here it is:"),
                    TranscriptSegment("math", "", "$$\n\\int x\\,dx\n$$"),
                    TranscriptSegment("math", "", "$$\n\\int y\\,dy\n$$")
                )
            )
        )
        val facts = ConversationDocumentFacts(
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Integrals",
            sourceUrl = "https://gemini.google.com/app/c_abc",
            savedAtMs = 1764004484000L,
            messageCount = messages.size,
            codeBlockCount = 0,
            extractionTier = "page_data",
            dataLayerSource = "gemini batchexecute hNvQHb",
            selectorTier = null,
            selectorVersion = null,
            healedSelector = null,
            streamedTurnCount = 0,
            completeness = Completeness.complete("every turn the page showed was captured"),
            messages = messages
        )
        val document = ConversationDocument.build(facts)
        val front = document.lines()
            .drop(1)
            .takeWhile { it != "---" }
            .filter { it.startsWith("math_blocks: ") }
        assertEquals(listOf("math_blocks: 2"), front)
        assertTrue(document.contains("$$\n\\int x\\,dx\n$$"))
    }

    @Test
    fun theOutlineLabelsAMathBlockAsMath() {
        val messages = listOf(
            ExtractedMessage("assistant", listOf(TranscriptSegment("math", "", "$$\nE = mc^2\n$$")))
        )
        val outline = ConversationOutlineBuilder.build(
            messages,
            Completeness.complete("every turn the page showed was captured")
        )
        assertEquals(listOf(OutlineEntry.Kind.MATH), outline.entries.map { it.kind })
        assertEquals("$$", outline.entries.single().label)
        assertTrue(outline.summaryLine().contains("1 math"))
    }
}
