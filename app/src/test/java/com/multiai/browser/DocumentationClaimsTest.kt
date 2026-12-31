package com.multiai.browser

import com.multiai.browser.data.export.TermSketch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r383: the documentation claims a test can check.
 *
 * Rounds r375 to r382 each changed what something means, and each corrected the sentences it made false in its own
 * patch. What is left is the class of claim a test can hold to: a line number the NOTICE cites in one of our files, a
 * size a KDoc states, and a cost sentence a later round made false. Everything here reads a file, so every file is
 * located by walking up from the working directory rather than assuming a path (r332), and prose is normalised before
 * it is asserted, because it wraps.
 *
 * What this cannot check, and does not pretend to: that a sentence is true. It checks that a number matches the
 * constant beside it and that a citation points at a line that exists.
 */
class DocumentationClaimsTest {

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "NOTICE").isFile || File(dir, "app/NOTICE").isFile) return dir
            dir = dir.parentFile
        }
        throw AssertionError("no NOTICE above " + System.getProperty("user.dir"))
    }

    private fun notice(): File {
        val root = repoRoot()
        val top = File(root, "NOTICE")
        return if (top.isFile) top else File(root, "app/NOTICE")
    }

    /** A file of ours, by the path the NOTICE cites: relative to the app's source root. */
    private fun ourSource(relative: String): File? {
        val root = repoRoot()
        return listOf(
            File(root, "app/src/main/java/com/multiai/browser/" + relative),
            File(root, "src/main/java/com/multiai/browser/" + relative)
        ).firstOrNull { it.isFile }
    }

    private fun ourFile(relative: String): File =
        ourSource(relative) ?: throw AssertionError("no source file $relative under ${repoRoot().absolutePath}")

    private fun flat(text: String) = text.replace(Regex("\\s+"), " ")

    @Test
    fun everyCitationOfOneOfOurFilesPointsAtALineThatExists() {
        val citations = Regex("([A-Za-z0-9_./-]+\\.kt):(\\d+(?:-\\d+)?(?:,\\d+(?:-\\d+)?)*)")
            .findAll(notice().readText())
            .map { it.groupValues[1] to it.groupValues[2] }
            .toList()

        var checked = 0
        for ((path, where) in citations) {
            // A citation that names another project's Kotlin file is not ours to resolve here: the NOTICE cites the
            // clones' own paths for those, and they are not in this tree.
            val file = ourSource(path) ?: continue
            checked++
            val lines = file.readText().split("\n").size
            for (part in where.split(",")) {
                for (line in part.split("-").map { it.toInt() }) {
                    assertTrue(
                        "$path:$line is beyond the end of the file, which has $lines lines",
                        line in 1..lines
                    )
                }
            }
        }
        // r390: the NOTICE cites paths, not line numbers, because a line number survives every round that moves the
        // file and then points at the wrong code - which is how it came to cite a parameter list as an attribution.
        // NoticeEntriesTest now fails if a named path is not a file in this tree, so the guard this assertion was
        // written for is kept and made stronger: what it still has to prove is that the NOTICE names our side at
        // all, and not only the projects it was taken from. Any citation that does carry a line is still resolved
        // above, so a future one cannot point past the end of a file.
        val named = Regex("([A-Za-z0-9_./-]+\\.kt)")
            .findAll(notice().readText())
            .map { it.groupValues[1] }
            .filter { ourSource(it) != null }
            .toSet()
        assertTrue(
            "the NOTICE must name at least four of our files, and named ${named.size} (with $checked line " +
                "citations resolved)",
            named.size >= 4
        )
    }

    @Test
    fun theSketchDocStatesTheSizeTheCodeUses() {
        val doc = flat(ourFile("data/export/TermSketch.kt").readText())
        val stated = Regex("([0-9][0-9,]*) bits").find(doc)?.groupValues?.get(1)?.replace(",", "")?.toInt()

        assertEquals("the KDoc must state the size the code builds", TermSketch.BITS, stated)
        assertTrue("and the bytes that size comes to", doc.contains("one kilobyte"))
        assertEquals(1024, TermSketch.BITS / 8)
    }

    @Test
    fun theIndexDocNamesWhatTheRecordActuallyCarries() {
        val doc = flat(ourFile("data/export/TranscriptLibrary.kt").readText())

        // r376 put the file's own lost-pages note in the record and r379 the sketch; the sentence that lists the
        // record's fields has to carry both, or the next reader trusts a list that is short by two.
        assertTrue("the record's fields must include the note r376 added", doc.contains("lost-pages note"))
        assertTrue("and the sketch r379 added", doc.contains("term sketch"))
        assertFalse(
            "the r370 sentence that listed the fields without them must be gone",
            doc.contains("the header fields, and the declared message count.")
        )
    }

    @Test
    fun theCostDocNoLongerClaimsEveryCaptureIsRead() {
        val doc = flat(ourFile("data/export/TranscriptLibrary.kt").readText())

        // r379 made the sketch decide which captures are read, and r382 made that decision sound for partial words.
        // The cost paragraph was written in r370 and said a query that matches nothing reads every capture.
        assertFalse(
            "the r370 cost sentence is false since r379",
            doc.contains("because every capture has to be read to know")
        )
        assertTrue(
            "and the paragraph must say what actually happens",
            doc.contains("it is not every capture")
        )
    }
}
