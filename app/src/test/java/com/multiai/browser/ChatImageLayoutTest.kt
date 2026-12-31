package com.multiai.browser

import com.multiai.browser.data.export.ChatImageLayout
import com.multiai.browser.data.export.ChatImageStyle
import com.multiai.browser.data.export.Completeness
import com.multiai.browser.data.export.ConversationDocumentFacts
import com.multiai.browser.data.export.RowKind
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r284: the geometry of "chat as image".
 *
 * There is no device here, so the pixels cannot be checked. What is checked is everything the renderer is
 * told: the rows, their wrapping, their baselines, the page breaks, the page count, and the two promises -
 * the verdict is on every page, and nothing is dropped without a page saying so.
 */
class ChatImageLayoutTest {

    private val complete = Completeness.complete("every turn the page showed was captured")
    private val style = ChatImageStyle()

    private fun user(text: String) = ExtractedMessage("user", listOf(TranscriptSegment("text", "", text)))
    private fun assistant(vararg segments: TranscriptSegment) = ExtractedMessage("assistant", segments.toList())

    private fun facts(
        messages: List<ExtractedMessage>,
        completeness: Completeness = complete,
        title: String = "Salary question",
        attachments: com.multiai.browser.data.export.AttachmentLog =
            com.multiai.browser.data.export.AttachmentLog.NOT_RECORDED
    ) = ConversationDocumentFacts(
        providerId = "gemini",
        providerLabel = "Gemini",
        title = title,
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
        completeness = completeness,
        messages = messages,
        attachments = attachments
    )

    @Test
    fun thePageIsTheWidthTheStyleSaysAndEveryRowSitsInsideIt() {
        val image = ChatImageLayout.layout(facts(listOf(user("hello"), assistant(TranscriptSegment("text", "", "hi")))))
        for (page in image.pages) {
            assertEquals(style.pageWidthPx, page.widthPx)
            assertEquals(style.maxPageHeightPx, page.heightPx)
            for (row in page.rows) {
                assertTrue("row starts inside the margin", row.xPx >= style.marginPx)
                assertTrue("row baseline is above the page bottom", row.baselinePx < page.heightPx)
                assertTrue("row is below the header rule", row.baselinePx > style.headerHeightPx - style.bodyLineHeightPx)
            }
        }
    }

    @Test
    fun everyPageCarriesTheCompletenessVerdict() {
        val partial = Completeness.partial("the capture stopped at the scroll ceiling, so the oldest turns may be missing")
        val long = (1..40).map { user("question $it with enough words to take a line of its own in the image") }
        val image = ChatImageLayout.layout(facts(long, partial), style)
        assertTrue("this conversation must span pages", image.pages.size > 1)
        for (page in image.pages) {
            val verdict = page.verdictText()
            assertTrue("every page states the verdict", verdict != null && verdict.contains("partial"))
            assertTrue(page.footerText()!!.contains("partial"))
        }
    }

    @Test
    fun everyPageSaysWhichPageItIs() {
        val long = (1..40).map { user("question $it with enough words to take a line of its own in the image") }
        val image = ChatImageLayout.layout(facts(long), style)
        val total = image.pages.size
        image.pages.forEachIndexed { index, page ->
            assertTrue(page.footerText()!!.startsWith("Page ${index + 1} of $total"))
        }
    }

    @Test
    fun aParagraphIsWrappedToTheCharacterBudgetAndNoWider() {
        val budget = style.bodyCharsPerLine()
        val text = (1..60).joinToString(" ") { "word$it" }
        val lines = ChatImageLayout.wrap(text, budget)
        assertTrue("it must wrap", lines.size > 1)
        lines.forEach { line -> assertTrue("line wider than the budget: $line", line.length <= budget) }
        assertEquals(text, lines.joinToString(" "))
    }

    @Test
    fun aWordLongerThanTheLineIsBrokenRatherThanAllowedToRunOff() {
        val budget = style.bodyCharsPerLine()
        val lines = ChatImageLayout.wrap("x".repeat(budget * 2 + 5), budget)
        assertTrue(lines.size >= 3)
        lines.forEach { assertTrue(it.length <= budget) }
        assertEquals(budget * 2 + 5, lines.joinToString("").length)
    }

    @Test
    fun aTurnStartsWithItsRoleRowAndThenItsText() {
        val image = ChatImageLayout.layout(facts(listOf(user("hello"))))
        val rows = image.pages.first().rows
        val roleAt = rows.indexOfFirst { it.kind == RowKind.ROLE }
        val textAt = rows.indexOfFirst { it.kind == RowKind.TEXT }
        assertTrue(roleAt >= 0 && textAt > roleAt)
        assertTrue(rows[roleAt].text.contains("Turn 1"))
        assertTrue(rows[roleAt].text.contains("You"))
    }

    @Test
    fun aCodeBlockIsDrawnAsCodeRows() {
        val image = ChatImageLayout.layout(
            facts(listOf(assistant(TranscriptSegment("code", "kotlin", "val paid = true\nval taxed = false"))))
        )
        val codeRows = image.pages.first().rows.filter { it.kind == RowKind.CODE }
        assertEquals(2, codeRows.size)
        assertEquals("val paid = true", codeRows[0].text)
    }

