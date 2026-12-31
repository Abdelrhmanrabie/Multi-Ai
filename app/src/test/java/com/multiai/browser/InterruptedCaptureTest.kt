package com.multiai.browser

import com.multiai.browser.data.export.AtomicFileWrite
import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r372: a capture that stopped being written must not read as a complete one.
 *
 * A transcript is written header-first, and the header carries the message count. A write that is cut off - the
 * process killed, the disk full, a 12 MB conversation and no room for it - leaves a file whose header claims the whole
 * conversation and whose body stops part way. That file is valid Markdown, it parses, and until this round it was
 * listed and searched exactly like a complete capture. Two things are tested here: the check that notices, and the
 * write that stops such a file existing in the first place.
 *
 * Fixtures are kilobytes, not megabytes, so this runs in one 2 GB daemon.
 */
class InterruptedCaptureTest {

    private val now = 1_769_000_000_000L

    private fun turn(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun captureText(turns: List<ExtractedMessage>): String {
        val header = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/5",
            pageTitle = "A very long conversation",
            messageCount = turns.size,
            timestampMs = now
        )
        return header + turns.mapIndexed { index, message ->
            TranscriptExtractor.formatTurnBlock(index, message)
        }.joinToString("")
    }

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-integrity-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        return dir
    }

    /** A capture cut off in the middle: the header is the writer's, the body stops before the third turn. */
    private fun interruptedCapture(dir: File, turns: Int = 4): TranscriptLibrary.Capture? {
        val full = captureText((1..turns).map { turn("user", "turn " + it + " says quota") })
        val cut = full.indexOf("### Turn 3").takeIf { it > 0 } ?: full.length
        val file = File(dir, "interrupted.md")
        file.writeText(full.substring(0, cut), Charsets.UTF_8)
        return TranscriptLibrary.parse(file.absolutePath, full.substring(0, cut))
    }

    @Test
    fun aHeaderThatClaimsMoreTurnsThanTheFileHoldsIsIncomplete() {
        val capture = interruptedCapture(tempDir())
        assertNotNull(capture)
        capture!!
        // The header still claims four turns; the body holds two.
        assertEquals(4, capture.declaredMessageCount)
        assertEquals(2, capture.turns.size)
        assertTrue(TranscriptLibrary.isIncomplete(capture))
    }

    @Test
    fun aCaptureThatWasWrittenToTheEndIsNotIncomplete() {
        val dir = tempDir()
        val text = captureText((1..4).map { turn("user", "turn " + it + " says quota") })
        val file = File(dir, "complete.md")
        file.writeText(text, Charsets.UTF_8)
        val capture = TranscriptLibrary.parse(file.absolutePath, text)!!
        assertEquals(4, capture.declaredMessageCount)
        assertEquals(4, capture.turns.size)
        assertFalse(TranscriptLibrary.isIncomplete(capture))
    }

    @Test
    fun aHeaderWithNoCountClaimsNothing() {
        // A file with a title and one turn but no `- **Messages**: ` line is not called incomplete: it promised no
        // number, so there is no promise to break.
        val dir = tempDir()
        val text = "# A chat\n\n### Turn 1\n\n**User**\n\nhello quota\n"
        val file = File(dir, "nocount.md")
        file.writeText(text, Charsets.UTF_8)
        val capture = TranscriptLibrary.parse(file.absolutePath, text)!!
        assertEquals(0, capture.declaredMessageCount)
        assertEquals(1, capture.turns.size)
        assertFalse(TranscriptLibrary.isIncomplete(capture))
    }

    @Test
    fun theSearchSentenceSaysACaptureIsIncomplete() {
        val dir = tempDir()
        val capture = interruptedCapture(dir)!!
        val index = TranscriptLibrary.Index(listOf(capture), cappedAt = null)
        val result = TranscriptLibrary.search(index, "quota")
        // It is still searchable - hiding it would lose what did get written - and the sentence says it is short.
        assertEquals(2, result.matches.size)
        assertTrue(result.sentence(), result.sentence().contains("1 saved capture is incomplete"))
        assertEquals(1, result.incomplete)
    }

    @Test
    fun aCompleteSearchSaysNothingAboutIncompleteness() {
        val dir = tempDir()
        val text = captureText((1..2).map { turn("user", "turn " + it + " says quota") })
        val file = File(dir, "complete.md")
        file.writeText(text, Charsets.UTF_8)
        val capture = TranscriptLibrary.parse(file.absolutePath, text)!!
        val result = TranscriptLibrary.search(TranscriptLibrary.Index(listOf(capture), null), "quota")
        assertFalse(result.sentence(), result.sentence().contains("incomplete"))
        assertEquals(0, result.incomplete)
    }

    @Test
    fun anInterruptedWriteLeavesTheOldFileExactlyAsItWas() {
        val dir = tempDir()
        val target = File(dir, "transcript.md")
        assertTrue(AtomicFileWrite.write(target, "the old capture"))
        assertEquals("the old capture", target.readText())
        // Make the temporary path unusable by turning it into a directory: the write cannot even start.
        val blocked = File(dir, target.name + AtomicFileWrite.TEMP_SUFFIX)
        assertTrue(blocked.mkdirs())
        val wrote = AtomicFileWrite.write(target, "the new capture that never lands")
        assertFalse(wrote)
        // The target is untouched, which is the whole point: no half file where a complete one belongs.
        assertEquals("the old capture", target.readText())
        // The temporary path is gone afterwards: a failed write cleans up after itself, so this asserts the
        // cleanup rather than deleting the directory the test made (which is already gone).
        assertFalse(blocked.exists())
    }

    @Test
    fun aWriteThatSucceedsReplacesTheFileAndLeavesNoTemporaryBehind() {
        val dir = tempDir()
        val target = File(dir, "transcript.md")
        target.writeText("first version")
        assertTrue(AtomicFileWrite.write(target, "second version"))
        assertEquals("second version", target.readText())
        assertNull(dir.listFiles()?.firstOrNull { it.name.endsWith(AtomicFileWrite.TEMP_SUFFIX) })
        assertEquals(listOf("transcript.md"), dir.listFiles()?.map { it.name }?.sorted())
    }
}
