package com.multiai.browser.data.settings

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ophel-style pinned chat bookmarks: save specific conversation URLs (e.g. a ChatGPT/Claude thread)
 * per provider so users can jump straight back into important threads later.
 */
data class ConversationBookmark(
    val id: String,
    val providerId: String,
    val providerLabel: String,
    val title: String,
    val url: String,
    val createdAtMs: Long
)

object BookmarkCodec {

    const val MAX_BOOKMARKS = 120

    fun encode(items: List<ConversationBookmark>): String {
        val array = JSONArray()
        items.take(MAX_BOOKMARKS).forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("providerId", item.providerId)
                    put("providerLabel", item.providerLabel)
                    put("title", item.title)
                    put("url", item.url)
                    put("createdAtMs", item.createdAtMs)
                }
            )
        }
        return array.toString()
    }

    fun decode(raw: String?): List<ConversationBookmark> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<ConversationBookmark>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val providerId = obj.optString("providerId").trim()
            val url = obj.optString("url").trim()
            if (id.isEmpty() || providerId.isEmpty() || url.isEmpty()) continue
            out.add(
                ConversationBookmark(
                    id = id,
                    providerId = providerId,
                    providerLabel = obj.optString("providerLabel", providerId),
                    title = obj.optString("title").ifBlank { url },
                    url = url,
                    createdAtMs = obj.optLong("createdAtMs", 0L)
                )
            )
        }
        return out
    }

    fun upsert(
        existing: List<ConversationBookmark>,
        candidate: ConversationBookmark
    ): List<ConversationBookmark> {
        val cleanUrl = candidate.url.trim()
        val filtered = existing.filterNot {
            it.url.equals(cleanUrl, ignoreCase = true) || it.id == candidate.id
        }
        return (listOf(candidate.copy(url = cleanUrl)) + filtered).take(MAX_BOOKMARKS)
    }
}

class ConversationBookmarkStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): List<ConversationBookmark> =
        BookmarkCodec.decode(prefs.getString(KEY_BOOKMARKS, "[]"))

    fun addOrUpdate(bookmark: ConversationBookmark): List<ConversationBookmark> {
        val updated = BookmarkCodec.upsert(load(), bookmark)
        prefs.edit().putString(KEY_BOOKMARKS, BookmarkCodec.encode(updated)).apply()
        return updated
    }

    fun remove(id: String): List<ConversationBookmark> {
        val updated = load().filterNot { it.id == id }
        prefs.edit().putString(KEY_BOOKMARKS, BookmarkCodec.encode(updated)).apply()
        return updated
    }

    fun clear() {
        prefs.edit().remove(KEY_BOOKMARKS).apply()
    }

    fun replaceAll(items: List<ConversationBookmark>): List<ConversationBookmark> {
        val limited = items.take(BookmarkCodec.MAX_BOOKMARKS)
        prefs.edit().putString(KEY_BOOKMARKS, BookmarkCodec.encode(limited)).apply()
        return limited
    }

    companion object {
        const val FILE_NAME = "conversation_bookmarks"
        const val KEY_BOOKMARKS = "bookmarks"
    }
}
