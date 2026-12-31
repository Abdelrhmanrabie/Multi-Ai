package com.multiai.browser

import com.multiai.browser.data.export.BulkExport
import com.multiai.browser.data.export.ConversationDocument
import com.multiai.browser.data.export.ConversationDocumentFacts
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.ExtractedTranscript
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r280: one conversation as a document.
 *
 * The document is what the user keeps, so the tests read it the way a later reader would: parse the front
 * matter, then read the body. The verdict is never asserted from a constant - every completeness case is
 * built by the same [BulkExport.assess] the archive uses, so a document and an archive cannot disagree.
 */
class ConversationDocumentTest {

    private val savedAt = 1764004484000L

    private fun transcript(
        title: String = "Salary question",
        providerId: String = "gemini",
        providerLabel: String = "Gemini",
        reachedHistoryBoundary: Boolean = true,
        extractionTier: String = "page_data",
        dataLayerSource: String? = "gemini batchexecute hNvQHb",
        matchedTier: String? = null,
        messages: List<ExtractedMessage> = listOf(
            ExtractedMessage("user", listOf(TranscriptSegment("text", "", "how do I get paid?"))),
            ExtractedMessage(
                "assistant",
                listOf(
                    TranscriptSegment("text", "", "By bank transfer."),
                    TranscriptSegment("code", "kotlin", "val paid = true")
                )
            )
        )
    ): ExtractedTranscript {
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = providerLabel,
            sourceUrl = "https://gemini.google.com/app/c_abc123",
            pageTitle = title,
            messages = messages,
            timestampMs = savedAt,
            reachedHistoryBoundary = reachedHistoryBoundary,
            extractionTier = extractionTier,
            dataLayerSource = dataLayerSource
        )
        return ExtractedTranscript(
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = "https://gemini.google.com/app/c_abc123",
            pageTitle = title,
            messages = messages,
            codeBlockCount = messages.sumOf { message -> message.segments.count { it.type == "code" } },
            markdownContent = markdown,
            extractionTier = extractionTier,
            matchedTier = matchedTier,
            dataLayerSource = dataLayerSource
        )
    }

    private fun facts(source: ExtractedTranscript = transcript()): ConversationDocumentFacts =
        ConversationDocument.factsFrom(source, savedAt)

    /** The front matter, parsed the way any YAML reader would: the block between the first two `---`. */
    private fun frontMatter(document: String): Map<String, String> {
        val lines = document.lines()
        assertEquals("the document must open with front matter", "---", lines.first())
        val end = lines.drop(1).indexOfFirst { it == "---" } + 1
        return lines.subList(1, end)
            .filter { it.contains(": ") }
            .associate { line ->
                val key = line.substringBefore(": ")
                var value = line.substringAfter(": ")
                if (value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length - 1)
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\")
                }
                key to value
            }
    }

    @Test
    fun theDocumentNamesItsKindAndVersionBeforeAnythingElse() {
        val document = ConversationDocument.build(facts())
        val lines = document.lines()
        assertEquals("---", lines[0])
        assertEquals("document: ${ConversationDocument.DOCUMENT_KIND}", lines[1])
        assertEquals("document_version: ${ConversationDocument.DOCUMENT_VERSION}", lines[2])
    }

    @Test
    fun theFrontMatterCarriesTheCompletenessVerdictAndItsReason() {
        val source = transcript()
        val document = ConversationDocument.build(ConversationDocument.factsFrom(source, savedAt))
        val expected = BulkExport.assess(source.effectiveMessageCount, source.markdownContent)
        val front = frontMatter(document)
        assertEquals(expected.label, front["completeness"])
        assertEquals(expected.reason, front["completeness_reason"])
    }

    @Test
    fun theSummaryStatesTheSameVerdictInWords() {
        val source = transcript()
        val document = ConversationDocument.build(ConversationDocument.factsFrom(source, savedAt))
        val expected = BulkExport.assess(source.effectiveMessageCount, source.markdownContent)
        assertTrue(document.contains("> **Completeness: ${expected.label}** - ${expected.reason}."))
    }

    @Test
    fun aCaptureThatStoppedAtTheScrollCeilingIsPartialAndSaysWhy() {
        val source = transcript(reachedHistoryBoundary = false)
        val document = ConversationDocument.build(ConversationDocument.factsFrom(source, savedAt))
        val front = frontMatter(document)
        assertEquals("partial", front["completeness"])
        // r378: the reason is now the note the file itself carries, verbatim, rather than assess's own
        // paraphrase of it, so the assertion names the file's words.
        assertTrue(front["completeness_reason"]!!.contains(TranscriptExtractor.HISTORY_BOUNDARY_WARNING))
        assertTrue(document.contains("Completeness: partial"))
    }

    @Test
    fun aConversationWithNoTurnsIsUnknownRatherThanComplete() {
        val empty = transcript(messages = emptyList())
        val document = ConversationDocument.build(ConversationDocument.factsFrom(empty, savedAt))
        val front = frontMatter(document)
        assertEquals("unknown", front["completeness"])
        assertTrue(document.contains("This conversation has no turns"))
    }

    @Test
    fun theContentsListHasOneLinePerTurnWithItsRole() {
        val document = ConversationDocument.build(facts())
        val contents = document.lines().filter { it.startsWith("- Turn ") }
        assertEquals(2, contents.size)
        assertTrue(contents[0], contents[0].startsWith("- Turn 1 - you - "))
        assertTrue(contents[1], contents[1].startsWith("- Turn 2 - assistant - "))
    }

    @Test
    fun theTurnsAreExactlyWhatTheExtractorRenders() {
        val source = transcript()
        val document = ConversationDocument.build(ConversationDocument.factsFrom(source, savedAt))
        source.messages.forEachIndexed { index, message ->
            val rendered = TranscriptExtractor.formatTurnBlock(index, message)
            assertTrue("turn ${index + 1} must be the extractor's own rendering", document.contains(rendered))
        }
    }

    @Test
    fun aTitleWithQuotesColonsAndNewlinesStaysReadableYaml() {
        val title = "He said \"pay me\": now\nwhat?"
        val document = ConversationDocument.build(facts(transcript(title = title)))
        val front = frontMatter(document)
        assertEquals("He said \"pay me\": now what?", front["title"])
        assertTrue(document.contains("# He said \"pay me\": now what?"))
    }

    @Test
    fun anArabicTitleKeepsItsWordsAndGetsAnAsciiFileName() {
        val title = "محادثة عن الراتب"
        val documentFacts = facts(transcript(title = title))
        val document = ConversationDocument.build(documentFacts)
        assertEquals(title, frontMatter(document)["title"])
        assertTrue(document.contains("# $title"))
        val name = ConversationDocument.fileName(documentFacts)
        assertTrue(name, name.startsWith("gemini_"))
        assertTrue(name, name.endsWith(".md"))
        assertTrue("the file name must be ASCII: $name", name.all { it.code < 128 })
    }

    @Test
    fun theReadByLineNamesTheDataLayerWhenOneAnsweredAndTheDomWhenItDidNot() {
        val viaData = ConversationDocument.build(facts())
        assertTrue(viaData.contains("Read by the page's own data (gemini batchexecute hNvQHb)"))
        val viaDom = ConversationDocument.build(
            facts(transcript(extractionTier = "dom_hydrated", dataLayerSource = null, matchedTier = "healed"))
        )
        assertTrue(viaDom.contains("Read by the page's DOM (healed selectors)"))
    }

    @Test
    fun theFileNameCarriesTheTitleAndTheTimeItWasSaved() {
        val name = ConversationDocument.fileName(facts())
        // The stamp is the device's local time, so the test pins the shape rather than the zone.
        assertTrue(name, Regex("salary-question_[0-9]{8}-[0-9]{4}\\.md").matches(name))
    }

    @Test
    fun theCountsInTheFrontMatterMatchTheTranscript() {
        val front = frontMatter(ConversationDocument.build(facts()))
        assertEquals("2", front["messages"])
        assertEquals("1", front["code_blocks"])
        assertEquals("gemini", front["provider"])
        assertEquals("Gemini", front["provider_label"])
    }
}
