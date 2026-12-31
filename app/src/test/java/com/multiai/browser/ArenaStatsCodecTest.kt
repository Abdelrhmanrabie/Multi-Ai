package com.multiai.browser

import com.multiai.browser.data.compare.ArenaOutcome
import com.multiai.browser.data.compare.ArenaStatsCodec
import com.multiai.browser.data.compare.SavedArenaVote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArenaStatsCodecTest {

    @Test
    fun encodeAndDecodeRoundTripsVotes() {
        val votes = listOf(
            SavedArenaVote(
                id = "vote_1",
                createdAtMs = 1000L,
                leftProviderId = "chatgpt",
                leftLabel = "ChatGPT",
                rightProviderId = "claude",
                rightLabel = "Claude",
                outcome = ArenaOutcome.RIGHT_WIN,
                promptSnippet = "Explain TLS"
            ),
            SavedArenaVote(
                id = "vote_2",
                createdAtMs = 2000L,
                leftProviderId = "chatgpt",
                leftLabel = "ChatGPT",
                rightProviderId = "gemini",
                rightLabel = "Gemini",
                outcome = ArenaOutcome.TIE
            )
        )
        val decoded = ArenaStatsCodec.decode(ArenaStatsCodec.encode(votes))
        assertEquals(votes, decoded)
    }

    @Test
    fun computeStandingsCalculatesEloAndSortsHighestFirst() {
        val votes = listOf(
            SavedArenaVote("v1", 1000L, "claude", "Claude", "chatgpt", "ChatGPT", ArenaOutcome.LEFT_WIN),
            SavedArenaVote("v2", 2000L, "claude", "Claude", "gemini", "Gemini", ArenaOutcome.LEFT_WIN),
            SavedArenaVote("v3", 3000L, "chatgpt", "ChatGPT", "gemini", "Gemini", ArenaOutcome.TIE)
        )
        val standings = ArenaStatsCodec.computeStandings(votes)
        assertEquals(3, standings.size)
        assertEquals("claude", standings[0].providerId)
        assertEquals(2, standings[0].wins)
        assertEquals(0, standings[0].losses)
        assertTrue(standings[0].rating > 1200)
        assertTrue(standings[0].winRatePercent == 100)
        assertEquals(1, standings[1].ties)
    }
}
