package com.multiai.browser

import com.multiai.browser.data.export.pdf.PdfBlockKind
import com.multiai.browser.data.export.pdf.PdfBlocks
import com.multiai.browser.data.export.pdf.PdfLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r346: what goes on a page of a saved conversation, and where a break may fall.
 *
 * The saved Markdown is the document; [PdfBlocks] turns it into blocks and [PdfLayout] places them. Both are
 * pure, so every rule below is a value rather than a look at a device. The break rule is MoveChat's
 * (`src/shared/pdf.ts:700-760`, commit aaa22af6, MIT): a block that fits on a fresh page moves to one instead
 * of being split, and a block too tall for any page is filled line by line with a panel per page segment.
 *
 * The geometry and the measure are fixed here on purpose: the measure is five points per character, so a
 * 160 pt content width holds exactly 32 characters and every expected count below is arithmetic, not a guess.
 */
class TranscriptPdfLayoutTest {

    private val geometry = PdfLayout.Geometry(
        pageWidthPt = 200f,
        pageHeightPt = 300f,
        marginPt = 20f,
        footerHeightPt = 20f,
        bodyLineGapPt = 12f,
        codeLineGapPt = 10f,
        blockGapPt = 6f,
        codePaddingPt = 4f,
        bodySizePt = 10f,
        codeSizePt = 9f
    )

    /** Five points per character: 160 pt of content holds 32 characters, and every count below follows. */
    private val measure: (String, PdfBlockKind) -> Float = { text, _ -> text.length * 5f }

    private fun layout(markdown: String) = PdfLayout.layout(PdfBlocks.fromMarkdown(markdown), geometry, measure)

    @Test
    fun theSavedFileHeaderBecomesTheTitleTheProviderAndTheDate() {
        // The shape TranscriptExtractor writes: an H1, then the header list. Both header lines are what the
        // round asks the page to carry - who wrote the conversation and when it was taken.
        val blocks = PdfBlocks.fromMarkdown(
            """
            # Comparing two caches

            - **Provider**: Gemini
            - **Extracted**: 2026-12-23T10:00:00+02:00
            """.trimIndent()
        )
        assertEquals(
            listOf(PdfBlockKind.TITLE, PdfBlockKind.META, PdfBlockKind.META),
            blocks.map { it.kind }
        )
        assertEquals("Comparing two caches", blocks[0].text)
        assertEquals("Provider: Gemini", blocks[1].text)
        assertEquals("Extracted: 2026-12-23T10:00:00+02:00", blocks[2].text)
    }

    @Test
    fun aFencedBlockIsOneCodeBlockWithItsLanguageAndItsBlankLines() {
        // A fence is the whole point: what is inside it is code, blank lines included, and nothing inside it
        // may be read as Markdown - not the `#` and not the `-`.
        val blocks = PdfBlocks.fromMarkdown(
            """
            ### Turn 2

            **Assistant**

            ```kotlin
            val x = 1

            # not a heading
            ```
            """.trimIndent()
        )
        assertEquals(
            listOf(PdfBlockKind.HEADING, PdfBlockKind.ROLE, PdfBlockKind.CODE),
            blocks.map { it.kind }
        )
        assertEquals("Turn 2", blocks[0].text)
        assertEquals("Assistant", blocks[1].text)
        assertEquals("kotlin", blocks[2].language)
        assertEquals("val x = 1\n\n# not a heading", blocks[2].text)
    }

    @Test
    fun aCodeBlockThatFitsOnAPageMovesToTheNextPageInsteadOfSplitting() {
        // 102 four-letter words, six to a line at this measure, is exactly 17 lines of prose. The heading takes
        // the first baseline at 20, the prose runs 35 to 227, and y ends at 242. The five-line code block is
        // 5*10 + 2*4 = 58 pt, which fits a page (240 pt of body) but not the 18 pt left, so it moves whole to
        // page 2 instead of being cut after the first line.
        val prose = List(102) { "aaaa" }.joinToString(" ")
        val markdown = "### Turn 1\n\n$prose\n\n```kotlin\nl1\nl2\nl3\nl4\nl5\n```"
        val layout = layout(markdown)

        assertEquals(2, layout.pages.size)
        assertTrue(
            "page 1 holds the prose and no code at all",
            layout.pages[0].lines.none { it.kind == PdfBlockKind.CODE }
        )
        assertEquals(5, layout.pages[1].lines.count { it.kind == PdfBlockKind.CODE })
        assertEquals(
            listOf("l1", "l2", "l3", "l4", "l5"),
            layout.pages[1].lines.filter { it.kind == PdfBlockKind.CODE }.map { it.text }
        )
    }

    @Test
    fun aCodeBlockTallerThanAPageSplitsAndKeepsAPanelOnEachPage() {
        // 40 lines at 10 pt is 400 pt of code against 240 pt of body, so no page can hold it: it fills page 1
        // with 24 lines (20, 30, ... 250; the 25th baseline would be 260, where the footer starts) and puts
        // the other 16 on page 2, each page keeping its own panel.
        val code = (1..40).joinToString("\n") { "l$it" }
        val layout = layout("```kotlin\n$code\n```")

        assertEquals(2, layout.pages.size)
        assertEquals(24, layout.pages[0].lines.count { it.kind == PdfBlockKind.CODE })
        assertEquals(16, layout.pages[1].lines.count { it.kind == PdfBlockKind.CODE })
        assertEquals(1, layout.pages[0].panels.size)
        assertEquals(1, layout.pages[1].panels.size)
        assertEquals(
            "every code line is placed exactly once",
            (1..40).map { "l$it" },
            layout.pages.flatMap { page -> page.lines.map { it.text } }
        )
    }

    @Test
    fun everyPageIsNumberedAndTheFooterNamesTheTotal() {
        val code = (1..40).joinToString("\n") { "l$it" }
        val layout = layout("```kotlin\n$code\n```")
        assertEquals(listOf("Page 1 of 2", "Page 2 of 2"), layout.pages.map { it.footer })
        assertEquals(listOf(1, 2), layout.pages.map { it.number })
    }

    @Test
    fun noLineIsEverPlacedWhereTheFooterGoes() {
        // The footer is reserved in the geometry rather than drawn into the margin afterwards, so this holds
        // for every page of a document that split, which is where an off-by-one would show.
        val code = (1..40).joinToString("\n") { "l$it" }
        val layout = layout("```kotlin\n$code\n```")
        for (page in layout.pages) {
            for (line in page.lines) {
                assertTrue(
                    "page " + page.number + " put a line at " + line.baselinePt + " pt",
                    line.baselinePt <= geometry.bodyBottomPt
                )
            }
            for (panel in page.panels) {
                assertTrue("a panel starts on the page", panel.topPt >= 0f)
                assertTrue(
                    "a panel ends above the footer",
                    panel.bottomPt <= geometry.bodyBottomPt
                )
            }
        }
    }

    @Test
    fun aCodePanelIsClosedOnEveryPageItTouches() {
        // A panel that never closed would be drawn to the bottom of the page and past it; the renderer paints
        // what the layout returns, so the layout has to return a panel per page segment and nothing else.
        val code = (1..40).joinToString("\n") { "l$it" }
        val layout = layout("```kotlin\n$code\n```")
        val panels = layout.pages.flatMap { it.panels }
        assertEquals(2, panels.size)
        assertTrue("the first panel sits above its first line", panels[0].topPt < 20f + geometry.codeLineGapPt)
        assertTrue("and closes before the footer", panels[0].bottomPt < geometry.bodyBottomPt)
    }
}
