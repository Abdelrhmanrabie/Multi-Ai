package com.multiai.browser

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r333: the three projects the code cites have real NOTICE entries.
 *
 * This test locates the NOTICE by walking up from the working directory instead of assuming a path (r332's
 * lesson), and normalises whitespace before asserting prose, because the entry text wraps.
 */
class NoticeEntriesTest {

    private fun noticeFile(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "NOTICE")
            if (candidate.isFile) return candidate
            val nested = File(dir, "app/NOTICE")
            if (nested.isFile) return nested
            dir = dir.parentFile
        }
        throw AssertionError("NOTICE not found above ${System.getProperty("user.dir")}")
    }

    private fun normalised(): String = noticeFile().readText().replace(Regex("\\s+"), " ")

    @Test
    fun everyCitedProjectHasAnEntryWithALicenceAndACommit() {
        val notice = normalised()
        for (expected in listOf(
            "aihub commit 521dd10aa9aec2cf5e5935bed377d48188f5bf13 licence GPL-3.0",
            "MoveChat commit aaa22af6a6d2cdb1a05886f95209a42e84bc0cfb licence MIT",
            "ai-chat-exporter commit 24cde81ce7a8fe63ea97165bbf6d7d20b925ffce licence MIT"
        )) {
            assertTrue("the NOTICE must carry: $expected", notice.contains(expected))
        }
    }

    /**
     * r390: the citations used to carry line numbers, and two rounds moved the files out from under them - the
     * NOTICE ended up pointing at a parameter list and calling it an attribution, which is the same class of
     * dishonesty as the sentence it replaced. A path is what the claim is about, so a path is what is cited, and
     * every path the NOTICE names has to be a file in the tree it ships with. A file that moves now fails here
     * instead of quietly citing the wrong lines.
     */
    @Test
    fun theEntriesPointAtOurFilesRatherThanTheClones() {
        val notice = normalised()
        for (ours in listOf(
            "data/catalog/ProviderCatalog.kt",
            "ui/components/ProviderServiceCard.kt",
            "scraper/AttachmentRotation.kt",
            "data/export/BulkExport.kt"
        )) {
            assertTrue("the entry must name our side: $ours", notice.contains(ours))
        }
        assertTrue(
            "the NOTICE must not cite a line number: they go stale and nothing checks them",
            !Regex("(?:data|scraper|ui|webview)/[A-Za-z0-9_/]+\\.kt:\\d").containsMatchIn(notice)
        )
    }

    @Test
    fun everyFileTheNoticeNamesIsInThisTree() {
        val cited = Regex("(?:data|scraper|ui|webview)/[A-Za-z0-9_/]+\\.kt")
            .findAll(normalised()).map { it.value }.toSet()
        assertTrue("the NOTICE names almost no files, which cannot be right", cited.size >= 10)
        val sources = sourceRoot()
        val missing = cited.filterNot { File(sources, it).isFile }
        assertTrue("the NOTICE names files that are not in this tree: $missing", missing.isEmpty())
    }

    /** The directory that holds `com/multiai/browser`, found by walking up from the working directory. */
    private fun sourceRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java")
            if (File(candidate, "com/multiai/browser").isDirectory) return File(candidate, "com/multiai/browser")
            val nested = File(dir, "src/main/java/com/multiai/browser")
            if (nested.isDirectory) return nested
            dir = dir.parentFile
        }
        throw AssertionError("the source root was not found above ${System.getProperty("user.dir")}")
    }
}
