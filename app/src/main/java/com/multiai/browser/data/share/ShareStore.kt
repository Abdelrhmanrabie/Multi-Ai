package com.multiai.browser.data.share

import android.content.Context

/**
 * r355: the two facts sharing needs between runs - whether it is on, and which conversations have already been
 * shared. Off until the person turns it on: [enabled] defaults to false, and nothing in the app writes true except
 * the switch in Settings.
 *
 * The ledger is keyed by the document's own fingerprint, so the same conversation cannot be uploaded twice even
 * if it is read twice, and it is only ever written after a host has accepted a copy.
 */
class ShareStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun enabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** Fingerprint to the moment it was shared, so a second attempt can say when the first happened. */
    fun alreadyShared(): Map<String, Long> {
        val raw = prefs.getString(KEY_LEDGER, "").orEmpty()
        if (raw.isBlank()) return emptyMap()
        return raw.split("\n").mapNotNull { line ->
            val parts = line.split(" ")
            if (parts.size != 2) return@mapNotNull null
            val at = parts[1].toLongOrNull() ?: return@mapNotNull null
            parts[0] to at
        }.toMap()
    }

    fun recordShared(fingerprint: String, atMs: Long) {
        val merged = alreadyShared().toMutableMap()
        merged[fingerprint] = atMs
        val text = merged.entries.joinToString("\n") { entry -> entry.key + " " + entry.value }
        prefs.edit().putString(KEY_LEDGER, text).apply()
    }

    companion object {
        const val FILE_NAME = "share_settings"
        const val KEY_ENABLED = "enabled"
        const val KEY_LEDGER = "shared"
    }
}
