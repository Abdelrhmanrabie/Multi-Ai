package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * r338: which of the page's own tokens the Kimi read may use.
 *
 * The rule is ophel@cc7decd3 src/adapters/kimi.ts: a candidate is usable when it is JWT-shaped, its payload's
 * `typ` is not `refresh`, and its `exp` - when it carries a positive one - is further away than 30 seconds
 * (`KIMI_JWT_EXPIRY_SKEW_SECONDS`, `:68`; the checks are `normalizeAuthToken` and `isUsableAccessJwt`,
 * `:1561-1585`). The search continues past an unusable candidate instead of stopping at it: a stale
 * `access_token` in localStorage must not stop the `kimi-auth` cookie from being tried (`:1472-1489`,
 * `:1499-1521`).
 *
 * Why this is Kotlin and not page script: r337 shipped "the first JWT-shaped string wins", which is exactly what
 * the source does not do, and no test could reach it because it lived in the script. The script now collects the
 * candidates and this picks among them, so the rule is a value a JVM test can assert.
 */
object KimiAuth {

    /** The source's clock skew: a token this close to expiry counts as expired (`kimi.ts:68`). */
    const val EXPIRY_SKEW_SECONDS = 30L

    /** One token the page held, with the key it came from, in the order the script found it. */
    data class Candidate(val key: String, val token: String)

    fun candidates(raw: JSONArray?): List<Candidate> {
        if (raw == null) return emptyList()
        val out = mutableListOf<Candidate>()
        for (index in 0 until raw.length()) {
            val item = raw.optJSONObject(index) ?: continue
            val key = (item.opt("key") as? String).orEmpty().trim()
            val token = (item.opt("token") as? String).orEmpty().trim()
            if (token.isEmpty()) continue
            out.add(Candidate(key = key, token = token))
        }
        return out
    }

    /** The first usable token in the order the page offered them, or null when none is usable. */
    fun pick(candidates: List<Candidate>, nowMs: Long): String? =
        candidates.firstOrNull { isUsable(it.token, nowMs) }?.token

    /**
     * Usable means: JWT-shaped (three dot-separated parts, `kimi.ts:90`), not a refresh token, and not inside
     * the skew window. A payload that cannot be decoded is treated as carrying no `typ` and no `exp`, which is
     * what the source's empty-object fallback does.
     */
    fun isUsable(token: String, nowMs: Long): Boolean {
        val parts = token.trim().split(".")
        if (parts.size != 3 || parts.any { it.isEmpty() }) return false
        val payload = payloadOf(parts[1]) ?: return true
        if (payload.optString("typ").lowercase() == "refresh") return false
        val exp = payload.optLong("exp", 0L)
        if (exp <= 0L) return true
        return exp * 1000L > nowMs + EXPIRY_SKEW_SECONDS * 1000L
    }

    private fun payloadOf(segment: String): JSONObject? {
        val decoded = runCatching {
            val padded = segment + "=".repeat((4 - segment.length % 4) % 4)
            String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        }.getOrNull() ?: return null
        return runCatching { JSONObject(decoded) }.getOrNull()
    }
}
