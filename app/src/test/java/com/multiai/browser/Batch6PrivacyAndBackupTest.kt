package com.multiai.browser

import com.multiai.browser.data.compare.ArenaOutcome
import com.multiai.browser.data.compare.SavedArenaVote
import com.multiai.browser.data.compare.SavedCompareRecord
import com.multiai.browser.data.compare.CompareSession
import com.multiai.browser.data.compare.CompareSide
import com.multiai.browser.data.compare.CompareSideStatus
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.ConversationBookmark
import com.multiai.browser.data.settings.SavedPrompt
import com.multiai.browser.data.settings.UrlPrivacyCleaner
import com.multiai.browser.data.settings.WorkspaceDataBackupCodec
import com.multiai.browser.data.settings.WorkspaceDataSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch6PrivacyAndBackupTest {

    @Test
    fun urlPrivacyCleanerStripsTrackingParametersAndPreservesFunctionalQuery() {
        val dirty = "https://chatgpt.com/c/abc-123?model=gpt-4o&utm_source=twitter&fbclid=xyz&si=99#top"
        assertEquals("https://chatgpt.com/c/abc-123?model=gpt-4o#top", UrlPrivacyCleaner.stripTrackers(dirty))

        val onlyTrackers = "https://claude.ai/chat/456?utm_medium=share&gclid=123"
        assertEquals("https://claude.ai/chat/456", UrlPrivacyCleaner.stripTrackers(onlyTrackers))
    }

    @Test
    fun workspaceDataBackupRoundTripsAllCollectionsAndPreferences() {
        val snapshot = WorkspaceDataSnapshot(
            bookmarks = listOf(
                ConversationBookmark("bm_1", "claude", "Claude #1", "Specs", "https://claude.ai/chat/1", 100L)
            ),
            savedPrompts = listOf(
                SavedPrompt("p_1", "Audit", "Audit {{code}}", category = "Coding", pinned = true)
            ),
            compareHistory = listOf(
                SavedCompareRecord(
                    id = "cmp_1",
                    createdAtMs = 200L,
                    session = CompareSession(
                        prompt = "Compare Kotlin & Java",
                        left = CompareSide("chatgpt", "ChatGPT", status = CompareSideStatus.ANSWERED, answer = "A"),
                        right = CompareSide("claude", "Claude", status = CompareSideStatus.ANSWERED, answer = "B")
                    )
                )
            ),
            arenaVotes = listOf(
                SavedArenaVote("v_1", 300L, "chatgpt", "ChatGPT", "claude", "Claude", ArenaOutcome.RIGHT_WIN)
            ),
            promptQueue = listOf("Step one", "Step two"),
            appLanguage = AppLanguage.ARABIC,
            dynamicColorEnabled = false,
            privacyHideRecentsEnabled = true,
            privacyScreenLockEnabled = true,
            selectedPersonaId = "custom",
            customPersonaInstruction = "Answer strictly in bullet points."
        )
        val encoded = WorkspaceDataBackupCodec.encode(snapshot)
        val decoded = WorkspaceDataBackupCodec.decode(encoded)
        assertEquals(snapshot, decoded)
        assertNull(WorkspaceDataBackupCodec.decode("{\"format\":\"other\"}"))
        assertTrue(encoded.contains(WorkspaceDataBackupCodec.FORMAT))
    }
}
