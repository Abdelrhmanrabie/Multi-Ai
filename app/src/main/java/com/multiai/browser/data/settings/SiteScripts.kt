package com.multiai.browser.data.settings

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * r350: a stylesheet and a script a person attaches to one host.
 *
 * Both fields are optional and independent: an entry with only CSS styles the page, one with only JS runs a
 * script, and an entry with neither is not stored. A new entry is off until the person turns it on, and the
 * switch stays beside the fields so a page that breaks can be unbroken without deleting what was typed.
 *
 * The match rule is ophel's, read at `src/utils/hidden-paths.ts` (commit `cc7decd3ace1425a832acfb3076bd090e87a8912`,
 * GPL-3.0): a plain pattern where `*` stands for any run of characters and everything else must match, anchored
 * at both ends (`:11-18`), and a rule that does not compile simply does not apply (`:21-30`). Its rule matches a
 * URL *path* and is case-sensitive because paths are; this one matches a *host* and is case-insensitive because
 * hosts are, and it never looks at the port or the path. Those differences are stated here rather than implied,
 * and each one is a test.
 *
 * Pattern and shape adopted from that file; no code was copied.
 */
data class SiteScript(
    val host: String,
    val css: String = "",
    val js: String = "",
    val enabled: Boolean = true
) {
    /** True when this entry would actually change the page. */
    val hasAnything: Boolean get() = css.isNotBlank() || js.isNotBlank()
}

object SiteScriptMatch {

    /**
     * Does [pattern] match the host of [url]?
     *
     * The rule, in full:
     * - the comparison is against the **host** only, lower-cased. A port in the URL and the whole path are
     *   ignored: `example.com` matches `https://example.com:8443/anything/at/all`.
     * - a pattern with no `*` is an **exact** host: `example.com` matches `example.com` and not
     *   `www.example.com`. There is no implicit subdomain matching, because a script that runs on a domain it
     *   was not written for is the accident this rule exists to prevent.
     * - a pattern starting with `*.` matches the domain **and** its subdomains: `*.example.com` matches
     *   `example.com`, `www.example.com` and `a.b.example.com`.
     * - any other `*` matches any run of characters: `ex*mple.com` matches `example.com`.
     * - an empty pattern matches nothing, and so does a URL that does not parse.
     */
    fun matches(pattern: String, url: String): Boolean {
        val rule = pattern.trim().lowercase()
        if (rule.isEmpty()) return false
        val host = hostOf(url) ?: return false
        if (rule.startsWith("*.")) {
            val domain = rule.removePrefix("*.")
            if (domain.isEmpty()) return false
            return host == domain || host.endsWith(".$domain")
        }
        if (!rule.contains('*')) return host == rule
        val regex = buildString {
            append('^')
            for (ch in rule) {
                if (ch == '*') append(".*") else append(Regex.escape(ch.toString()))
            }
            append('$')
        }
        return runCatching { Regex(regex).matches(host) }.getOrDefault(false)
    }

    /** The host of a URL, lower-cased, or null when it cannot be read. */
    fun hostOf(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            java.net.URI(trimmed).host?.trim()?.lowercase()?.ifBlank { null }
        }.getOrNull()
    }

    /** The first enabled entry whose pattern matches [url], or null when nothing applies. */
    fun entryFor(entries: List<SiteScript>, url: String): SiteScript? =
        entries.firstOrNull { it.enabled && it.hasAnything && matches(it.host, url) }
}

/**
 * The stored entries, as one JSON array in their own preferences file. The codec is separate from the store so a
 * hand-edited or truncated file is a rule with a test rather than a crash on the settings screen.
 */
object SiteScriptCodec {

    fun encode(entries: List<SiteScript>): String {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("host", entry.host)
                    put("css", entry.css)
                    put("js", entry.js)
                    put("enabled", entry.enabled)
                }
            )
        }
        return array.toString()
    }

    /** An entry with no host, or with neither field, is dropped: it could never change a page. */
    fun decode(raw: String?): List<SiteScript> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SiteScript>()
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val host = entry.optString("host").trim()
            val css = entry.optString("css")
            val js = entry.optString("js")
            if (host.isEmpty()) continue
            val record = SiteScript(
                host = host,
                css = css,
                js = js,
                enabled = entry.optBoolean("enabled", false)
            )
            if (record.hasAnything) out.add(record)
        }
        return out
    }
}

/** r350: where the entries live between runs. */
class SiteScriptStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): List<SiteScript> = SiteScriptCodec.decode(prefs.getString(KEY_ENTRIES, "[]"))

    fun save(entries: List<SiteScript>) {
        prefs.edit().putString(KEY_ENTRIES, SiteScriptCodec.encode(entries)).apply()
    }

    companion object {
        const val FILE_NAME = "site_scripts"
        const val KEY_ENTRIES = "entries"
    }
}
