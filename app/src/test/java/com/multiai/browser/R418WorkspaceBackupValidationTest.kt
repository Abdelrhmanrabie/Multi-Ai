package com.multiai.browser

import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.SavedPrompt
import com.multiai.browser.data.settings.WorkspaceDataBackupCodec
import com.multiai.browser.data.settings.WorkspaceDataSnapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r418: workspace restore replaces every collection at once, so the codec must refuse any file it cannot
 * read completely instead of decoding missing or future fields as empty defaults.
 */
class R418WorkspaceBackupValidationTest {

    private val sample = WorkspaceDataSnapshot(
        savedPrompts = listOf(
            SavedPrompt("p_1", "Audit", "Audit {{code}}", category = "Coding", pinned = true)
        ),
        promptQueue = listOf("First", "Second"),
        appLanguage = AppLanguage.ARABIC,
        dynamicColorEnabled = false,
        privacyHideRecentsEnabled = true,
        privacyScreenLockEnabled = true,
        selectedPersonaId = "custom",
        customPersonaInstruction = "Use bullet points."
    )

    private fun encodedObject(): JSONObject = JSONObject(WorkspaceDataBackupCodec.encode(sample))

    private fun refusal(raw: String): String {
        val result = WorkspaceDataBackupCodec.decodeResult(raw)
        assertTrue("expected refusal, got $result", result is WorkspaceDataBackupCodec.Result.Refused)
        assertNull("decode must return null for a refused file", WorkspaceDataBackupCodec.decode(raw))
        return (result as WorkspaceDataBackupCodec.Result.Refused).reason
    }

    @Test
    fun encodedFileCarriesCurrentVersionAndRoundTrips() {
        val encoded = WorkspaceDataBackupCodec.encode(sample)
        assertEquals(WorkspaceDataBackupCodec.CURRENT_VERSION, JSONObject(encoded).getInt("version"))
        val result = WorkspaceDataBackupCodec.decodeResult(encoded)
        assertTrue(result is WorkspaceDataBackupCodec.Result.Restored)
        assertEquals(sample, (result as WorkspaceDataBackupCodec.Result.Restored).snapshot)
    }

    @Test
    fun futureVersionIsRefusedWithBothNumbers() {
        val reason = refusal(encodedObject().put("version", WorkspaceDataBackupCodec.CURRENT_VERSION + 1).toString())
        assertTrue(reason.contains("file version 2"))
        assertTrue(reason.contains("this build reads ${WorkspaceDataBackupCodec.CURRENT_VERSION}"))
        assertTrue(reason.contains("Nothing was changed"))
    }

    @Test
    fun missingOrNonIntegerVersionIsRefused() {
        val missing = encodedObject().apply { remove("version") }
        assertTrue(refusal(missing.toString()).contains("no readable version"))
        assertTrue(refusal(encodedObject().put("version", "1").toString()).contains("no readable version"))
        assertTrue(refusal(encodedObject().put("version", 1.5).toString()).contains("no readable version"))
    }

    @Test
    fun missingOrMistypedCollectionIsRefusedByName() {
        val noQueue = encodedObject().apply { remove("promptQueue") }
        assertTrue(refusal(noQueue.toString()).contains("invalid promptQueue"))
        val badBookmarks = encodedObject().put("bookmarks", "not-an-array")
        assertTrue(refusal(badBookmarks.toString()).contains("invalid bookmarks"))
        val badVotes = encodedObject().put("arenaVotes", JSONObject())
        assertTrue(refusal(badVotes.toString()).contains("invalid arenaVotes"))
        val nullHistory = encodedObject().put("compareHistory", JSONObject.NULL)
        assertTrue(refusal(nullHistory.toString()).contains("invalid compareHistory"))
    }

    @Test
    fun missingOrMistypedPreferenceIsRefusedByName() {
        val noTheme = encodedObject().apply { remove("dynamicColorEnabled") }
        assertTrue(refusal(noTheme.toString()).contains("invalid dynamicColorEnabled"))
        val stringBool = encodedObject().put("privacyScreenLockEnabled", "true")
        assertTrue(refusal(stringBool.toString()).contains("invalid privacyScreenLockEnabled"))
        val numericPersona = encodedObject().put("selectedPersonaId", 7)
        assertTrue(refusal(numericPersona.toString()).contains("invalid selectedPersonaId"))
        val noInstruction = encodedObject().apply { remove("customPersonaInstruction") }
        assertTrue(refusal(noInstruction.toString()).contains("invalid customPersonaInstruction"))
    }

    @Test
    fun unknownLanguageAndUnknownFieldAreRefused() {
        assertTrue(refusal(encodedObject().put("appLanguage", "fr").toString()).contains("Unknown language code"))
        val withExtra = encodedObject().put("futureFeature", JSONArray())
        assertTrue(refusal(withExtra.toString()).contains("does not know: futureFeature"))
    }

    @Test
    fun malformedAndForeignFilesKeepTheirSpecificRefusals() {
        assertTrue(refusal("  ").contains("empty"))
        assertTrue(refusal("{not json").contains("not valid JSON"))
        assertTrue(refusal("{\"format\":\"other\"}").contains("not a MultiAI workspace backup"))
    }

    @Test
    fun blankPersonaIdRestoresToNoPersona() {
        val obj = encodedObject().put("selectedPersonaId", "  ")
        val result = WorkspaceDataBackupCodec.decodeResult(obj.toString())
        assertTrue(result is WorkspaceDataBackupCodec.Result.Restored)
        val restored = (result as WorkspaceDataBackupCodec.Result.Restored).snapshot
        assertEquals("none", restored.selectedPersonaId)
    }
}
