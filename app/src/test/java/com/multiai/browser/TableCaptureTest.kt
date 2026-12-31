package com.multiai.browser

import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r296: a table captured from a page keeps its type.
 *
 * The classifier's rule is not touched by this round: a run of `|` lines is a table only when a separator
 * row is under it. What changed is the page script's flattening path, which now writes a real `<table>`
 * element as exactly that shape. So these tests are about the shape the script emits and about the
 * classifier reading it - and about everything that was already correct staying correct.
 */
class TableCaptureTest {

    private fun types(text: String) = TranscriptExtractor.classifyTextBlocks(text).map { it.type }
    private fun blocks(text: String) = TranscriptExtractor.classifyTextBlocks(text)

    private val profile = ScraperProfile(
        providerId = "gemini",
        displayName = "Gemini",
        hostPatterns = listOf("gemini.google.com"),
        messageTurnSelector = "message-content",
        userMessageSelector = "user-query",
        assistantMessageSelector = "model-response",
        codeBlockSelector = "pre code",
        stripSelectors = emptyList(),
        fileInputSelector = "input[type='file']"
    )

    // ── the shape the script emits ───────────────────────────────────────────────────────────────────

    @Test
    fun aHeaderRowSeparatorAndBodyRowsAreOneTable() {
        val emitted = "| Model | Context |\n| --- | --- |\n| one | 128k |\n| two | 200k |"
        val segment = blocks(emitted).single()
        assertEquals("table", segment.type)
        assertEquals(emitted, segment.content)
    }

    @Test
    fun aTableWithNoHeaderRowIsStillATableAndItsFirstDataRowIsNotPromoted() {
        // The script emits an empty header row when no `th` is present, so the first data row stays data.
        val emitted = "|  |  |\n| --- | --- |\n| one | 128k |"
        assertEquals(listOf("table"), types(emitted))
        val content = blocks(emitted).single().content
        assertTrue("the header line must be empty rather than a data row", content.startsWith("|  |  |"))
        assertTrue(content.contains("| one | 128k |"))
    }

    @Test
    fun aCellHoldingAPipeIsEscapedSoTheRowKeepsItsColumns() {
        val emitted = "| Symbol | Meaning |\n| --- | --- |\n| a \\| b | either |"
        val segment = blocks(emitted).single()
        assertEquals("table", segment.type)
        assertTrue(segment.content.contains("a \\| b"))
    }

    @Test
    fun aTableInsideAListItemStaysPartOfTheListAndSaysSo() {
        // Documented outcome, not an accident: the list branch wins, because the item starts with a marker.
        // The table's cells are still in the text - they are just part of the list item, not a table block.
        val text = "- steps:\n  | a | b |\n  | --- | --- |"
        val segment = blocks(text).single()
        assertEquals("list", segment.type)
        assertTrue(segment.content.contains("| a | b |"))
    }

    @Test
    fun aMergedCellTableIsEmittedAsTextRatherThanAsAWrongTable() {
        // The script returns '' for a table with colspan/rowspan, so the caller writes its text instead and
        // the classifier sees prose. This pins the classifier half of that decision: cell text with no pipes
        // is text, and nothing invents a grid for it.
        assertEquals(listOf("text"), types("Region north south total"))
    }

    // ── what must not change ─────────────────────────────────────────────────────────────────────────

    @Test
    fun aMixedTurnKeepsEveryBlockTypeAndItsText() {
        val text = buildString {
            appendLine("Para one.")
            appendLine()
            appendLine("- item a")
            appendLine("- item b")
            appendLine()
            appendLine("```kotlin")
            appendLine("val x = 1")
            appendLine("```")
            appendLine()
            appendLine("> quoted line")
            appendLine()
            appendLine("$$")
            appendLine("a^2 + b^2")
            appendLine("$$")
            appendLine()
            append("Inline \$x\$ stays text.")
        }
        // splitMarkdownIntoSegments is what production runs: fences are taken out first, then each text run
        // is classified. Using it here pins the whole pipeline, not only the classifier.
        val parsed = TranscriptExtractor.splitMarkdownIntoSegments(text)
        assertEquals(listOf("text", "list", "code", "quote", "math", "text"), parsed.map { it.type })
        assertEquals("Para one.", parsed[0].content)
        assertEquals("- item a\n- item b", parsed[1].content)
        assertEquals("val x = 1", parsed[2].content)
        assertEquals("kotlin", parsed[2].language)
        assertEquals("> quoted line", parsed[3].content)
        // A block is the source text unchanged, so the math block keeps its $$ fences - the same rule
        // RichBlocksTest pins for every other block type.
        assertEquals("$$\na^2 + b^2\n$$", parsed[4].content)
        assertEquals("Inline \$x\$ stays text.", parsed[5].content)
    }

    // ── the script ───────────────────────────────────────────────────────────────────────────────────

    @Test
    fun theFlatteningPathWritesTablesAsPipeLinesAndTheRichPathIsUntouched() {
        val script = TranscriptExtractor.buildExtractionScript(profile)
        assertTrue("the serializer must be in the page script", script.contains("function serializeTableToPipes("))
        assertTrue("the flattening path must use it", script.contains("function flattenWithTables("))
        assertTrue(
            "the Gemini fallback must stop flattening a table to its cells",
            script.contains("var assistantText = flattenWithTables(assistantNodes[i]);")
        )
        assertTrue(
            "the rich walker keeps its own table handling",
            script.contains("function walkTable(tableEl)")
        )
        assertTrue(
            "a merged cell must not be forced into a grid",
            script.contains("if (colspan > 1 || rowspan > 1) return '';")
        )
    }
}
