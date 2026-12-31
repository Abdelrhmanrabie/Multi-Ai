package com.multiai.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r380: the archive's search runs on the library index, not on the library.
 *
 * Before this round the archive's search read every transcript file, on every keystroke, in a pass that cannot be
 * interrupted once it starts: 300 saved conversations meant about 12 MB of reads per character typed. It now waits for
 * a pause, loads the library index once, and asks each row's sketch whether its file could hold the words at all.
 *
 * The behaviour of the predicate is tested in `TranscriptSearchTest`; this file is the wiring, read from the screen
 * because a composable cannot be called from a JVM test. The assertions are on the archive's own function body, so a
 * `delay` or a `mayHold` anywhere else in the file does not satisfy them.
 */
class ArchiveSearchIndexTest {

    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "could not find $relative from ${root.absolutePath}; tried " +
                    candidates.joinToString { it.absolutePath }
            )
    }

    private fun flat(text: String) = text.replace(Regex("\\s+"), " ")

    /** One function's text, from its declaration to the next one at the same indentation. */
    private fun functionBody(source: String, name: String): String {
        val start = source.indexOf("fun " + name + "(")
        assertTrue("$name must exist in the file", start >= 0)
        val next = Regex("\\n {4}(private |internal |public )?(suspend )?fun ").find(source, start + 1)
        return source.substring(start, next?.range?.first ?: source.length)
    }

    private val archive: String
        get() = flat(
            functionBody(
                repoFile("src/main/java/com/multiai/browser/ui/BrowserScreen.kt").readText(),
                "SavedBriefsArchiveDialog"
            )
        )

    @Test
    fun theArchiveSearchWaitsForAPauseInTyping() {
        assertTrue(
            "the archive must debounce: without it every character starts its own pass over the library",
            archive.contains("delay(250L)")
        )
    }

    @Test
    fun theArchiveSearchAsksTheIndexWhichFilesToRead() {
        assertTrue(
            "the archive must build its candidate test from the library index",
            archive.contains("TranscriptSearch.sketchesOf(")
        )
        assertTrue(
            "and pass it to the filter, so a row the sketch rejects is never read",
            archive.contains("mayHold = TranscriptSearch.mayHold(sketches, needle)")
        )
    }

    @Test
    fun theArchiveSearchNoLongerReadsEveryRowWithoutATest() {
        // The shape before this round: the filter called with a body reader and no candidate test at all.
        assertFalse(
            "the three-argument call is what read the whole library per keystroke",
            archive.contains("TranscriptSearch.filter(filteredTranscripts, needle) {")
        )
    }
}
