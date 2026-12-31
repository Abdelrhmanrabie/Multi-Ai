package com.multiai.browser

import com.multiai.browser.scraper.CaptureOutcome
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.PageDataLayer
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r360: the 200-message read - where the number comes from, and what happens to a conversation larger than one page.
 *
 * The Gemini read-conversation request asks for 1000 turns (`[cid, 1000, null, 1, ...]`); the server answers with
 * 100 turns, which is 200 messages. The app read the first frame of that response and nothing else, so a very large
 * chat came back as its last page. These tests pin the merge rule, the page-boundary rule and the sentence.
 *
 * They do not build a Gemini payload fixture: its shape is positional and a fixture I got wrong would produce an
 * empty list and a red build rather than a real assertion. The rules below are the parts that can be pinned
 * without a recorded payload, and the report says so.
 */
class GeminiPageMergeTest {

    private fun message(role: String, text: String) = ExtractedMessage(
        role = role,
        segments = listOf(TranscriptSegment(type = "text", language = "", content = text))
    )

    @Test
    fun twoPagesAreJoinedOldestFirst() {
        // Pages arrive newest first, so page B (older) comes before page A in the reading order.
        val pageA = listOf(message("user", "newest question"), message("assistant", "newest answer"))
        val pageB = listOf(message("user", "oldest question"), message("assistant", "oldest answer"))
        val merged = PageDataLayer.mergePages(listOf(pageA, pageB))
        assertEquals(
            listOf("oldest question", "oldest answer", "newest question", "newest answer"),
            merged.map { it.segments.first().content }
        )
        assertEquals(4, merged.size)
    }

    @Test
    fun aMessageThatAppearsInTwoPagesIsKeptOnce() {
        val overlap = message("assistant", "the answer that straddles the boundary")
        val pageA = listOf(message("user", "later question"), overlap)
        val pageB = listOf(overlap, message("user", "earlier question"))
        val merged = PageDataLayer.mergePages(listOf(pageA, pageB))
        assertEquals(3, merged.size)
        assertEquals(1, merged.count { it.segments.first().content == "the answer that straddles the boundary" })
    }

    @Test
    fun aSinglePageIsUnchanged() {
        val page = listOf(message("user", "q"), message("assistant", "a"))
        assertEquals(page, PageDataLayer.mergePages(listOf(page)))
        assertEquals(emptyList<ExtractedMessage>(), PageDataLayer.mergePages(emptyList()))
    }

    @Test
    fun aReadThatStopsOnThePageBoundaryIsNamedWithTheRealNumbers() {
        // 100 turns of a Gemini read is 200 messages; that is the number the phone reported.
        assertTrue(PageDataLayer.looksLikeOnePage("gemini", 200))
        assertFalse(PageDataLayer.looksLikeOnePage("gemini", 198))
        assertFalse(PageDataLayer.looksLikeOnePage("gemini", 402))
        // Another provider's 200 is just 200 messages, not a page boundary.
        assertFalse(PageDataLayer.looksLikeOnePage("claude", 200))
        assertEquals(200, PageDataLayer.GEMINI_PAGE_MESSAGES)
    }

    @Test
    fun theSentenceSaysWhatWasReadAndThatItIsOnePage() {
        assertEquals(
            "Read 200 messages from Gemini, which is one full page of its history. The older messages were not " +
                "read: this build cannot ask this provider for the next page, so use scroll mode for the whole " +
                "conversation.",
            CaptureOutcome.onePageMessage("Gemini", 200)
        )
        // It must not claim a total it does not know.
        assertFalse(CaptureOutcome.onePageMessage("Gemini", 200).contains("of 6"))
    }
}
