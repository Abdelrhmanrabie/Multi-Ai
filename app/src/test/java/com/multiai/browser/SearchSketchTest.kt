package com.multiai.browser

import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r379: the sketch decides which captures are read, and never which captures match.
 *
 * The search still streams a capture and matches line by line; the sketch only says whether a capture can be skipped.
 * So the tests here are about two things: the answer is identical with the sketch and without it, and the skip is real
 * (a query of absent words reads almost nothing, and since r382 never a capture that holds part of a word).
 *
 * The one case that could go wrong is a capture that changed after the index was written: its sketch describes text
 * the file no longer holds, so it must never be skipped on that sketch. That is the test that fails if the guard is
 * dropped.
 *
 * Fixtures are captures of two or three turns, kilobytes.
 */
class SearchSketchTest {

    private val now = 1_769_000_000_000L

    private fun message(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    private fun captureText(title: String, turns: List<Pair<String, String>>): String {
        val messages = turns.map { (role, text) -> message(role, text) }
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
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-sketch-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        return dir
    }

    private fun write(dir: File, name: String, text: String): File {
        val file = File(dir, name)
        file.writeText(text, Charsets.UTF_8)
        return file
    }

    /** A library of three captures, each with one turn that holds its own word and one that holds a shared word. */
    private fun library(): File {
        val dir = tempDir()
        write(
            dir,
            "alpha.md",
            captureText(
                "Alpha",
                listOf("user" to "the quota ran out", "assistant" to "raise the limit for alpha")
            )
        )
        write(
            dir,
            "beta.md",
            captureText(
                "Beta",
                listOf("user" to "a different question", "assistant" to "an answer about beta")
            )
        )
        write(
            dir,
            "gamma.md",
            captureText(
                "Gamma",
                listOf("user" to "quota timeout story", "assistant" to "that is the gamma case")
            )
        )
        return dir
    }

    private fun keys(result: TranscriptLibrary.Result) =
        result.matches.map { match -> File(match.capture.path).name to match.turn.index }

    private fun withoutSketches(index: TranscriptLibrary.Index) =
        TranscriptLibrary.Index(index.captures.map { it.copy(sketch = null) }, index.cappedAt)

    // ── the answer does not change ──────────────────────────────────────────────────────────────

    @Test
    fun theSketchChangesTheWorkNotTheAnswer() {
        val index = TranscriptLibrary.load(library())
        val plain = withoutSketches(index)

        for (query in listOf("quota", "beta", "nothingmatchesthis", "\"quota timeout\"", "quota limit")) {
            val withSketch = TranscriptLibrary.search(index, query)
            val without = TranscriptLibrary.search(plain, query)
            assertEquals("the answer must not depend on the sketch: " + query, keys(without), keys(withSketch))
        }
    }

    @Test
    fun aPhraseQueryStillMatches() {
        val index = TranscriptLibrary.load(library())
        val result = TranscriptLibrary.search(index, "\"quota timeout\"")

        // The phrase is in one turn of one capture, and the sketch let that capture through because it holds both of
        // the phrase's words. Nothing is lost by indexing words rather than phrases.
        assertEquals(listOf("gamma.md" to 0), keys(result))
        assertEquals(2, result.skipped)
    }

    @Test
    fun aQueryOfAbsentWordsReadsNoCaptureAtAll() {
        val index = TranscriptLibrary.load(library())
        val result = TranscriptLibrary.search(index, "zebra unrelated nonsense")

        assertTrue(result.matches.isEmpty())
        // A Bloom filter may pass a capture by chance, which costs a read and never an answer, so the bound leaves room
        // for one. Without the sketch nothing is skipped at all, which is the revert this test catches.
        assertTrue("skipped " + result.skipped + " of " + index.captures.size, result.skipped >= 2)
    }

    // ── the skip is real, and the index carries what it needs ───────────────────────────────────

    @Test
    fun theIndexCarriesTheSketchAcrossOpens() {
        val dir = library()
        val first = TranscriptLibrary.load(dir)
        val second = TranscriptLibrary.load(dir)

        assertEquals(3, second.reused)
        assertEquals(3, second.captures.size)
        for (index in second.captures.indices) {
            val carried = second.captures[index].sketch
            assertNotNull("the sketch must survive the index", carried)
            // Byte for byte the same sketch the file produced, which is what makes the second open's skips as safe as
            // the first's.
            assertEquals(first.captures[index].sketch!!.encode(), carried!!.encode())
        }
    }

    @Test
    fun aChangedFileIsNeverSkippedOnAStaleSketch() {
        val dir = library()
        val index = TranscriptLibrary.load(dir)
        // The index now says alpha holds "quota" and "alpha" but not "zebra".
        assertEquals(0, TranscriptLibrary.search(index, "zebra").matches.size)

        // The file changes: the same path now holds a word the index's sketch never saw.
        write(
            dir,
            "alpha.md",
            captureText(
                "Alpha",
                listOf("user" to "the zebra appeared", "assistant" to "raise the limit for alpha")
            )
        )

        val result = TranscriptLibrary.search(index, "zebra")

        // A stale sketch must never decide a skip: the file is re-read and the new word is found.
        assertEquals(listOf("alpha.md" to 0), keys(result))
        assertEquals(1, result.reRead)
    }

    @Test
    fun anIndexThatCannotCarryASketchIsRebuilt() {
        val dir = library()
        val captureFile = File(dir, "alpha.md")
        // This build's version line, but the record shape from before the sketch: ten fields, no sketch.
        val oldRecord = listOf(
            "C",
            captureFile.absolutePath,
            captureFile.length().toString(),
            captureFile.lastModified().toString(),
            "",
            "Gemini",
            "Alpha",
            "2",
            "https://gemini.google.com/app/1",
            ""
        ).joinToString("\t")
        write(
            dir,
            TranscriptLibrary.INDEX_FILE_NAME,
            "MULTIAI-INDEX\t" + TranscriptLibrary.INDEX_VERSION + "\n" + oldRecord + "\nE\t1\n"
        )

        val index = TranscriptLibrary.load(dir)

        assertTrue("an index that cannot carry a sketch must be rebuilt", index.rebuilt)
        assertEquals(3, index.captures.size)
        for (capture in index.captures) {
            assertNotNull("a rebuilt index carries a sketch for every capture", capture.sketch)
        }
    }
}
