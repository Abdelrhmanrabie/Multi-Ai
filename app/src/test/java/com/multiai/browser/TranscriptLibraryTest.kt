package com.multiai.browser

import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r367: the saved captures are parsed back and searched.
 *
 * Every fixture here is written by the real writer - [TranscriptExtractor.formatTranscriptHeader] and
 * `formatTurnBlock` - rather than by a copy of its output, so a change to the file format breaks these tests instead of
 * leaving them green against a shape the app no longer writes. The line numbers are read back out of the text the
 * writer produced, never typed in.
 */
class TranscriptLibraryTest {

    private val now = 1_767_000_000_000L

    private fun turn(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun captureText(
        title: String = "Gemini — quotas",
        provider: String = "Gemini",
        url: String = "https://gemini.google.com/app/1",
        timestampMs: Long = now,
        messages: Int = 2,
        turns: List<ExtractedMessage> = listOf(turn("user", "why is my quota gone"), turn("assistant", "it resets daily")),
        duplicateCount: Int = 0
    ): String {
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = provider,
            sourceUrl = url,
            pageTitle = title,
            messageCount = messages,
            timestampMs = timestampMs,
            duplicateMessageCount = duplicateCount
        )
        return header + turns.mapIndexed { index, message ->
            TranscriptExtractor.formatTurnBlock(index, message)
        }.joinToString("")
    }

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-library-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        return dir
    }

    /**
     * r370: a capture is a file now, not just its text.
     *
     * The index holds locators and the search reads the file, so a capture parsed from a string that was never written
     * anywhere is not searchable - which is the design, not a gap. Each call gets its own directory so nothing collides.
     */
    private fun parsed(text: String): TranscriptLibrary.Capture? {
        val file = File(tempDir(), "capture.md")
        file.writeText(text, Charsets.UTF_8)
        return TranscriptLibrary.parse(file.absolutePath, text)
    }

    private fun write(dir: File, name: String, text: String): File =
        File(dir, name).apply { writeText(text, Charsets.UTF_8) }

    private fun lineOf(text: String, needle: String): Int =
        text.split('\n').indexOfFirst { it.trim() == needle } + 1

    @Test
    fun aFileTheWriterProducedParsesBackIntoItsHeaderAndTurns() {
        val text = captureText()
        val capture = parsed(text)
        assertTrue(capture != null)
        capture!!
        assertEquals("Gemini — quotas", capture.title)
        assertEquals("Gemini", capture.provider)
        assertEquals("https://gemini.google.com/app/1", capture.sourceUrl)
        assertEquals(now, capture.extractedAtEpochMs)
        assertEquals(2, capture.declaredMessageCount)
        assertEquals(2, capture.turns.size)
        assertEquals("user", capture.turns[0].role)
        assertEquals("assistant", capture.turns[1].role)
        assertEquals("why is my quota gone", TranscriptLibrary.turnText(capture, capture.turns[0]))
        assertEquals("it resets daily", TranscriptLibrary.turnText(capture, capture.turns[1]))
        // The heading number is the writer's, counted from zero: `### Turn 1` is index 0.
        assertEquals(0, capture.turns[0].index)
        assertEquals(1, capture.turns[1].index)
    }

    @Test
    fun theHeadingLineIsTheLineTheWriterPutTheHeadingOn() {
        val text = captureText()
        val capture = parsed(text)!!
        // Read the line out of the text the writer produced instead of counting it by hand.
        assertEquals(lineOf(text, "### Turn 1"), capture.turns[0].headingLine)
        assertEquals(lineOf(text, "### Turn 2"), capture.turns[1].headingLine)
        // And a search result carries that same line, which is what "opens at the match" means.
        val result = TranscriptLibrary.search(
            TranscriptLibrary.Index(listOf(capture), null),
            query = "resets"
        )
        assertEquals(1, result.matches.size)
        assertEquals(lineOf(text, "### Turn 2"), result.matches[0].lineInFile)
    }

    @Test
    fun aDuplicateDroppedCountStillReadsAsTheMessageCount() {
        val capture = parsed(captureText(messages = 12, duplicateCount = 2))!!
        assertEquals(12, capture.declaredMessageCount)
    }

    @Test
    fun aFileWithNoTurnsIsStillListedWithWhatItsHeaderSays() {
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Claude",
            sourceUrl = "https://claude.ai/chat/1",
            pageTitle = "A summary",
            messageCount = 0,
            timestampMs = now
        )
        val capture = parsed(header)
        assertTrue(capture != null)
        assertEquals("A summary", capture!!.title)
        assertEquals("Claude", capture.provider)
        assertTrue(capture.turns.isEmpty())
    }

    @Test
    fun aFileThisReaderDoesNotRecogniseIsSkipped() {
        assertNull(parsed("just some notes\nwith no header"))
    }

    @Test
    fun aQuotedPhraseIsOneTermAndBareWordsAreSeparate() {
        assertEquals(
            listOf("error", "connection reset", "now"),
            TranscriptLibrary.terms("error \"connection reset\" now")
        )
        // Quotes are not part of the term, and a repeated word is asked for once.
        assertEquals(listOf("quota"), TranscriptLibrary.terms("\"quota\" quota"))
        assertEquals(emptyList<String>(), TranscriptLibrary.terms("   "))
    }

    @Test
    fun everyTermHasToBeInTheSameTurn() {
        val text = captureText(
            turns = listOf(
                turn("user", "the quota is gone"),
                turn("assistant", "reset happens tomorrow")
            )
        )
        val capture = parsed(text)!!
        val index = TranscriptLibrary.Index(listOf(capture), null)
        // One term in each of two turns is not a match: the result would open at a turn that shows only half of it.
        assertTrue(TranscriptLibrary.search(index, "quota tomorrow").isEmpty)
        // Both in one turn is.
        assertEquals(1, TranscriptLibrary.search(index, "quota gone").matches.size)
    }

    @Test
    fun matchingIgnoresCaseInBothTheTermAndTheText() {
        val capture = parsed(captureText())!!
        val index = TranscriptLibrary.Index(listOf(capture), null)
        assertEquals(1, TranscriptLibrary.search(index, "QUOTA").matches.size)
        assertEquals(1, TranscriptLibrary.search(index, "Quota").matches.size)
    }

    @Test
    fun aProviderFilterNarrowsTheSearchToThoseCaptures() {
        val gemini = parsed(captureText(provider = "Gemini"))!!
        val claude = parsed(captureText(provider = "Claude", title = "Claude — quotas"))!!
        val index = TranscriptLibrary.Index(listOf(gemini, claude), null)
        assertEquals(2, TranscriptLibrary.search(index, "quota").matches.size)
        val only = TranscriptLibrary.search(index, "quota", provider = "Claude")
        assertEquals(1, only.matches.size)
        assertEquals("Claude", only.matches[0].capture.provider)
        // "all" is the same as no filter, so a caller does not have to special-case its own menu.
        assertEquals(2, TranscriptLibrary.search(index, "quota", provider = "all").matches.size)
    }

    @Test
    fun theLimitStopsTheListAndSaysThatItDid() {
        val turns = (1..5).map { turn("user", "quota question number " + it) }
        val capture = parsed(captureText(turns = turns))!!
        val index = TranscriptLibrary.Index(listOf(capture), null)
        val result = TranscriptLibrary.search(index, "quota", limit = 2)
        assertEquals(2, result.matches.size)
        assertTrue(result.truncated)
        assertTrue(result.sentence(), result.sentence().contains("showing the first 2"))
        // Under the limit nothing is truncated and the sentence does not claim to be.
        assertFalse(TranscriptLibrary.search(index, "quota", limit = 50).truncated)
    }

    @Test
    fun nothingMatchedSaysWhatWasSearched() {
        val capture = parsed(captureText())!!
        val index = TranscriptLibrary.Index(listOf(capture), cappedAt = null)
        val result = TranscriptLibrary.search(index, "kubernetes")
        assertTrue(result.isEmpty)
        val sentence = result.sentence()
        // The query, the captures and the turns, so "no results" cannot be read as "nothing was searched".
        assertTrue(sentence, sentence.contains("\"kubernetes\""))
        assertTrue(sentence, sentence.contains("1 saved capture"))
        assertTrue(sentence, sentence.contains("2 turns"))
        assertFalse(sentence, sentence.contains("newest"))
    }

    @Test
    fun anEmptyQueryAsksForOneInsteadOfReportingNoMatches() {
        val capture = parsed(captureText())!!
        val result = TranscriptLibrary.search(TranscriptLibrary.Index(listOf(capture), null), "  ")
        assertTrue(result.isEmpty)
        assertEquals("Type a word, or a phrase in quotes, to search the saved captures.", result.sentence())
    }

    @Test
    fun theCapOnIndexedCapturesIsSaidRatherThanSilent() {
        val dir = tempDir()
        write(dir, "a.md", captureText(title = "A", timestampMs = now))
        write(dir, "b.md", captureText(title = "B", timestampMs = now + 1))
        write(dir, "c.md", captureText(title = "C", timestampMs = now + 2))
        val capped = TranscriptLibrary.load(dir, maxCaptures = 2)
        assertEquals(2, capped.captures.size)
        assertEquals(2, capped.cappedAt)
        val sentence = TranscriptLibrary.search(capped, "kubernetes").sentence()
        assertTrue(sentence, sentence.contains("Only the newest 2 captures are indexed"))
        // With room for all three there is no cap and no clause about one.
        val full = TranscriptLibrary.load(dir, maxCaptures = 10)
        assertEquals(3, full.captures.size)
        assertNull(full.cappedAt)
        assertFalse(TranscriptLibrary.search(full, "kubernetes").sentence().contains("newest"))
    }

    @Test
    fun theIndexIsNewestCaptureFirst() {
        val dir = tempDir()
        write(dir, "old.md", captureText(title = "Oldest", timestampMs = now - 5_000L))
        write(dir, "new.md", captureText(title = "Newest", timestampMs = now + 5_000L))
        write(dir, "mid.md", captureText(title = "Middle", timestampMs = now))
        val index = TranscriptLibrary.load(dir)
        assertEquals(listOf("Newest", "Middle", "Oldest"), index.captures.map { it.title })
        // And a search returns the newest match first, because that is the one a person is usually looking for.
        assertEquals("Newest", TranscriptLibrary.search(index, "quota").matches.first().capture.title)
    }

    @Test
    fun aSnippetIsOneLineAndPointsAtTheMatchedTerm() {
        val text = captureText(
            turns = listOf(
                turn("user", "the quota is gone again"),
                turn("assistant", "line one says nothing useful\nline two mentions the quota reset\nline three")
            )
        )
        val capture = parsed(text)!!
        val result = TranscriptLibrary.search(TranscriptLibrary.Index(listOf(capture), null), "quota reset")
        assertEquals(1, result.matches.size)
        val match = result.matches[0]
        assertFalse("a snippet is one line: " + match.snippet, match.snippet.contains("\n"))
        assertTrue(match.snippet, match.snippet.contains("quota reset"))
        // The offset has to be the term's own position, not a guess: that is what a highlight draws from.
        assertTrue(
            "offset " + match.matchStartInSnippet + " does not point at the term in " + match.snippet,
            match.snippet.regionMatches(
                match.matchStartInSnippet, "quota reset", 0, "quota reset".length, ignoreCase = true
            )
        )
    }

    @Test
    fun aMissingDirectoryIsAnEmptyIndexRatherThanAFailure() {
        val missing = File(System.getProperty("java.io.tmpdir"), "multiai-none-" + System.nanoTime())
        val index = TranscriptLibrary.load(missing)
        assertTrue(index.captures.isEmpty())
        assertNull(index.cappedAt)
        assertEquals(0, TranscriptLibrary.search(index, "quota").matches.size)
    }

    @Test
    fun filesThatAreNotMarkdownAreNotIndexed() {
        val dir = tempDir()
        write(dir, "a.md", captureText())
        write(dir, "notes.txt", captureText(title = "Not markdown"))
        val index = TranscriptLibrary.load(dir)
        assertEquals(1, index.captures.size)
        assertEquals("Gemini — quotas", index.captures[0].title)
    }
}
