package com.multiai.browser

import com.multiai.browser.data.export.TranscriptLibrary
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r374: what the endpoint merge does with pages that are not clean.
 *
 * r360's merge kept a turn once by `role` plus the first 120 characters of its first segment. That key is wrong in
 * both directions, and each direction is a silent wrong capture rather than a failure:
 *
 * - two different turns that begin the same way collapse into one, so the capture is short by a turn and nothing
 *   says so - the header count is built from the merged list, so it agrees with the body either way;
 * - a turn cut at a page boundary whose visible fragment is shorter than 120 characters has a different key from the
 *   whole turn, so the capture holds it twice.
 *
 * These tests pin the identity rule that replaces it: the whole turn, plus a prefix rule for the boundary cut that
 * only applies between the last turn kept and the first turn of the next page.
 *
 * Fixtures are a few kilobytes, so this runs in one 2 GB daemon.
 */
class PageMergeIdentityTest {

    private fun message(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    /** Two turns that share more than their first 120 characters and then differ. */
    private fun sharedPrefix(letter: String): String =
        "def handler(request):\n    # the same opening comment for both answers, long enough to fill the key " +
            "that used to be taken\n    " + letter.repeat(40)

    @Test
    fun twoTurnsThatBeginTheSameWayAreBothKept() {
        val first = message("assistant", sharedPrefix("a"))
        val second = message("assistant", sharedPrefix("b"))
        // The old key was the first 120 characters of the first segment; these two share well past that.
        assertEquals(
            first.segments.first().content.take(120),
            second.segments.first().content.take(120)
        )
        // Newest page first, as the reader produces them.
        val merged = PageDataLayer.mergePages(listOf(listOf(second), listOf(first)))
        assertEquals(2, merged.size)
        assertEquals(listOf(sharedPrefix("a"), sharedPrefix("b")), merged.map { it.segments.first().content })
    }

    @Test
    fun aTurnCutAtThePageBoundaryIsKeptOnceWithTheLongerText() {
        val full = "the answer that was still being written when the page ended, and it continues here: " +
            "and here is the rest of it, which the next page shows in full."
        val fragment = full.take(60)
        assertTrue(fragment.length < 120)
        // The older page holds the turn in full; the newer page starts with its first sixty characters.
        val older = listOf(message("user", "an earlier question"), message("assistant", full))
        val newer = listOf(message("assistant", fragment), message("user", "a later question"))
        val merged = PageDataLayer.mergePages(listOf(newer, older))
        assertEquals(3, merged.size)
        assertEquals(1, merged.count { it.segments.first().content == full })
        assertEquals(0, merged.count { it.segments.first().content == fragment })
        // It keeps the position it already had: the boundary turn stays between the two questions.
        assertEquals(
            listOf("an earlier question", full, "a later question"),
            merged.map { it.segments.first().content }
        )
    }

    @Test
    fun aShortPrefixIsNotAStraddle() {
        // Two real turns where one happens to start with the other. Merging these would lose a turn, which is the
        // failure the length guard exists to prevent.
        val older = listOf(message("assistant", "Yes"))
        val newer = listOf(message("assistant", "Yes, and here is why the quota resets at midnight."))
        val merged = PageDataLayer.mergePages(listOf(newer, older))
        assertEquals(2, merged.size)
    }

    @Test
    fun aPageThatArrivedTwiceAddsNothing() {
        val page = listOf(message("user", "the question"), message("assistant", "the answer"))
        val merged = PageDataLayer.mergePages(listOf(page, page))
        assertEquals(2, merged.size)
        // And the same page twice around an older one does not duplicate the older page either.
        val older = listOf(message("user", "an older question"))
        assertEquals(3, PageDataLayer.mergePages(listOf(page, older, page)).size)
    }

    @Test
    fun aPageThatRepeatsSomeTurnsKeepsTheNewOnesInOrder() {
        val shared = message("assistant", "the answer both pages carry")
        val older = listOf(message("user", "older question"), shared)
        val newer = listOf(shared, message("user", "newer question"))
        val merged = PageDataLayer.mergePages(listOf(newer, older))
        assertEquals(
            listOf("older question", "the answer both pages carry", "newer question"),
            merged.map { it.segments.first().content }
        )
    }

    @Test
    fun theHeaderCountAgreesWithTheTurnsAfterAMerge() {
        val shared = message("assistant", "the answer both pages carry")
        val older = listOf(message("user", "older question"), shared)
        val newer = listOf(shared, message("user", "newer question"))
        val merged = PageDataLayer.mergePages(listOf(newer, older))
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app/8",
            pageTitle = "A merged conversation",
            messages = merged,
            timestampMs = 1_769_500_000_000L
        )
        // The count in the header and the turns in the body come from the same list, so they agree - which is why a
        // wrong merge is silent: nothing can flag a file that is internally consistent.
        assertEquals(3, markdown.split("### Turn ").size - 1)
        val dir = File(System.getProperty("java.io.tmpdir"), "multiai-merge-" + System.nanoTime())
        assertTrue(dir.mkdirs())
        val file = File(dir, "merged.md")
        file.writeText(markdown, Charsets.UTF_8)
        val capture = TranscriptLibrary.parse(file.absolutePath, markdown)!!
        assertEquals(3, capture.declaredMessageCount)
        assertEquals(3, capture.turns.size)
        assertFalse(TranscriptLibrary.isIncomplete(capture))
    }
}
