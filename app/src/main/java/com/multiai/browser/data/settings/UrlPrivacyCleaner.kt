package com.multiai.browser.data.settings

import java.net.URI

/**
 * Strips common analytics & tracking query parameters (utm_*, fbclid, gclid, si, igsh, etc.)
 * from copied or bookmarked URLs without altering functional query IDs.
 */
object UrlPrivacyCleaner {

    private val EXACT_TRACKER_KEYS = setOf(
        "fbclid", "gclid", "dclid", "msclkid", "yclid", "twclid",
        "mc_cid", "mc_eid", "igshid", "igsh", "si", "ref_src",
        "_hsenc", "_hsmi", "vero_id", "mkt_tok", "wickedid", "oly_enc_id",
        "oly_anon_id", "spm", "scm"
    )

    fun isTrackingParam(name: String): Boolean {
        val key = name.trim().lowercase()
        if (key.isEmpty()) return false
        return key.startsWith("utm_") || key in EXACT_TRACKER_KEYS
    }

    fun stripTrackers(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || !trimmed.contains('?')) return trimmed
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
        val rawQuery = uri.rawQuery ?: return trimmed
        val keptPairs = rawQuery.split('&').filter { pair ->
            val key = pair.substringBefore('=')
            pair.isNotBlank() && !isTrackingParam(key)
        }
        val base = trimmed.substringBefore('?')
        val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()
        return if (keptPairs.isEmpty()) {
            base + fragment
        } else {
            base + "?" + keptPairs.joinToString("&") + fragment
        }
    }
}
