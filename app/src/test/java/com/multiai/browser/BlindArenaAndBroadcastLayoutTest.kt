package com.multiai.browser

import com.multiai.browser.data.settings.PromptQueueCodec
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r411: regression guards for two UI defects found in the r410 feature drop.
 *
 * 1. Blind Arena hid the provider labels on the answer cards, but the "Open:" chips and the Left/Right
 *    provider choosers above them kept printing the selected provider names until the vote was cast.
 * 2. Side-by-side Broadcast cards were capped at 380dp height by the horizontal scroller and had no
 *    vertical scroll of their own, so a long answer was clipped and could not be read.
 */
class BlindArenaAndBroadcastLayoutTest {

    private fun source(relative: String): String {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/multiai/browser/$relative")
            if (candidate.isFile) return candidate.readText().replace("\r\n", "\n")
            dir = dir.parentFile
        }
        throw AssertionError("could not locate $relative above ${System.getProperty("user.dir")}")
    }

    @Test
    fun blindArenaHidesEveryControlThatNamesTheSelectedProvidersUntilTheVote() {
        val dialog = source("ui/CompareDialog.kt")
        assertTrue(
            "blind identity must be a single condition shared by the labels and the controls",
            dialog.contains("val hideIdentity = blindMode && session != null && votedOutcome == null")
        )
        assertTrue(
            "the Open: chips must be hidden while blind identity is active",
            dialog.contains("if (openProviderIds.isNotEmpty() && !hideIdentity)")
        )
        assertTrue(
            "the Left/Right provider choosers must be hidden while blind identity is active",
            dialog.contains("if (!hideIdentity) {\n                    BoxWithConstraints(")
        )
        assertEquals(
            "export and save must wait for the vote too, because their files name the providers",
            3,
            Regex("enabled = session != null && !isComparing && !hideIdentity").findAll(dialog).count()
        )
    }

    @Test
    fun credentialUnlockPromptDoesNotCountAsGoingToTheBackground() {
        val main = source("MainActivity.kt")
        assertTrue(
            "launching the keyguard credential prompt must arm the in-flight guard",
            main.contains("credentialPromptInFlight = true")
        )
        assertTrue(
            "the guard must be cleared when the credential activity returns",
            main.contains("credentialPromptInFlight = false")
        )
        assertTrue(
            "onPause must not record a background pause for our own credential prompt",
            main.contains("privacyScreenLockEnabled && !credentialPromptInFlight")
        )
    }

    @Test
    fun promptQueueDecodeCapsAnOversizedBackupToTheStoredLimit() {
        val raw = JSONArray().apply { repeat(PromptQueueCodec.MAX_ITEMS + 25) { put("prompt $it") } }.toString()
        val decoded = PromptQueueCodec.decode(raw)
        assertEquals(PromptQueueCodec.MAX_ITEMS, decoded.size)
        assertEquals("prompt 0", decoded.first())
        assertEquals("prompt ${PromptQueueCodec.MAX_ITEMS - 1}", decoded.last())
    }

    @Test
    fun sideBySideBroadcastCardsScrollTheirOwnAnswerBody() {
        val dialog = source("ui/components/BroadcastResultsDialog.kt")
        assertTrue(
            "the side-by-side branch must request the scrollable card",
            dialog.contains("scrollable = true,")
        )
        assertTrue(
            "the card body must use verticalScroll so long answers are not clipped at 380dp",
            dialog.contains("Modifier.verticalScroll(cardScroll)")
        )
    }
}
