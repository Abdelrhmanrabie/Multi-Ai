package com.multiai.browser

import com.multiai.browser.data.export.TermSketch
import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.data.local.ChatTranscriptEntity
import com.multiai.browser.data.local.TranscriptSearch
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r382: a search for part of a word finds the conversation that holds it.
 *
 * The search matches the query as a substring of the body, so `sketch` finds a conversation that says `sketches`. r379's
 * sketch held whole words, so it answered no to `sketch` for that conversation, and the archive and the search dialog
 * hid it: the person saw "no saved chat matches" for a chat that was there. These tests are the wrong answer first and
 * the fix second, then the pieces of the mechanism, then the index that carries it.
 *
 * Fixtures are one or two sentences and a two-turn capture, kilobytes, so this runs in one 2 GB daemon.
 */
class PartialWordSearchTest {

    private val now = 1_769_000_000_000L

    private fun row(
        id: Long,
        title: String,
        preview: String = "",
        path: String = "/transcripts/$id.md"
    ) = ChatTranscriptEntity(
        id = id,
        providerId = "gemini",
        providerLabel = "Gemini",
        sourceUrl = "https://gemini.google.com/app/$id",
        pageTitle = title,
        messageCount = 2,
        codeBlockCount = 0,
        transcriptFilePath = path,
        previewText = preview,
        rawTranscriptPath = path,
        handoffBriefPath = null,
        handoffBriefContent = null,
        publicDownloadUri = null,
        publicHandoffUri = null,
        createdAtEpochMs = id
    )

    private fun message(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    /** One capture file as the app writes it, with its body in a turn. */
    private fun captureText(title: String, body: String): String {
        val messages = listOf(message("user", body), message("assistant", "noted"))
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/" + title.hashCode(),
            pageTitle = title,
            messageCount = messages.size,
            timestampMs = now
        )
        return header + messages.mapIndexed { index, item ->
            TranscriptExtractor.formatTurnBlock(index, item)
        }.joinToString("")
    }

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-pieces-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        return dir
    }

    private fun library(): File {
        val dir = tempDir()
        File(dir, "sketches.md").writeText(
            captureText("Sketches", "the sketches keep the words a search needs"),
            Charsets.UTF_8
        )
        return dir
    }

    // ── the wrong answer this round fixes ───────────────────────────────────────────────────────

    @Test
    fun aWordHeldOnlyInsideALongerWordIsNotRejected() {
        val sketch = TermSketch.of("the sketches keep the words")

        assertTrue("the file says sketches and the query is sketch", sketch.mayContain("sketch"))
        assertTrue("and a piece from the middle of the word is found too", sketch.mayContain("ketch"))
        assertTrue("and the whole word", sketch.mayContain("sketches"))
    }

    @Test
    fun theSearchFindsACaptureByTheStartOfAWord() {
        val body = "# Sketches\n\nthe sketches keep the words a search needs"
        var reads = 0
        val hit = TranscriptSearch.filter(
            entities = listOf(row(1, "Kotlin coroutines explained")),
            query = "sketch",
            textOf = { reads += 1; body },
            mayHold = TranscriptSearch.mayHold(
                mapOf("/transcripts/1.md" to TermSketch.of(body)),
                "sketch"
            )
        )

        assertEquals("a partial word must not hide the conversation", 1, hit.size)
        assertEquals("and the file must be read to decide it", 1, reads)
    }

    @Test
    fun theSearchFindsACaptureByAPieceFromTheMiddleOfAWord() {
        val body = "# Sketches\n\nthe sketches keep the words a search needs"
        val hit = TranscriptSearch.filter(
            entities = listOf(row(1, "Kotlin coroutines explained")),
            query = "ketch",
            textOf = { body },
            mayHold = TranscriptSearch.mayHold(
                mapOf("/transcripts/1.md" to TermSketch.of(body)),
                "ketch"
            )
        )

        assertEquals(1, hit.size)
    }

    @Test
    fun anArabicPartialWordFindsItsCapture() {
        // The app is used in Arabic, and the word class is letters and digits rather than a-z for exactly this.
        val body = "# الرسم\n\nهذا هو الرسم التخطيطي للحل"
        val sketch = TermSketch.of(body)

        assertTrue("the file says التخطيطي and the query is التخط", sketch.mayContain("التخط"))
        val hit = TranscriptSearch.filter(
            entities = listOf(row(1, "Kotlin coroutines explained")),
            query = "التخط",
            textOf = { body },
            mayHold = TranscriptSearch.mayHold(mapOf("/transcripts/1.md" to sketch), "التخط")
        )
        assertEquals(1, hit.size)
    }

    // ── the pieces of the mechanism ────────────────────────────────────────────────────────────

    @Test
    fun aQueryShorterThanAPieceIsNeverRejected() {
        val sketch = TermSketch.of("nothing here says this")

        assertTrue("a two-character query has no pieces to reject it on", sketch.mayContain("ab"))
        assertTrue(TranscriptSearch.mayHold(mapOf("/transcripts/1.md" to sketch), "ab")(row(1, "Untitled")))
        assertTrue(TermSketch.piecesOf("ab").isEmpty())
        assertEquals(listOf("ske", "ket", "etc", "tch"), TermSketch.piecesOf("sketch"))
    }

    @Test
    fun everyPartOfAWordTheFileHoldsPassesTheSketch() {
        val text = "the sketches keep the words a search needs"
        val sketch = TermSketch.of(text)

        for (word in TermSketch.wordsOf(text)) {
            for (length in 1..word.length) {
                for (start in 0..word.length - length) {
                    val part = word.substring(start, start + length)
                    assertTrue(
                        "a part of a held word must never be rejected: " + part + " of " + word,
                        sketch.mayContain(part)
                    )
                }
            }
        }
    }

    @Test
    fun aWordNoCaptureHoldsIsStillSkipped() {
        val sketch = TermSketch.of("the sketches keep the words a search needs")

        assertFalse(sketch.mayContain("zebra"))
        assertFalse(TranscriptSearch.mayHold(mapOf("/transcripts/1.md" to sketch), "zebra")(row(1, "Untitled")))
    }

    // ── the index that carries the sketch ──────────────────────────────────────────────────────

    @Test
    fun theLibrarySearchFindsAPartialWordAndSkipsNothing() {
        val index = TranscriptLibrary.load(library())

        val result = TranscriptLibrary.search(index, "sketch")

        assertEquals("the capture that says sketches must be read and matched", 1, result.matches.size)
        assertEquals("and no capture may be skipped on a piece it holds", 0, result.skipped)
    }

    @Test
    fun anIndexWrittenWithTheWholeWordSketchIsRebuilt() {
        val dir = library()
        val first = TranscriptLibrary.load(dir)
        assertEquals(1, first.captures.size)

        // The same index, one version behind: the bits in it are whole-word hashes, and read as pieces they would
        // reject words the file holds.
        val indexFile = File(dir, TranscriptLibrary.INDEX_FILE_NAME)
        val lines = indexFile.readLines().toMutableList()
        assertEquals("MULTIAI-INDEX\t" + TranscriptLibrary.INDEX_VERSION, lines[0])
        lines[0] = "MULTIAI-INDEX\t" + (TranscriptLibrary.INDEX_VERSION - 1)
        indexFile.writeText(lines.joinToString("\n") + "\n", Charsets.UTF_8)

        val second = TranscriptLibrary.load(dir)

        assertTrue("an index whose sketches mean something else must be rebuilt", second.rebuilt)
        assertEquals("and the one capture in it is parsed again", 1, second.reindexed)
    }
}
