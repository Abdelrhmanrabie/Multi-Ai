package com.multiai.browser.data.settings

import android.content.Context
import com.multiai.browser.scraper.HealedSelector
import org.json.JSONObject

/**
 * r277: where a healed selector lives between runs.
 *
 * One small JSON object in SharedPreferences, keyed by provider id. Not in `scraper_profiles.json`: that file is
 * the app's own knowledge of a provider and is shipped in the APK, and a learned selector is the opposite - it
 * belongs to this phone and to the page this phone saw. Not in the session store either, which is written on every
 * tab change.
 *
 * The codec is separate from the store so the rules can be tested without Android: what to do with a file that was
 * hand-edited, an entry from a provider this build no longer has, or a selector that is now too generic.
 */
object HealedSelectorCodec {

    /** What [HealedSelectors.load] returns: provider id to the one selector learned for it. */
    fun decode(raw: String?): Map<String, HealedSelector> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyMap()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyMap()
        val out = mutableMapOf<String, HealedSelector>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val providerId = keys.next()
            val entry = root.optJSONObject(providerId) ?: continue
            val selector = entry.optString("selector").trim()
            if (providerId.isBlank() || selector.isBlank()) continue
            out[providerId] = HealedSelector(
                providerId = providerId,
                selector = selector,
                savedAtEpochMs = entry.optLong("savedAt", 0L),
                turnsSeen = entry.optInt("turns", 0)
            )
        }
        return out
    }

    fun encode(records: Map<String, HealedSelector>): String {
        val root = JSONObject()
        for ((providerId, record) in records) {
            if (providerId.isBlank() || record.selector.isBlank()) continue
            root.put(
                providerId,
                JSONObject().apply {
                    put("selector", record.selector)
                    put("savedAt", record.savedAtEpochMs)
                    put("turns", record.turnsSeen)
                }
            )
        }
        return root.toString()
    }
}

class HealedSelectors(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): Map<String, HealedSelector> =
        HealedSelectorCodec.decode(prefs.getString(KEY_RECORDS, null))

    fun selectorFor(providerId: String): String? = load()[providerId]?.selector

    /** Stores one record. A later capture replaces the earlier one: the newest selector is the one that worked. */
    fun put(record: HealedSelector) {
        if (record.providerId.isBlank() || record.selector.isBlank()) return
        val next = load().toMutableMap()
        next[record.providerId] = record
        prefs.edit().putString(KEY_RECORDS, HealedSelectorCodec.encode(next)).apply()
    }

    fun forget(providerId: String) {
        val next = load().toMutableMap()
        if (next.remove(providerId) == null) return
        prefs.edit().putString(KEY_RECORDS, HealedSelectorCodec.encode(next)).apply()
    }

    fun forgetAll() {
        prefs.edit().remove(KEY_RECORDS).apply()
    }

    companion object {
        const val FILE_NAME = "healed_selectors"
        const val KEY_RECORDS = "records"
    }
}
