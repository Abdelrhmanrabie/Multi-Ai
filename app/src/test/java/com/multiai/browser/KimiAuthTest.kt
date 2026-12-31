package com.multiai.browser

import com.multiai.browser.scraper.KimiAuth
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * r338: which of Kimi's page tokens the read may use.
 *
 * The rule is ophel@cc7decd3 `src/adapters/kimi.ts`: a candidate is usable when it is JWT-shaped, its `typ` is not
 * `refresh`, and its `exp` - when it carries one - is more than 30 seconds away (`:68`, `:1561-1585`); the search
 * continues past an unusable candidate rather than stopping at it (`:1472-1489`, `:1499-1521`). r337 shipped
 * "the first JWT-shaped string wins", which is the opposite, and no test could see it because the rule lived in
 * the page script.
 */
class KimiAuthTest {

    private val now = 1_764_000_000_000L

    /** A JWT-shaped token whose payload carries `exp` (seconds) and optionally `typ`. */
    private fun jwt(expSeconds: Long?, typ: String? = null): String {
        fun enc(text: String) = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(text.toByteArray(Charsets.UTF_8))
        val payload = JSONObject().apply {
            if (expSeconds != null) put("exp", expSeconds)
            if (typ != null) put("typ", typ)
            put("sub", "user-1")
        }
        return enc("""{"alg":"HS256"}""") + "." + enc(payload.toString()) + "." + enc("signature")
    }

    private fun candidate(key: String, token: String) =
        KimiAuth.Candidate(key = key, token = token)

    // ── the rule ─────────────────────────────────────────────────────────────────────────────────

    @Test
    fun aStaleTokenDoesNotStopTheSearchAtItself() {
        // The defect r337 shipped: the first JWT-shaped string won even when it had expired, so a stale
        // localStorage access_token beat a fresh kimi-auth cookie and the read 401'd to the DOM.
        val stale = jwt(now / 1000 - 3_600)
        val fresh = jwt(now / 1000 + 3_600)
        val picked = KimiAuth.pick(
            listOf(
                candidate("localStorage:access_token", stale),
                candidate("cookie:kimi-auth", fresh)
            ),
            now
        )
        assertEquals(fresh, picked)
    }

    @Test
    fun aTokenInsideTheSkewWindowCountsAsExpired() {
        val almostGone = jwt(now / 1000 + 10)
        val later = jwt(now / 1000 + 3_600)
        assertEquals(
            "ten seconds left is inside the source's 30-second skew",
            later,
            KimiAuth.pick(listOf(candidate("localStorage:access_token", almostGone), candidate("cookie:kimi-auth", later)), now)
        )
        assertFalse(KimiAuth.isUsable(almostGone, now))
        assertTrue(KimiAuth.isUsable(jwt(now / 1000 + 3_600), now))
    }

    @Test
    fun aRefreshTokenIsNeverUsed() {
        val refresh = jwt(now / 1000 + 3_600, typ = "refresh")
        val access = jwt(now / 1000 + 3_600)
        assertEquals(
            access,
            KimiAuth.pick(listOf(candidate("localStorage:refresh_token", refresh), candidate("cookie:kimi-auth", access)), now)
        )
        assertFalse(KimiAuth.isUsable(refresh, now))
    }

    @Test
    fun aTokenWithNoExpiryIsStillUsable() {
        // The source only rejects an exp it can read as a positive number; no exp means "no claim", not "expired".
        val noExp = jwt(null)
        assertTrue(KimiAuth.isUsable(noExp, now))
        assertEquals(noExp, KimiAuth.pick(listOf(candidate("localStorage:token", noExp)), now))
    }

    @Test
    fun somethingThatIsNotAJwtIsNotAToken() {
        assertFalse(KimiAuth.isUsable("", now))
        assertFalse(KimiAuth.isUsable("not-a-jwt", now))
        assertFalse(KimiAuth.isUsable("only.two", now))
        assertNull(KimiAuth.pick(emptyList(), now))
        assertNull(KimiAuth.pick(listOf(candidate("localStorage:token", "not-a-jwt")), now))
    }

    @Test
    fun theOrderThePageFoundThemIsTheOrderTheyAreTried() {
        val first = jwt(now / 1000 + 3_600)
        val second = jwt(now / 1000 + 7_200)
        assertEquals(
            "the first usable candidate wins, in the page's order",
            first,
            KimiAuth.pick(listOf(candidate("localStorage:access_token", first), candidate("cookie:kimi-auth", second)), now)
        )
    }

    @Test
    fun theCandidatesComeFromTheArrayThePageHandsBack() {
        val raw = JSONArray()
            .put(JSONObject().put("key", "localStorage:access_token").put("token", "abc.def.ghi"))
            .put(JSONObject().put("key", "cookie:kimi-auth").put("token", "  "))
            .put(JSONObject().put("token", "no-key.but.present"))
        val candidates = KimiAuth.candidates(raw)
        assertEquals(2, candidates.size)
        assertEquals("localStorage:access_token", candidates[0].key)
        assertEquals("abc.def.ghi", candidates[0].token)
        assertEquals("", candidates[1].key)
        assertTrue(KimiAuth.candidates(null).isEmpty())
    }
}
