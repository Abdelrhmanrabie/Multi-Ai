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
 * r370: the index holds locators, not text, and a search reads the file.
 *
 * r369 kept a copy of every turn's body in the index, so one huge capture produced an index as large as the capture
 * and a search held all of it. This round stores the byte range of each turn instead and streams the file, so what
 * these tests have to prove is: the index really has no body text in it, a match is still found (including deep inside
 * one very long turn), a turn's text can be read back exactly, and a file that vanished or changed between the index
 * write and the search is reported rather than answered wrongly.
 *
 * Every fixture is written by the real writer into a directory this test creates, so nothing depends on the working
 * directory (r332). Fixtures are kept to tens of kilobytes: the build machine runs one Gradle daemon in 2 GB, and a
 * test that needed a real 2M-word capture would not run there at all.
 */
class TranscriptLocatorTest {

    private val now = 1_768_000_000_000L

    private fun turn(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun captureText(
        title: String = "Quota trouble",
        provider: String = "Gemini",
        timestampMs: Long = now,
        turns: List<ExtractedMessage> = listOf(turn("user", "alpha quota"), turn("assistant", "omega answer"))
    ): String {
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = provider,
            sourceUrl = "https://gemini.google.com/app/3",
            pageTitle = title,
            messageCount = turns.size,
            timestampMs = timestampMs
        )
        return header + turns.mapIndexed { index, message ->
            TranscriptExtractor.formatTurnBlock(index, message)
        }.joinToString("")
    }

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-locator-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        return dir
    }

    private fun write(dir: File, name: String, text: String): File =
        File(dir, name).apply { writeText(text, Charsets.UTF_8) }

    private fun indexFile(dir: File) = File(dir, TranscriptLibrary.INDEX_FILE_NAME)

    @Test
    fun theIndexHoldsNoTurnTextAndIsFarSmallerThanTheCapture() {
        val dir = tempDir()
        // 40 turns of 300 characters: about 12 KB of capture, against a few hundred bytes per turn of numbers.
        val turns = (1..40).map { turn("user", "turn " + it + " mentions zorblat and " + "x".repeat(280)) }
        val capture = write(dir, "a.md", captureText(turns = turns))
        val loaded = TranscriptLibrary.load(dir)
        assertEquals(1, loaded.captures.size)
        val index = indexFile(dir).readText()
        // The word that appears in every turn of the capture is nowhere in the index.
        assertFalse("the index still holds turn text", index.contains("zorblat"))
        assertFalse(index.contains("xxxx"))
        // And it is a small fraction of the capture it describes.
        assertTrue(
            "index " + indexFile(dir).length() + " bytes against a capture of " + capture.length() + " bytes",
            indexFile(dir).length() < capture.length() / 3
        )
    }

    @Test
    fun aMatchIsFoundEvenThoughTheIndexHasNoTextInIt() {
        val dir = tempDir()
        write(dir, "a.md", captureText())
        val loaded = TranscriptLibrary.load(dir)
        assertFalse(indexFile(dir).readText().contains("alpha"))
        val result = TranscriptLibrary.search(loaded, "alpha")
        assertEquals(1, result.matches.size)
        assertTrue(result.matches[0].snippet.contains("alpha"))
        assertEquals("user", result.matches[0].turn.role)
    }

    @Test
    fun aMatchDeepInsideOneVeryLongTurnIsFound() {
        val dir = tempDir()
        val filler = (1..300).joinToString("\n") { "filler line " + it + " with nothing of interest" }
        val long = filler + "\nthe marker zorblat sits here\n" + filler
        write(dir, "a.md", captureText(turns = listOf(turn("assistant", long))))
        val loaded = TranscriptLibrary.load(dir)
        val result = TranscriptLibrary.search(loaded, "zorblat")
        assertEquals(1, result.matches.size)
        // The snippet is the matching line, not the turn: that is what makes a 300-line turn cheap to report.
        assertTrue(result.matches[0].snippet, result.matches[0].snippet.contains("zorblat"))
        assertTrue(
            "snippet is " + result.matches[0].snippet.length + " characters",
            result.matches[0].snippet.length < 400
        )
    }

    @Test
    fun turnTextReadsExactlyThatTurnIncludingMultiByteText() {
        val dir = tempDir()
        val arabic = "هذه محادثة عربية طويلة عن الحصة اليومية"
        val first = "the first turn says alpha"
        write(
            dir,
            "a.md",
            captureText(turns = listOf(turn("user", first), turn("assistant", arabic)))
        )
        val capture = TranscriptLibrary.load(dir).captures[0]
        assertEquals(first, TranscriptLibrary.turnText(capture, capture.turns[0]))
        // Byte offsets, not character offsets: a multi-byte body only reads back right if they are bytes.
        assertEquals(arabic, TranscriptLibrary.turnText(capture, capture.turns[1]))
        assertTrue(capture.turns[1].byteStart > capture.turns[0].byteEnd)
    }

    @Test
    fun aVanishedCaptureIsCountedAndTheSentenceSaysSo() {
        val dir = tempDir()
        val file = write(dir, "a.md", captureText())
        val loaded = TranscriptLibrary.load(dir)
        assertTrue(file.delete())
        val result = TranscriptLibrary.search(loaded, "alpha")
        assertTrue(result.isEmpty)
        assertEquals(1, result.unreadable)
        // The answer must never be a false empty: it says a file could not be read.
        assertTrue(result.sentence(), result.sentence().contains("1 file could not be read"))
        // And the turn cannot be read back either.
        assertNull(TranscriptLibrary.turnText(loaded.captures[0], loaded.captures[0].turns[0]))
    }

    @Test
    fun aCaptureThatChangedSinceItWasIndexedIsReadForTheSearch() {
        val dir = tempDir()
        val file = write(dir, "a.md", captureText())
        val loaded = TranscriptLibrary.load(dir)
        assertEquals(0, TranscriptLibrary.search(loaded, "replacement").matches.size)
        // Rewritten with different content and a different length: the index's locators are stale, so the search has
        // to read the file rather than trust them.
        file.writeText(captureText(turns = listOf(turn("user", "a replacement word appears here"))))
        val result = TranscriptLibrary.search(loaded, "replacement")
        assertEquals(1, result.matches.size)
        assertEquals(1, result.reRead)
    }

    @Test
    fun theCapAndUnreadableClausesStillCompose() {
        // Both limits named in one sentence, as values: the cap says what was not indexed, the unreadable count says
        // what could not be read, and neither claims the other's work.
        val result = TranscriptLibrary.search(
            TranscriptLibrary.Index(emptyList(), cappedAt = 500, unreadable = 2),
            query = "anything"
        )
        val sentence = result.sentence()
        assertTrue(sentence, sentence.contains("Only the newest 500 captures are indexed"))
        assertTrue(sentence, sentence.contains("2 files could not be read"))
    }
}
