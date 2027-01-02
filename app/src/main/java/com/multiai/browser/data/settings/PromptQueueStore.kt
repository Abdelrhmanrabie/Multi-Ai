package com.multiai.browser.data.settings

import android.content.Context
import org.json.JSONArray

/**
 * Persists sequential Prompt Queue items across configuration changes and restarts.
 */
object PromptQueueCodec {

    const val MAX_ITEMS = 50

    fun encode(items: List<String>): String {
        val arr = JSONArray()
        items.take(MAX_ITEMS).forEach { item ->
            val trimmed = item.trim()
            if (trimmed.isNotEmpty()) arr.put(trimmed)
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<String> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<String>(minOf(arr.length(), MAX_ITEMS))
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_ITEMS) break
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }
}

class PromptQueueStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): List<String> = PromptQueueCodec.decode(prefs.getString(KEY_QUEUE, "[]"))

    fun save(items: List<String>) {
        prefs.edit().putString(KEY_QUEUE, PromptQueueCodec.encode(items)).apply()
    }

    companion object {
        const val FILE_NAME = "prompt_queue_store"
        const val KEY_QUEUE = "queued_prompts"
    }
}
