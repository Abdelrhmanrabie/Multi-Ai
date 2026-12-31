package com.multiai.browser.data.settings

import com.multiai.browser.data.compare.ArenaStatsCodec
import com.multiai.browser.data.compare.CompareHistoryCodec
import com.multiai.browser.data.compare.SavedArenaVote
import com.multiai.browser.data.compare.SavedCompareRecord
import org.json.JSONArray
import org.json.JSONObject

data class WorkspaceDataSnapshot(
    val bookmarks: List<ConversationBookmark> = emptyList(),
    val savedPrompts: List<SavedPrompt> = emptyList(),
    val compareHistory: List<SavedCompareRecord> = emptyList(),
    val arenaVotes: List<SavedArenaVote> = emptyList(),
    val promptQueue: List<String> = emptyList(),
    val appLanguage: AppLanguage = AppLanguage.ENGLISH,
    val dynamicColorEnabled: Boolean = true,
    val privacyHideRecentsEnabled: Boolean = false,
    val privacyScreenLockEnabled: Boolean = false,
    val selectedPersonaId: String = SystemPersonas.NONE_ID,
    val customPersonaInstruction: String = ""
)

/**
 * Full lossless JSON snapshot for Batch 2-6 workspace features (Bookmarks, Prompt Library,
 * Compare History, Arena Votes, Prompt Queue, Personas, Language, Theme & Privacy preferences).
 */
object WorkspaceDataBackupCodec {

    const val FORMAT = "multiai.workspace.v1"
    const val FILE_NAME = "multiai-workspace-backup.json"

    fun encode(snapshot: WorkspaceDataSnapshot): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", 1)
        root.put("bookmarks", JSONArray(BookmarkCodec.encode(snapshot.bookmarks)))
        root.put("savedPrompts", JSONArray(PromptLibraryCodec.encode(snapshot.savedPrompts)))
        root.put("compareHistory", JSONArray(CompareHistoryCodec.encode(snapshot.compareHistory)))
        root.put("arenaVotes", JSONArray(ArenaStatsCodec.encode(snapshot.arenaVotes)))
        root.put("promptQueue", JSONArray(PromptQueueCodec.encode(snapshot.promptQueue)))
        root.put("appLanguage", snapshot.appLanguage.code)
        root.put("dynamicColorEnabled", snapshot.dynamicColorEnabled)
        root.put("privacyHideRecentsEnabled", snapshot.privacyHideRecentsEnabled)
        root.put("privacyScreenLockEnabled", snapshot.privacyScreenLockEnabled)
        root.put("selectedPersonaId", snapshot.selectedPersonaId)
        root.put("customPersonaInstruction", snapshot.customPersonaInstruction)
        return root.toString(2)
    }

    fun decode(raw: String?): WorkspaceDataSnapshot? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (obj.optString("format") != FORMAT) return null
        return WorkspaceDataSnapshot(
            bookmarks = BookmarkCodec.decode(obj.optJSONArray("bookmarks")?.toString()),
            savedPrompts = PromptLibraryCodec.decode(obj.optJSONArray("savedPrompts")?.toString()),
            compareHistory = CompareHistoryCodec.decode(obj.optJSONArray("compareHistory")?.toString()),
            arenaVotes = ArenaStatsCodec.decode(obj.optJSONArray("arenaVotes")?.toString()),
            promptQueue = PromptQueueCodec.decode(obj.optJSONArray("promptQueue")?.toString()),
            appLanguage = AppLanguage.fromCode(obj.optString("appLanguage", AppLanguage.ENGLISH.code)),
            dynamicColorEnabled = obj.optBoolean("dynamicColorEnabled", true),
            privacyHideRecentsEnabled = obj.optBoolean("privacyHideRecentsEnabled", false),
            privacyScreenLockEnabled = obj.optBoolean("privacyScreenLockEnabled", false),
            selectedPersonaId = obj.optString("selectedPersonaId", SystemPersonas.NONE_ID)
                .ifBlank { SystemPersonas.NONE_ID },
            customPersonaInstruction = obj.optString("customPersonaInstruction", "")
        )
    }
}
