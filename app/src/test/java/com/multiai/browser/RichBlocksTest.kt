package com.multiai.browser

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r281: rich blocks.
 *
 * The rule these tests protect: a block is a *classification* of the characters the page produced, and
 * rendering it writes those characters back unchanged. So there is no second renderer to drift from the
 * page - the only thing that can go wrong is a block being labelled `text` when it could have been
 * `table`, which is a loss of type, never a change of content.
 */
class RichBlocksTest {

    private val table = "| Brand | Sodium |\n| --- | --- |\n| Liquid IV | 500mg |\n| LMNT | 1000mg |"
    private val list = "- sodium\n- potassium\n- chloride"
    private val quote = "> the quoted line\n> and a second one"
    private val math = "$$\n\\int_0^1 x\\,dx = \\frac{1}{2}\n$$"

    private fun types(text: String) = TranscriptExtractor.classifyTextBlocks(text).map { it.type }
    private fun blocks(text: String) = TranscriptExtractor.classifyTextBlocks(text)

    @Test
    fun aTableBecomesOneTableBlockWithItsTextUnchanged() {
        val blocks = blocks(table)
        assertEquals(listOf("table"), blocks.map { it.type })
        assertEquals(table, blocks[0].content)
    }

    @Test
    fun aListBecomesOneListBlock() {
        assertEquals(listOf("list"), types(list))
    }

    @Test
    fun aNestedListStaysOneListBlock() {
        assertEquals(listOf("list"), types("- sodium\n  - chloride\n- potassium"))
    }

    @Test
    fun aQuoteBecomesOneQuoteBlock() {
        assertEquals(listOf("quote"), types(quote))
        assertEquals(quote, blocks(quote)[0].content)
    }

    @Test
    fun displayMathBecomesOneMathBlock() {
        assertEquals(listOf("math"), types(math))
        assertEquals(math, blocks(math)[0].content)
    }

    @Test
    fun aPipeLineWithNoSeparatorRowIsNotATable() {
        // A sentence that starts with a pipe is not a table; labelling it one would be a guess.
        assertEquals(listOf("text"), types("| this is just a line with a pipe\nand a second line"))
    }

    @Test
    fun plainProseStaysText() {
        assertEquals(listOf("text"), types("Here is the comparison, in words."))
    }

    @Test
    fun aMixedTurnKeepsEveryBlockInItsOrder() {
        val turn = "Here is the comparison:\n\n$table\n\n- first\n- second\n\n> quoted\n\n```kotlin\nval x = 1\n```"
        val segments = TranscriptExtractor.splitMarkdownIntoSegments(turn)
        assertEquals(
            listOf("text", "table", "list", "quote", "code"),
            segments.map { it.type }
        )
    }

    @Test
    fun renderingABlockWritesTheSameCharactersBack() {
        for (segment in listOf(
            TranscriptSegment("table", "", table),
            TranscriptSegment("list", "", list),
            TranscriptSegment("quote", "", quote),
            TranscriptSegment("math", "", math),
            TranscriptSegment("text", "", "plain prose")
        )) {
            val rendered = TranscriptExtractor.formatTurnBody(
                ExtractedMessage("assistant", listOf(segment))
            )
            assertTrue(
                "a ${segment.type} block must render back unchanged",
                rendered.contains(segment.content)
            )
        }
    }

    @Test
    fun onlyCodeGetsAFenceAdded() {
        for (segment in listOf(
            TranscriptSegment("table", "", table),
            TranscriptSegment("list", "", list),
            TranscriptSegment("quote", "", quote),
            TranscriptSegment("math", "", math)
        )) {
            val rendered = TranscriptExtractor.formatTurnBody(
                ExtractedMessage("assistant", listOf(segment))
            )
            assertFalse(
                "a ${segment.type} block must not be wrapped in a code fence",
                rendered.contains("```")
            )
        }
        val code = TranscriptExtractor.formatTurnBody(
            ExtractedMessage("assistant", listOf(TranscriptSegment("code", "kotlin", "val x = 1")))
        )
        assertTrue(code.contains("```kotlin"))
    }

    @Test
    fun aWholeTurnRoundTripsThroughTheRenderer() {
        val turn = "Intro paragraph.\n\n$table\n\n$quote\n\n$math\n\n```python\ndef ratio(na, k):\n    return na / k\n```\n\nClosing line."
        val segments = TranscriptExtractor.splitMarkdownIntoSegments(turn)
        val rendered = TranscriptExtractor.formatTurnBody(ExtractedMessage("assistant", segments))
        // Every block's own characters survive, in order.
        for (segment in segments) {
            assertTrue(
                "missing ${segment.type} block after rendering",
                rendered.contains(segment.content)
            )
        }
        assertEquals(
            listOf("text", "table", "quote", "math", "code", "text"),
            segments.map { it.type }
        )
    }

    @Test
    fun aBlankLineDoesNotEndATextBlock() {
        // The first cut split prose at a blank line, which changed a shape every consumer of a segment
        // already relied on: ExtractionDedupeTest expects one segment carrying the whole turn. Blocks are
        // a classification of the same characters, so prose stays one block however many paragraphs it has.
        assertEquals(listOf("text"), types("First paragraph.\n\nSecond paragraph."))
    }
}
