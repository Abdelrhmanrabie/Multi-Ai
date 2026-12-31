package com.multiai.browser

import com.multiai.browser.data.export.Broadcast
import com.multiai.browser.data.export.BroadcastResult
import com.multiai.browser.data.export.BroadcastTarget
import com.multiai.browser.data.settings.BookmarkCodec
import com.multiai.browser.data.settings.ConversationBookmark
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationBookmarksAndBroadcastMetricsTest {

    @Test
    fun bookmarkCodecRoundTripsAndDeduplicatesByUrl() {
        val bm1 = ConversationBookmark(
            id = "bm_1",
            providerId = "chatgpt",
            providerLabel = "ChatGPT #1",
            title = "Architecture notes",
            url = "https://chatgpt.com/c/abc-123",
            createdAtMs = 1000L
        )
        val bm2 = ConversationBookmark(
            id = "bm_2",
            providerId = "chatgpt",
            providerLabel = "ChatGPT #1",
            title = "Architecture notes (renamed)",
            url = "https://chatgpt.com/c/abc-123",
            createdAtMs = 2000L
        )
        val merged = BookmarkCodec.upsert(listOf(bm1), bm2)
        assertEquals(1, merged.size)
        assertEquals("Architecture notes (renamed)", merged[0].title)

        val decoded = BookmarkCodec.decode(BookmarkCodec.encode(merged))
        assertEquals(merged, decoded)
    }

    @Test
    fun broadcastRunIdentifiesFastestAnsweredTab() {
        val targets = listOf(
            BroadcastTarget("chatgpt-1", "chatgpt", "ChatGPT"),
            BroadcastTarget("claude-1", "claude", "Claude"),
            BroadcastTarget("gemini-1", "gemini", "Gemini")
        )
        val run = Broadcast.run(
            question = "Hello",
            targets = targets,
            results = listOf(
                BroadcastResult("chatgpt-1", sent = true, answer = "Reply A", latencyMs = 2400L),
                BroadcastResult("claude-1", sent = true, answer = "", reason = "empty", latencyMs = 500L),
                BroadcastResult("gemini-1", sent = true, answer = "Reply B", latencyMs = 1100L)
            ),
            startedAtMs = 1000L
        )
        assertEquals("gemini-1", run.fastestAnsweredTabId())
        assertEquals(2, run.answeredCount)
    }
}
