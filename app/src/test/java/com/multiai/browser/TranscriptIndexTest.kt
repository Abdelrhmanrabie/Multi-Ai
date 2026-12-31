package com.multiai.browser

import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * r369: the index is on disk and only what changed is re-read.
 *
 * The claim under test is a cost claim, so it is tested in the unit the claim is made in: how many capture files one
 * open read (`reindexed`) and how many it answered from the index (`reused`). A revert to "parse everything every
 * time" makes [anUnchangedCaptureIsNotReadAgain] and [anUnchangedFileIsNotEvenOpened] fail; a revert to "never
 * re-read" makes [aChangedCaptureIsReadAgain] and [aNewCaptureIsIndexedAndTheOldOneIsReused] fail.
 *
 * Every fixture is written by the real writer, and every file lives in a fresh directory under the system temp
 * directory that the test creates, so nothing here depends on the working directory (r332).
 */
class TranscriptIndexTest {

    private val now = 1_767_500_000_000L

    private fun turn(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun captureText(
        title: String = "Quota trouble",
        provider: String = "Gemini",
        url: String = "https://gemini.google.com/app/9",
        timestampMs: Long = now,
        turns: List<ExtractedMessage> = listOf(turn("user", "alpha quota"), turn("assistant", "omega answer"))
    ): String {
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = provider,
            sourceUrl = url,
            pageTitle = title,
            messageCount = turns.size,
            timestampMs = timestampMs
        )
        return header + turns.mapIndexed { index, message ->
            TranscriptExtractor.formatTurnBlock(index, message)
        }.joinToString("")
    }

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-index-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        return dir
    }

    private fun write(dir: File, name: String, text: String): File =
        File(dir, name).apply { writeText(text, Charsets.UTF_8) }

    private fun indexFile(dir: File) = File(dir, TranscriptLibrary.INDEX_FILE_NAME)

    @Test
    fun theIndexIsWrittenBesideTheCaptures() {
        val dir = tempDir()
        write(dir, "a.md", captureText())
        val index = TranscriptLibrary.load(dir)
        assertEquals(1, index.reindexed)
        assertEquals(0, index.reused)
        assertTrue(indexFile(dir).isFile)
        // The first line is the header a foreign version would disagree with.
        assertEquals(
            // The version is a constant so a bump cannot leave this assertion behind: r370 bumped it to 2 and
            // this line still said 1, which is exactly the failure this form prevents.
            "MULTIAI-INDEX\t" + TranscriptLibrary.INDEX_VERSION,
            indexFile(dir).readLines().first()
        )
        // And the last line counts the captures, which is what a half-written index fails.
        assertEquals("E\t1", indexFile(dir).readLines().last())
    }

    @Test
    fun anUnchangedCaptureIsNotReadAgain() {
        val dir = tempDir()
        write(dir, "a.md", captureText())
        val first = TranscriptLibrary.load(dir)
        assertEquals(1, first.reindexed)
        val second = TranscriptLibrary.load(dir)
        // Nothing was parsed the second time: the capture came out of the index.
        assertEquals(0, second.reindexed)
        assertEquals(1, second.reused)
        assertEquals(
            TranscriptLibrary.turnText(first.captures[0], first.captures[0].turns[0]),
            TranscriptLibrary.turnText(second.captures[0], second.captures[0].turns[0])
        )
    }

    @Test
    fun anUnchangedFileIsNotEvenOpened() {
        val dir = tempDir()
        val file = write(dir, "a.md", captureText())
        val first = TranscriptLibrary.load(dir)
        assertEquals(1, first.reindexed)
        // Take the read permission away and leave size and mtime alone: if the second open reads the file it cannot
        // parse it and the capture disappears or is counted unreadable. It does neither, which is the proof that the
        // file was not opened at all.
        val size = file.length()
        val modified = file.lastModified()
        assumeTrue("this filesystem/user cannot remove read permission", file.setReadable(false))
        try {
            val second = TranscriptLibrary.load(dir)
            assertEquals(0, second.reindexed)
            assertEquals(0, second.unreadable)
            assertEquals(1, second.reused)
            assertEquals(1, second.captures.size)
        } finally {
            file.setReadable(true)
        }
        assertEquals(size, file.length())
        assertEquals(modified, file.lastModified())
    }

    @Test
    fun aChangedCaptureIsReadAgain() {
        val dir = tempDir()
        val file = write(dir, "a.md", captureText())
        val first = TranscriptLibrary.load(dir)
        assertEquals(1, first.reindexed)
        // A different length is a different key, so the file is parsed again and the new text is what is indexed.
        file.writeText(captureText(turns = listOf(turn("user", "alpha quota, now much longer text"))))
        val second = TranscriptLibrary.load(dir)
        assertEquals(1, second.reindexed)
        assertEquals(0, second.reused)
        assertTrue(TranscriptLibrary.turnText(second.captures[0], second.captures[0].turns[0]).orEmpty().contains("much longer text"))
    }

    @Test
    fun aNewCaptureIsIndexedAndTheOldOneIsReused() {
        val dir = tempDir()
        write(dir, "a.md", captureText(title = "First"))
        assertEquals(1, TranscriptLibrary.load(dir).reindexed)
        write(dir, "b.md", captureText(title = "Second", timestampMs = now + 1_000L))
        val second = TranscriptLibrary.load(dir)
        assertEquals(2, second.captures.size)
        assertEquals(1, second.reindexed)
        assertEquals(1, second.reused)
        // Newest first, from the header's own timestamp.
        assertEquals(listOf("Second", "First"), second.captures.map { it.title })
    }

    @Test
    fun aDeletedCaptureLeavesTheIndex() {
        val dir = tempDir()
        write(dir, "a.md", captureText(title = "Stays"))
        val gone = write(dir, "b.md", captureText(title = "Goes", timestampMs = now + 1_000L))
        assertEquals(2, TranscriptLibrary.load(dir).captures.size)
        assertTrue(gone.delete())
        val after = TranscriptLibrary.load(dir)
        assertEquals(1, after.captures.size)
        assertEquals("Stays", after.captures[0].title)
        // The record for the deleted file is gone from the index, not merely ignored.
        assertFalse(indexFile(dir).readText().contains("b.md"))
    }

    @Test
    fun aCorruptIndexIsRebuiltRatherThanTrusted() {
        val dir = tempDir()
        write(dir, "a.md", captureText())
        TranscriptLibrary.load(dir)
        indexFile(dir).writeText("not an index\nat all\n")
        val rebuilt = TranscriptLibrary.load(dir)
        assertTrue(rebuilt.rebuilt)
        assertEquals(1, rebuilt.reindexed)
        assertEquals(1, rebuilt.captures.size)
        // And the answer is the real one, which is the point: a corrupt index never becomes a wrong search.
        assertTrue(TranscriptLibrary.search(rebuilt, "alpha").matches.isNotEmpty())
    }

    @Test
    fun aTruncatedIndexIsRebuilt() {
        val dir = tempDir()
        write(dir, "a.md", captureText())
        TranscriptLibrary.load(dir)
        // Drop the end marker: this is what an interrupted write used to leave behind.
        val lines = indexFile(dir).readLines().dropLast(1)
        indexFile(dir).writeText(lines.joinToString("\n") + "\n")
        val rebuilt = TranscriptLibrary.load(dir)
        assertTrue(rebuilt.rebuilt)
        assertEquals(1, rebuilt.reindexed)
        assertEquals(1, rebuilt.captures.size)
    }

    @Test
    fun anIndexFromAnotherVersionIsRebuilt() {
        val dir = tempDir()
        write(dir, "a.md", captureText())
        TranscriptLibrary.load(dir)
        val lines = indexFile(dir).readLines().toMutableList()
        lines[0] = "MULTIAI-INDEX\t99"
        indexFile(dir).writeText(lines.joinToString("\n") + "\n")
        val rebuilt = TranscriptLibrary.load(dir)
        assertTrue(rebuilt.rebuilt)
        assertEquals(1, rebuilt.reindexed)
    }

    @Test
    fun everyFieldSurvivesTheIndex() {
        val dir = tempDir()
        // A body with the three characters the index has to escape, and a header without an extracted time.
        val tricky = "line one\twith a tab\nline two with a backslash \\ and a newline"
        val text = buildString {
            appendLine("# Escapes")
            appendLine()
            appendLine("- **Provider**: Claude")
            appendLine("- **Source URL**: https://claude.ai/chat/7")
            appendLine("- **Messages**: 1")
            appendLine()
            appendLine("---")
            appendLine()
            appendLine("### Turn 1")
            appendLine()
            appendLine("**User**")
            appendLine()
            appendLine(tricky)
        }
        write(dir, "a.md", text)
        val first = TranscriptLibrary.load(dir)
        assertEquals(1, first.captures.size)
        // The second open takes every field from the index, so anything the writer forgot comes back wrong here.
        val second = TranscriptLibrary.load(dir)
        assertEquals(1, second.reused)
        val capture = second.captures[0]
        assertEquals("Escapes", capture.title)
        assertEquals("Claude", capture.provider)
        assertEquals("https://claude.ai/chat/7", capture.sourceUrl)
        assertNull(capture.extractedAtEpochMs)
        assertEquals(1, capture.declaredMessageCount)
        assertEquals(1, capture.turns.size)
        assertEquals("user", capture.turns[0].role)
        // The heading line is the line `### Turn 1` sits on, read out of the text rather than counted by hand.
        assertEquals(
            text.split('\n').indexOfFirst { it.trim() == "### Turn 1" } + 1,
            capture.turns[0].headingLine
        )
        assertEquals(tricky, TranscriptLibrary.turnText(capture, capture.turns[0]))
        assertEquals(first.captures[0], second.captures[0])
    }

    @Test
    fun aSecondOpenWithNothingChangedLeavesTheIndexAlone() {
        val dir = tempDir()
        write(dir, "a.md", captureText())
        TranscriptLibrary.load(dir)
        val before = indexFile(dir).readText()
        TranscriptLibrary.load(dir)
        assertEquals(before, indexFile(dir).readText())
    }

    @Test
    fun theCapOnIndexedCapturesStillBitesAndSaysSo() {
        val dir = tempDir()
        write(dir, "a.md", captureText(title = "A"))
        write(dir, "b.md", captureText(title = "B", timestampMs = now + 1_000L))
        write(dir, "c.md", captureText(title = "C", timestampMs = now + 2_000L))
        val capped = TranscriptLibrary.load(dir, maxCaptures = 2)
        assertEquals(2, capped.captures.size)
        assertEquals(2, capped.cappedAt)
        assertTrue(
            TranscriptLibrary.search(capped, "alpha").sentence()
                .contains("Only the newest 2 captures are indexed")
        )
    }

    @Test
    fun aFileThatCannotBeReadIsCountedAndTheSentenceSaysSo() {
        // The sentence half is a value, so it holds whatever the filesystem does.
        val result = TranscriptLibrary.search(
            TranscriptLibrary.Index(emptyList(), cappedAt = null, unreadable = 1),
            query = "alpha"
        )
        assertTrue(result.sentence(), result.sentence().contains("1 file could not be read"))
        assertTrue(
            TranscriptLibrary.search(
                TranscriptLibrary.Index(emptyList(), cappedAt = null, unreadable = 3),
                query = "alpha"
            ).sentence().contains("3 files could not be read")
        )
        assertFalse(
            TranscriptLibrary.search(TranscriptLibrary.Index(emptyList(), cappedAt = null), "alpha")
                .sentence().contains("could not be read")
        )

        // And the counter half, when this filesystem lets a file be unreadable at all.
        val dir = tempDir()
        val blocked = write(dir, "b.md", captureText(title = "Blocked"))
        assumeTrue("this filesystem/user cannot remove read permission", blocked.setReadable(false))
        try {
            val loaded = TranscriptLibrary.load(dir)
            assertEquals(1, loaded.unreadable)
            assertEquals(0, loaded.captures.size)
        } finally {
            blocked.setReadable(true)
        }
    }
}
