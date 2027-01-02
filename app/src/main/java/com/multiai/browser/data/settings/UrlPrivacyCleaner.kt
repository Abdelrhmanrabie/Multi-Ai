package com.multiai.browser.data.settings

import java.net.URLDecoder
import java.util.Locale

/**
 * Strips common analytics & tracking query parameters (utm_*, fbclid, gclid, si, igsh, etc.)
 * from copied or bookmarked URLs without altering functional query IDs.
 *
 * r414: the old implementation parsed the URL with [java.net.URI], which throws on spaces and non-ASCII
 * characters - both common in copied search and article URLs - and then returned the dirty URL unchanged.
 * It now splits the query manually, decodes each key only for matching while preserving the original
 * encoded value, and adds ClearURLs-style host-scoped rules for parameters that are tracking on one site
 * but functional elsewhere (Amazon `tag`/`ref`, X/Twitter `s`/`t`, YouTube `pp`/`feature`, ...).
 */
object UrlPrivacyCleaner {

    private val EXACT_TRACKER_KEYS = setOf(
        "fbclid", "gclid", "gbraid", "wbraid", "dclid", "msclkid", "yclid", "twclid", "ttclid",
        "li_fat_id", "fb_action_ids", "fb_action_types", "fb_source", "fb_ref",
        "mc_cid", "mc_eid", "igshid", "igsh", "si", "ref_src", "ref_url", "_ga", "_gl",
        "_hsenc", "_hsmi", "hsctatracking", "vero_id", "vero_conv", "mkt_tok",
        "wickedid", "oly_enc_id", "oly_anon_id", "spm", "scm"
    )

    /** Prefixes that are tracking everywhere they appear (/utm_source, /pk_campaign, /hsa_cam, ...). */
    private val TRACKER_PREFIXES = listOf("utm_", "pk_", "mtm_", "hsa_")

    fun isTrackingParam(name: String, host: String? = null): Boolean {
        val key = name.trim().lowercase(Locale.US)
        if (key.isEmpty()) return false
        if (key in EXACT_TRACKER_KEYS) return true
        if (TRACKER_PREFIXES.any { key.startsWith(it) }) return true
        return host != null && isHostScopedTrackingParam(key, host.trim().lowercase(Locale.US))
    }

    /**
     * Parameters that are tracking only on the named site. Kept separate from the global set so a
     * functional `ref=` on an article or `s=` on a search URL is never lost.
     */
    private fun isHostScopedTrackingParam(key: String, host: String): Boolean = when {
        isAmazonHost(host) -> key in AMAZON_TRACKING_KEYS
        matchesHost(host, "youtube.com") || host == "youtu.be" -> key in YOUTUBE_TRACKING_KEYS
        matchesHost(host, "spotify.com") -> key == "si"
        matchesHost(host, "x.com") || matchesHost(host, "twitter.com") -> key in X_TRACKING_KEYS
        matchesHost(host, "facebook.com") || host == "fb.com" || host == "fb.me" ->
            key in FACEBOOK_TRACKING_KEYS
        matchesHost(host, "instagram.com") -> key in INSTAGRAM_TRACKING_KEYS
        matchesHost(host, "tiktok.com") -> key in TIKTOK_TRACKING_KEYS
        matchesHost(host, "linkedin.com") -> key in LINKEDIN_TRACKING_KEYS
        else -> false
    }

    private val AMAZON_TRACKING_KEYS = setOf(
        "ref", "ref_", "tag", "linkcode", "psc", "creativeasin", "pf_rd_p", "pf_rd_r"
    )
    private val YOUTUBE_TRACKING_KEYS = setOf("pp", "feature")
    private val X_TRACKING_KEYS = setOf("s", "t")
    private val FACEBOOK_TRACKING_KEYS = setOf("mibextid", "extid", "__tn__")
    private val INSTAGRAM_TRACKING_KEYS = setOf("img_index")
    private val TIKTOK_TRACKING_KEYS = setOf("_r", "_t", "is_from_webapp", "sender_device")
    private val LINKEDIN_TRACKING_KEYS = setOf(
        "trk", "trackingid", "lipi", "midtoken", "midsig", "otptoken", "refid"
    )

    private fun matchesHost(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")

    private val AMAZON_HOST = Regex("(^|\\.)amazon(\\.[a-z]{2,3}){1,2}$")

    private fun isAmazonHost(host: String): Boolean = AMAZON_HOST.containsMatchIn(host)

    /**
     * Removes tracking parameters from [rawUrl], preserving the path, fragment, functional query pairs,
     * and their original encoding. A URL with nothing to remove is returned byte-for-byte as given.
     */
    fun stripTrackers(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return trimmed

        // Split the fragment first: a `?` inside it belongs to the fragment, not to a query.
        val hashIndex = trimmed.indexOf('#')
        val beforeFragment = if (hashIndex >= 0) trimmed.substring(0, hashIndex) else trimmed
        val fragment = if (hashIndex >= 0) trimmed.substring(hashIndex) else ""
        val queryIndex = beforeFragment.indexOf('?')
        if (queryIndex < 0) return trimmed
        val base = beforeFragment.substring(0, queryIndex)
        val query = beforeFragment.substring(queryIndex + 1)
        if (query.isEmpty()) return trimmed

        val host = hostOf(base)
        val kept = ArrayList<String>()
        var removed = false
        for (pair in query.split('&')) {
            if (pair.isEmpty()) {
                kept.add(pair)
                continue
            }
            val rawKey = pair.substringBefore('=')
            val key = decodeQueryKey(rawKey)
            if (isTrackingParam(key, host)) {
                removed = true
            } else {
                kept.add(pair)
            }
        }
        if (!removed) return trimmed
        val rebuiltQuery = kept.filter { it.isNotEmpty() }.joinToString("&")
        return base + (if (rebuiltQuery.isNotEmpty()) "?$rebuiltQuery" else "") + fragment
    }

    private fun decodeQueryKey(rawKey: String): String = runCatching {
        URLDecoder.decode(rawKey, "UTF-8")
    }.getOrDefault(rawKey)

    /** Extracts the lowercase host without needing a strict URI parser (so spaces/Unicode paths survive). */
    private fun hostOf(url: String): String {
        val schemeEnd = url.indexOf("://")
        val authorityStart = when {
            schemeEnd >= 0 -> schemeEnd + 3
            url.startsWith("//") -> 2
            else -> 0
        }
        val authorityEnd = url.indexOfAny(charArrayOf('/', '?', '#'), authorityStart)
            .let { if (it < 0) url.length else it }
        var authority = url.substring(authorityStart, authorityEnd)
        val at = authority.lastIndexOf('@')
        if (at >= 0) authority = authority.substring(at + 1)
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            return (if (close >= 0) authority.substring(0, close + 1) else authority)
                .lowercase(Locale.US)
        }
        val colon = authority.indexOf(':')
        if (colon >= 0) authority = authority.substring(0, colon)
        return authority.trimEnd('.').lowercase(Locale.US)
    }
}
