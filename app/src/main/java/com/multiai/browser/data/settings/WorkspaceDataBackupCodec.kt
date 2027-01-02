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
 *
 * r418: decode is strict about the document it was written for. Restoring replaces every collection in the
 * workspace, so a partial or future-version file must be refused before anything is written rather than be
 * read with defaults that would wipe the user's data. [decodeResult] carries the reason shown to the user.
 */
object WorkspaceDataBackupCodec {

    const val FORMAT = "multiai.workspace.v1"
    const val CURRENT_VERSION = 1
    const val FILE_NAME = "multiai-workspace-backup.json"

    sealed interface Result {
        data class Restored(val snapshot: WorkspaceDataSnapshot) : Result
        data class Refused(val reason: String) : Result
    }

    private val KNOWN_FIELDS = setOf(
        "format", "version", "bookmarks", "savedPrompts", "compareHistory", "arenaVotes",
        "promptQueue", "appLanguage", "dynamicColorEnabled", "privacyHideRecentsEnabled",
        "privacyScreenLockEnabled", "selectedPersonaId", "customPersonaInstruction"
    )

    fun encode(snapshot: WorkspaceDataSnapshot): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", CURRENT_VERSION)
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

    fun decodeResult(raw: String?): Result {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return Result.Refused("This workspace backup is empty. Nothing was changed.")
        val obj = runCatching { JSONObject(text) }.getOrNull()
            ?: return Result.Refused("This workspace backup is not valid JSON. Nothing was changed.")
        if (obj.opt("format") != FORMAT) {
            return Result.Refused("This is not a MultiAI workspace backup. Nothing was changed.")
        }
        val versionValue = obj.opt("version")
        val rawVersion = versionValue as? Number
        val version = rawVersion?.takeIf { it.toDouble() == it.toInt().toDouble() }?.toInt()
            ?: return Result.Refused("This workspace backup has no readable version. Nothing was changed.")
        if (version != CURRENT_VERSION) {
            return Result.Refused(
                "This workspace backup was written by a different version of the app " +
                    "(file version $version, this build reads $CURRENT_VERSION). Nothing was changed."
            )
        }
        val unknown = obj.keys().asSequence().firstOrNull { it !in KNOWN_FIELDS }
        if (unknown != null) {
            return Result.Refused(
                "This workspace backup has a field this build does not know: $unknown. Nothing was changed."
            )
        }
        fun invalid(field: String): Result.Refused =
            Result.Refused("This workspace backup is missing or has an invalid $field. Nothing was changed.")
        fun array(field: String): JSONArray? = obj.opt(field) as? JSONArray
        fun bool(field: String): Boolean? = obj.opt(field) as? Boolean
        fun string(field: String): String? = obj.opt(field) as? String

        val bookmarks = array("bookmarks") ?: return invalid("bookmarks")
        val prompts = array("savedPrompts") ?: return invalid("savedPrompts")
        val compareHistory = array("compareHistory") ?: return invalid("compareHistory")
        val arenaVotes = array("arenaVotes") ?: return invalid("arenaVotes")
        val promptQueue = array("promptQueue") ?: return invalid("promptQueue")
        val languageCode = string("appLanguage") ?: return invalid("appLanguage")
        val appLanguage = AppLanguage.values().firstOrNull {
            it.code.equals(languageCode.trim(), ignoreCase = true)
        } ?: return Result.Refused(
            "Unknown language code in this workspace backup: $languageCode. Nothing was changed."
        )
        val dynamicColorEnabled = bool("dynamicColorEnabled") ?: return invalid("dynamicColorEnabled")
        val privacyHideRecentsEnabled = bool("privacyHideRecentsEnabled")
            ?: return invalid("privacyHideRecentsEnabled")
        val privacyScreenLockEnabled = bool("privacyScreenLockEnabled")
            ?: return invalid("privacyScreenLockEnabled")
        val selectedPersonaId = string("selectedPersonaId") ?: return invalid("selectedPersonaId")
        val customPersonaInstruction = string("customPersonaInstruction")
            ?: return invalid("customPersonaInstruction")

        return Result.Restored(
            WorkspaceDataSnapshot(
                bookmarks = BookmarkCodec.decode(bookmarks.toString()),
                savedPrompts = PromptLibraryCodec.decode(prompts.toString()),
                compareHistory = CompareHistoryCodec.decode(compareHistory.toString()),
                arenaVotes = ArenaStatsCodec.decode(arenaVotes.toString()),
                promptQueue = PromptQueueCodec.decode(promptQueue.toString()),
                appLanguage = appLanguage,
                dynamicColorEnabled = dynamicColorEnabled,
                privacyHideRecentsEnabled = privacyHideRecentsEnabled,
                privacyScreenLockEnabled = privacyScreenLockEnabled,
                selectedPersonaId = selectedPersonaId.ifBlank { SystemPersonas.NONE_ID },
                customPersonaInstruction = customPersonaInstruction
            )
        )
    }

    fun decode(raw: String?): WorkspaceDataSnapshot? =
        (decodeResult(raw) as? Result.Restored)?.snapshot
}
