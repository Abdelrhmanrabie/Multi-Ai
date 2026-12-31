package com.multiai.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r332: the licence record, checked against itself.
 *
 * The clone is not available at build time, so this test pins what the tree can prove on its own: the NOTICE's
 * licence for each project, the absence of the corrected wrong claim anywhere in the sources, and the presence of
 * the gap section that names the projects the code cites without an entry.
 */
class LicenceClaimsTest {

    private fun notice(): String {
        // The unit-test working directory is the app module, so the repo-root NOTICE is one level up.
        val candidates = listOf(File("NOTICE"), File("../NOTICE"), File("../../NOTICE"))
        val file = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("NOTICE not found from ${File(".").absolutePath}; tried $candidates")
        return file.readText()
    }

    private fun sources(): List<File> {
        val root = File("src/main/java")
        return root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
    }

    @Test
    fun theNoticeRecordsHarSchemaAsIsc() {
        val lines = notice().lines()
        val start = lines.indexOfFirst { it.trim() == "har-schema" }
        assertTrue("the NOTICE must have a har-schema entry", start >= 0)
        val line = lines.drop(start).first { it.trimStart().startsWith("licence ") }
        assertTrue("har-schema is ISC in the NOTICE: $line", line.contains("ISC"))
        assertFalse("and never MIT: $line", line.contains("MIT"))
    }

    @Test
    fun noSourceClaimsHarSchemaIsMit() {
        val offenders = sources().filter { file ->
            file.readText().lineSequence().any { line ->
                line.contains("har-schema") && line.contains("MIT")
            }
        }.map { it.path }
        assertTrue("a har-schema line must not say MIT: $offenders", offenders.isEmpty())
    }

    @Test
    fun theHarExportCommentNamesIscAndQuotesTheLicenceLine() {
        val text = File("src/main/java/com/multiai/browser/scraper/HarExport.kt").readText()
        // KDoc wraps, so compare on a single-spaced copy of the comment text.
        val flat = text.lineSequence().joinToString(" ") { it.trimStart().removePrefix("*").trim() }
            .replace(Regex("\\s+"), " ")
        assertTrue("the comment must name har-schema as ISC", flat.contains("`har-schema` (ISC"))
        assertTrue(
            "and quote the ISC grant: $flat",
            flat.contains("Permission to use, copy, modify, and/or distribute this software for any purpose")
        )
    }

    /**
     * r333 closed the gap this test was written for: the three projects now have entries of their own, so the
     * assertion moved from "the gap is named" to "the record says what happened to it". Kept rather than
     * deleted, because the sentence is the only place that says which round closed it.
     */
    @Test
    fun theNoticeSaysWhereTheGapProjectsStand() {
        val notice = notice()
        for (project in listOf("aihub", "MoveChat", "ai-chat-exporter")) {
            assertTrue("$project must be named in the NOTICE", notice.contains(project))
        }
        assertTrue(
            "the Notes must say the gap was closed in r333",
            notice.replace(Regex("\\s+"), " ").contains("brought into their existing entries in r333")
        )
    }
}
