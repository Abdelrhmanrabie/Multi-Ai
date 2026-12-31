package com.multiai.browser

import com.multiai.browser.data.export.Completeness
import com.multiai.browser.data.export.ConversationDocument
import com.multiai.browser.data.export.ConversationDocumentFacts
import com.multiai.browser.data.export.ConversationOutline
import com.multiai.browser.data.export.ConversationOutlineBuilder
import com.multiai.browser.data.export.OutlineEntry
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r282: the outline.
 *
 * Every entry has to come from something in the transcript. The tests below check that a shape appears
 * where the content is, that nothing is invented where it is not, and that a partial transcript says so
 * in the outline itself rather than presenting a fragment as the whole conversation.
 */
class OutlineTest {

    private val complete = Completeness.complete("every turn the page showed was captured")

    private fun user(text: String) = ExtractedMessage("user", listOf(TranscriptSegment("text", "", text)))
    private fun assistant(vararg segments: TranscriptSegment) = ExtractedMessage("assistant", segments.toList())

    private fun kinds(messages: List<ExtractedMessage>): List<OutlineEntry.Kind> =
        ConversationOutlineBuilder.build(messages, complete).entries.map { it.kind }

    @Test
    fun eachUserQuestionBecomesOneEntryInOrder() {
        val outline = ConversationOutlineBuilder.build(
            listOf(user("first question"), assistant(TranscriptSegment("text", "", "an answer")), user("second question")),
            complete
        )
        val questions = outline.entries.filter { it.kind == OutlineEntry.Kind.QUESTION }
        assertEquals(listOf("first question", "second question"), questions.map { it.label })
        assertEquals(listOf(1, 3), questions.map { it.turn })
    }

    @Test
    fun headingsInAnAnswerBecomeEntriesWithTheirTurn() {
        val answer = TranscriptSegment("text", "", "Intro line.\n\n## First section\nbody\n\n### Second section\nmore")
        val outline = ConversationOutlineBuilder.build(listOf(user("q"), assistant(answer)), complete)
        val headings = outline.entries.filter { it.kind == OutlineEntry.Kind.HEADING }
        assertEquals(listOf("First section", "Second section"), headings.map { it.label })
        assertTrue(headings.all { it.turn == 2 })
    }

    @Test
    fun aHashWithoutASpaceIsNotAHeading() {
        val answer = TranscriptSegment("text", "", "#notaheading\n#5 is a number\nreal prose")
        val outline = ConversationOutlineBuilder.build(listOf(user("q"), assistant(answer)), complete)
        assertTrue(outline.entries.none { it.kind == OutlineEntry.Kind.HEADING })
    }

    @Test
    fun proseWithNoBlocksProducesOnlyTheQuestion() {
        val outline = ConversationOutlineBuilder.build(
            listOf(user("what is BSB?"), assistant(TranscriptSegment("text", "", "Bank-State-Branch."))),
            complete
        )
        assertEquals(listOf(OutlineEntry.Kind.QUESTION), outline.entries.map { it.kind })
    }

    @Test
    fun eachBlockKindBecomesItsOwnEntry() {
        val answer = assistant(
            TranscriptSegment("text", "", "Here you go."),
            TranscriptSegment("code", "kotlin", "val paid = true"),
            TranscriptSegment("table", "", "| Brand | Sodium |\n| --- | --- |\n| LMNT | 1000mg |"),
            TranscriptSegment("list", "", "- one\n- two"),
            TranscriptSegment("quote", "", "> quoted"),
            TranscriptSegment("math", "", "$$\nx = 1\n$$")
        )
        val outline = ConversationOutlineBuilder.build(listOf(user("q"), answer), complete)
        assertEquals(
            listOf(
                OutlineEntry.Kind.QUESTION,
                OutlineEntry.Kind.CODE,
                OutlineEntry.Kind.TABLE,
                OutlineEntry.Kind.LIST,
                OutlineEntry.Kind.QUOTE,
                OutlineEntry.Kind.MATH
            ),
            outline.entries.map { it.kind }
        )
    }

