package com.multiai.browser.data.settings

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * r351: a prompt the person saved - a title and its text, and nothing else.
 *
 * The model follows ophel's prompt store (`src/utils/storage.ts:81-89`, commit cc7decd3, GPL-3.0): an `id`, a
 * `title` and a `content`. Its extra fields (category, pinned, lastUsedAt, platforms) are deliberately not
 * copied - this library is a flat list, and a field nobody can set is a field that lies in a backup. Pattern
 * only, no code taken.
 */
data class SavedPrompt(
    val id: String,
    val title: String,
    val text: String,
    val category: String = DEFAULT_CATEGORY,
    val pinned: Boolean = false
) {
    companion object {
        const val DEFAULT_CATEGORY = "General"
    }
}

/**
 * r351: the text one insertion puts into the page.
 *
 * The rule is one sentence: an empty input gets the prompt, and an input that already holds something keeps
 * what is there and gets the prompt after it, separated by a blank line. Replacing would silently destroy what
 * the person had typed, which is the failure this rule exists to prevent.
 */
object PromptInsertion {

    const val SEPARATOR = "\n\n"

    fun textFor(existing: String, prompt: String): String {
        val trimmedPrompt = prompt.trim()
        if (trimmedPrompt.isEmpty()) return existing
        return if (existing.isBlank()) trimmedPrompt else existing.trimEnd() + SEPARATOR + trimmedPrompt
    }
}

/** The library as one JSON array. Kept apart from the store so a hand-edited file is a rule with a test. */
object PromptLibraryCodec {

    fun encode(prompts: List<SavedPrompt>): String {
        val array = JSONArray()
        prompts.forEach { prompt ->
            array.put(
                JSONObject().apply {
                    put("id", prompt.id)
                    put("title", prompt.title)
                    put("text", prompt.text)
                    if (prompt.category != SavedPrompt.DEFAULT_CATEGORY) {
                        put("category", prompt.category)
                    }
                    if (prompt.pinned) {
                        put("pinned", true)
                    }
                }
            )
        }
        return array.toString()
    }

    /** A prompt with no text is dropped: it would insert nothing, and the list is not a notes app. */
    fun decode(raw: String?): List<SavedPrompt> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SavedPrompt>()
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val id = entry.optString("id").trim()
            val title = entry.optString("title")
            val body = entry.optString("text")
            val category = entry.optString("category").trim().ifBlank { SavedPrompt.DEFAULT_CATEGORY }
            val pinned = entry.optBoolean("pinned", false)
            if (id.isEmpty() || body.isBlank()) continue
            out.add(
                SavedPrompt(
                    id = id,
                    title = title,
                    text = body,
                    category = category,
                    pinned = pinned
                )
            )
        }
        return out
    }
}

/** r351: where the library lives between runs. */
class PromptLibraryStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): List<SavedPrompt> = PromptLibraryCodec.decode(prefs.getString(KEY_PROMPTS, "[]"))

    fun save(prompts: List<SavedPrompt>) {
        prefs.edit().putString(KEY_PROMPTS, PromptLibraryCodec.encode(prompts)).apply()
    }

    companion object {
        const val FILE_NAME = "prompt_library"
        const val KEY_PROMPTS = "prompts"
    }
}

/**
 * Lossless JSON pack exporter & importer so users can share or back up custom prompt libraries cleanly.
 */
object PromptPackCodec {

    fun exportPack(prompts: List<SavedPrompt>): String {
        val root = JSONObject()
        root.put("format", "multiai.promptpack.v1")
        root.put("prompts", JSONArray(PromptLibraryCodec.encode(prompts)))
        return root.toString(2)
    }

    fun importAndMerge(existing: List<SavedPrompt>, rawJson: String?): Pair<List<SavedPrompt>, Int> {
        val trimmed = rawJson?.trim().orEmpty()
        if (trimmed.isEmpty()) return existing to 0
        val arrayPayload = runCatching {
            if (trimmed.startsWith("{")) {
                JSONObject(trimmed).optJSONArray("prompts")?.toString()
            } else {
                trimmed
            }
        }.getOrNull() ?: return existing to 0
        val incoming = PromptLibraryCodec.decode(arrayPayload)
        if (incoming.isEmpty()) return existing to 0
        val existingIds = existing.map { it.id }.toMutableSet()
        val existingBodies = existing.map { it.text.trim() }.toMutableSet()
        val merged = existing.toMutableList()
        var added = 0
        incoming.forEach { item ->
            val cleanBody = item.text.trim()
            if (cleanBody !in existingBodies) {
                val safeId = if (item.id in existingIds) "imp_${item.id}_${merged.size}" else item.id
                existingIds.add(safeId)
                existingBodies.add(cleanBody)
                merged.add(item.copy(id = safeId))
                added++
            }
        }
        return merged to added
    }
}