    @Test
    fun aConversationThatDoesNotFitStopsAndSaysHowMuchIsMissing() {
        val many = (1..200).map { user("question $it with enough words to fill a line or two of the image body") }
        // How much fits on a page depends on the assumed glyph advance, so the limit is pinned rather than
        // hoped for: 200 turns happened to fit inside the default ten pages.
        val small = style.copy(maxPages = 2)
        val image = ChatImageLayout.layout(facts(many), small)
        assertTrue("it must be cut at the page limit", image.truncated)
        assertEquals(small.maxPages, image.pages.size)
        assertTrue(image.turnsRendered < image.turnsTotal)
        val last = image.pages.last()
        val notice = last.rows.filter { it.kind == RowKind.TRUNCATED }.joinToString(" ") { it.text }
        assertTrue("the last page must say how many turns are shown", notice.contains("${image.turnsRendered} of ${image.turnsTotal}"))
        assertTrue("it must say where the rest is", notice.contains("document"))
        assertFalse("and it must not claim completeness for the image", notice.isBlank())
    }

    @Test
    fun anEmptyConversationStillProducesOneHonestPage() {
        val image = ChatImageLayout.layout(facts(emptyList(), Completeness.unknown("no messages were recorded")))
        assertEquals(1, image.pages.size)
        assertEquals(0, image.turnsRendered)
        assertTrue(image.pages.first().verdictText()!!.contains("unknown"))
    }

    @Test
    fun arabicTextIsWrappedByCharactersAndKeptExactly() {
        val arabic = "هذه محادثة عن الراتب والتحويل البنكي وكيف يتم إرسال المال إلى حساب في بلد آخر"
        val lines = ChatImageLayout.wrap(arabic, style.bodyCharsPerLine())
        assertEquals(arabic, lines.joinToString(" "))
        lines.forEach { assertTrue(it.length <= style.bodyCharsPerLine()) }
    }

    @Test
    fun theSameConversationAlwaysProducesTheSameGeometry() {
        val messages = listOf(user("hello there"), assistant(TranscriptSegment("text", "", "hi")))
        val first = ChatImageLayout.layout(facts(messages), style)
        val second = ChatImageLayout.layout(facts(messages), style)
        assertEquals(first.pages.size, second.pages.size)
        first.pages.zip(second.pages).forEach { (a, b) ->
            assertEquals(a.rows.map { it.text to it.baselinePx }, b.rows.map { it.text to it.baselinePx })
        }
    }

    @Test
    fun theCharacterBudgetFollowsTheWidthAndTheAdvance() {
        val narrow = ChatImageStyle(pageWidthPx = 720, marginPx = 40, glyphAdvancePx = 16f)
        val wide = ChatImageStyle(pageWidthPx = 1440, marginPx = 40, glyphAdvancePx = 16f)
        assertTrue(wide.bodyCharsPerLine() > narrow.bodyCharsPerLine())
        assertEquals((wide.contentWidthPx / 16f).toInt(), wide.bodyCharsPerLine())
        assertTrue("code fits more characters than body at the same width", wide.codeCharsPerLine() > wide.bodyCharsPerLine())
    }

    // ── r305: math and attachments in the picture ────────────────────────────────────────────────────

    private fun rowTexts(facts: ConversationDocumentFacts): List<String> =
        ChatImageLayout.layout(facts, style).pages.flatMap { page -> page.rows.map { it.text } }

    @Test
    fun mathIsDrawnRenderedAndTheTexIsNotInTheImage() {
        val texts = rowTexts(
            facts(
                listOf(
                    user("what is the ratio?"),
                    assistant(
                        TranscriptSegment("text", "", "It is $\\frac{1}{2}$ of the total."),
                        TranscriptSegment("math", "", "\\frac{a}{b}")
                    )
                )
            )
        )
        assertTrue("the display math must be drawn rendered", texts.any { it.contains("(a)/(b)") })
        assertTrue("the inline math must be drawn rendered", texts.any { it.contains("(1)/(2)") })
        assertFalse("the TeX must not survive in the picture", texts.any { it.contains("\\frac") })
    }

    @Test
    fun anUnsupportedConstructKeepsItsTexInTheImage() {
        val texts = rowTexts(
            facts(listOf(user("q"), assistant(TranscriptSegment("math", "", "\\foobar{x}"))))
        )
        assertTrue("there is no room for a reason line, so the TeX stays", texts.any { it.contains("\\foobar{x}") })
        assertFalse(texts.any { it.contains("not converted") })
    }

    @Test
    fun aFileThatLandedIsDrawnUnderItsTurn() {
        val log = com.multiai.browser.data.export.AttachmentLog.of(
            listOf(
                com.multiai.browser.data.export.AttachmentRecord.landed(
                    "brief.md", "paste", "Gemini", 1764004484000L, turn = 2
                )
            )
        )
        val texts = rowTexts(facts(listOf(user("q"), assistant(TranscriptSegment("text", "", "a"))), attachments = log))
        assertTrue(texts.any { it.contains("Attachment: brief.md") && it.contains("attached") })
    }

    @Test
    fun aFileThatDidNotLandSaysSoInTheImage() {
        val log = com.multiai.browser.data.export.AttachmentLog.of(
            listOf(
                com.multiai.browser.data.export.AttachmentRecord.didNotLand(
                    "brief.md", "drop", "Gemini", 1764004484000L, turn = 2
                )
            )
        )
        val texts = rowTexts(facts(listOf(user("q"), assistant(TranscriptSegment("text", "", "a"))), attachments = log))
        assertTrue(texts.any { it.contains("did not land") })
        assertFalse("a failed attachment must not be drawn as a success", texts.any { it.contains("attached, confirmed") })
    }

    @Test
    fun aConversationWithNoRecordDrawsNoAttachmentLineAndClaimsNothing() {
        val texts = rowTexts(facts(listOf(user("q"), assistant(TranscriptSegment("text", "", "a")))))
        assertFalse(texts.any { it.startsWith("Attachment:") })
        assertFalse("the image must not claim there were no files", texts.any { it.contains("no file was attached") })
    }
}