    @Test
    fun aCodeEntryCarriesItsLanguageAndItsFirstLine() {
        val outline = ConversationOutlineBuilder.build(
            listOf(assistant(TranscriptSegment("code", "python", "def ratio(na, k):\n    return na / k"))),
            complete
        )
        assertEquals("python: def ratio(na, k):", outline.entries.single().label)
    }

    @Test
    fun aTableEntryCarriesItsHeaderAndRowCount() {
        val outline = ConversationOutlineBuilder.build(
            listOf(assistant(TranscriptSegment("table", "", "| Brand | Sodium |\n| --- | --- |\n| LMNT | 1000mg |\n| Liquid IV | 500mg |"))),
            complete
        )
        assertEquals("Brand | Sodium (2 rows)", outline.entries.single().label)
    }

    @Test
    fun theSummaryCountsOnlyWhatIsThere() {
        val answer = assistant(
            TranscriptSegment("table", "", "| a | b |\n| --- | --- |\n| 1 | 2 |"),
            TranscriptSegment("code", "kotlin", "val x = 1")
        )
        val outline = ConversationOutlineBuilder.build(listOf(user("q"), answer), complete)
        assertEquals("2 turns, 1 question, 1 table, 1 code", outline.summaryLine())
    }

    @Test
    fun aPartialTranscriptSaysWhatTheOutlineCovers() {
        val partial = Completeness.partial("the capture stopped at the scroll ceiling, so the oldest turns may be missing")
        val outline = ConversationOutlineBuilder.build(listOf(user("only turn")), partial)
        assertTrue(outline.coverage.contains("covers the 1 turns that were captured"))
        assertTrue(outline.coverage.contains("partial"))
        assertTrue(outline.coverage.contains("beginning is not in it"))
    }

    @Test
    fun anUnknownTranscriptDoesNotClaimToBeWhole() {
        val unknown = Completeness.unknown("the stored transcript file is empty")
        val outline = ConversationOutlineBuilder.build(emptyList(), unknown)
        assertTrue(outline.isEmpty)
        assertEquals("no turns", outline.summaryLine())
        assertTrue(outline.coverage.contains("covers nothing"))
    }

    @Test
    fun aLongQuestionIsTruncatedWithAnEllipsisRatherThanCutSilently() {
        val long = "x".repeat(200)
        val outline = ConversationOutlineBuilder.build(listOf(user(long)), complete)
        val label = outline.entries.single().label
        assertTrue(label.endsWith("..."))
        assertTrue(label.length <= 90)
    }

    @Test
    fun theDocumentCarriesTheOutlineBeforeItsContentsAndSaysWhatItCovers() {
        val messages = listOf(
            user("compare the mixes"),
            assistant(
                TranscriptSegment("text", "", "## Comparison\n\nHere it is."),
                TranscriptSegment("table", "", "| Brand | Sodium |\n| --- | --- |\n| LMNT | 1000mg |")
            )
        )
        val facts = ConversationDocumentFacts(
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Comparison",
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
            completeness = complete,
            messages = messages
        )
        val document = ConversationDocument.build(facts)
        val outlineAt = document.indexOf("## Outline")
        val contentsAt = document.indexOf("## Contents")
        assertTrue("the outline must be present", outlineAt >= 0)
        assertTrue("the outline must come before the contents", outlineAt < contentsAt)
        assertTrue(document.contains("* Turn 1 - question - compare the mixes"))
        assertTrue(document.contains("* Turn 2 - heading - Comparison"))
        assertTrue(document.contains("* Turn 2 - table - Brand | Sodium (1 row)"))
        assertTrue(document.contains("> this outline covers all 2 turns that were captured"))
        assertTrue(document.contains("outline_entries: 3"))
        assertFalse(document.contains("* Turn 2 - code"))
    }

    // ── r297: the cap ────────────────────────────────────────────────────────────────────────────────

    private fun codeBlock(n: Int) = TranscriptSegment("code", "kotlin", "val x$n = $n")

    /** Five questions, and answers holding far more blocks than the cap allows. */
    private fun longConversation(): List<ExtractedMessage> {
        val messages = mutableListOf<ExtractedMessage>()
        for (turn in 1..5) {
            messages.add(user("question $turn"))
            messages.add(assistant(*(1..10).map { codeBlock(turn * 100 + it) }.toTypedArray()))
        }
        return messages
    }

    @Test
    fun anOutlineOverTheCapKeepsEveryQuestionFirstAndStaysInReadingOrder() {
        val outline = ConversationOutlineBuilder.build(longConversation(), complete)
        assertEquals(ConversationOutlineBuilder.ENTRY_LIMIT, outline.entries.size)
        assertTrue("there were more entries than the cap", outline.totalEntries > outline.entries.size)
        assertEquals(ConversationOutline.CapMode.NAVIGATING_FIRST, outline.capMode)
        assertEquals(
            "every question must survive the cap",
            5,
            outline.entries.count { it.kind == OutlineEntry.Kind.QUESTION }
        )
        val turns = outline.entries.map { it.turn }
        assertEquals("the kept entries stay in reading order", turns.sorted(), turns)
    }

    @Test
    fun aCappedOutlineSaysHowManyItShowsAndByWhichRule() {
        val outline = ConversationOutlineBuilder.build(longConversation(), complete)
        val line = outline.capLine
        assertTrue("a capped outline must say so", line != null)
        assertTrue(line!!.contains("shows ${outline.entries.size} of ${outline.totalEntries} entries"))
        assertTrue(line.contains("every question and heading first"))
        assertFalse("a capped outline is not empty", outline.isEmpty)
    }

    @Test
    fun theCoverageSentenceSaysTheOutlineWasCappedToo() {
        val outline = ConversationOutlineBuilder.build(longConversation(), complete)
        assertTrue(
            "coverage must not read as complete when entries were cut",
            outline.coverage.contains("capped at ${ConversationOutlineBuilder.ENTRY_LIMIT} entries")
        )
    }

    @Test
    fun anOutlineExactlyAtTheCapIsNotMarkedAsCapped() {
        val messages = mutableListOf<ExtractedMessage>()
        messages.add(user("one question"))
        messages.add(assistant(*(1 until ConversationOutlineBuilder.ENTRY_LIMIT).map { codeBlock(it) }.toTypedArray()))
        val outline = ConversationOutlineBuilder.build(messages, complete)
        assertEquals(ConversationOutlineBuilder.ENTRY_LIMIT, outline.entries.size)
        assertEquals(ConversationOutline.CapMode.NONE, outline.capMode)
        assertTrue(outline.capLine == null)
        assertFalse(outline.coverage.contains("capped"))
    }

    @Test
    fun whenTheQuestionsAloneAreOverTheCapTheFirstOfThemAreKeptAndSaid() {
        val messages = (1..45).map { user("question $it") }
        val outline = ConversationOutlineBuilder.build(messages, complete)
        assertEquals(ConversationOutlineBuilder.ENTRY_LIMIT, outline.entries.size)
        assertEquals(ConversationOutline.CapMode.NAVIGATING_ONLY, outline.capMode)
        assertEquals("question 1", outline.entries.first().label)
        assertTrue(outline.capLine!!.contains("the first 40 of 45 entries"))
    }

    @Test
    fun theDocumentFrontMatterCarriesTheUncappedCountWhenTheOutlineIsCapped() {
        val messages = longConversation()
        val facts = ConversationDocumentFacts(
            providerId = "gemini",
            providerLabel = "Gemini",
            title = "Long",
            sourceUrl = "https://gemini.google.com/app/c_long",
            savedAtMs = 1764004484000L,
            messageCount = messages.size,
            codeBlockCount = 50,
            extractionTier = "page_data",
            dataLayerSource = "gemini batchexecute hNvQHb",
            selectorTier = null,
            selectorVersion = null,
            healedSelector = null,
            streamedTurnCount = 0,
            completeness = complete,
            messages = messages
        )
        val document = ConversationDocument.build(facts)
        val outline = ConversationOutlineBuilder.build(messages, complete)
        assertTrue(document.contains("outline_entries: ${outline.entries.size}"))
        assertTrue(
            "the document must not hide the entries the cap removed",
            document.contains("outline_entries_total: ${outline.totalEntries}")
        )
        assertTrue(document.contains("> " + outline.capLine!!))
    }
}
