package com.multiai.browser

import com.multiai.browser.scraper.ScraperProfile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r288: the profile pack.
 *
 * The rule under test: a profile written without opening the page says so in the data, and the app can
 * read that confidence back. A pack that claimed to be verified would be worse than the generic profile it
 * replaces, because it would look tested.
 */
class ProfilePackTest {

    /** r288: the first pack. */
    private val pack = listOf("venice", "blackbox", "brave", "public-ai", "gpai", "dola", "together-ai", "arena")

    /** r289: the second pack, same provenance, same marking. */
    private val pack2 = listOf(
        "euria", "h2o-gpte", "consensus", "pllum", "miromind-ai", "secai",
        "turboseek", "paperguide-ai", "scispace-ai", "genspark", "manus", "thaura"
    )

    /** r290: the rest of the free, no-account chat slice. */
    private val pack3 = listOf(
        "usul", "yupp-ai", "nilgpt", "nadanada-chat", "perchance",
        "llama-tutor", "xprivo", "allen-ai", "sea-lion", "mimo-studio",
        "confer", "mercury", "longcat", "sci-bot", "kai",
        "okara", "obscurify-ai", "nano-gpt", "maple-ai", "hacker-ai",
        "ellydee", "ruflo", "chat-jimmy", "stepfun", "uncensored-ai",
        "minara", "morphic", "spicychat", "deep-ai", "free-stock-ai",
        "deepcogito", "janitor-ai", "evaristo-ai", "ecosia-ai-chat", "internxt-ai",
        "chub", "hypercove", "unlimited-ai", "ecogpt", "tinfoil-private-chat",
        "agnai-chat", "deepseek-deutsch", "deepseek-ai", "opencode", "nastia",
        "dolphin-chat", "unlimited-ai-chat"
    )

    /** r298: the account-required chat slice, the largest coherent group that was left. */
    private val pack4 = listOf(
        "10b-ai", "aiaiai", "alice-ai", "am-lia", "amaz-nia-ia", "arcee-ai-chat", "atlas-cloud",
        "augure-chat", "aura-chat", "baidu-wenxin", "baidu-yiyan", "base44", "bielik-ai",
        "character-ai", "chatminerva", "copilot-365", "cursor-agents", "darkgpt", "deep-hat",
        "doubao", "elicit", "ernie", "gigachat", "google", "google-ai-studio", "hackaigc",
        "huggingchat", "indus", "kagi", "lumo", "magisterium-ai", "mammouth-ai", "matrix-chats",
        "meli-ai", "mike", "minimax", "minimax-code", "openrouter-chat", "payperq", "raccoon-ai",
        "reddit", "replit", "saucepan-ai", "shannon-ai", "tencent-yuanbao", "tinfoil",
        "uncensored-chat", "woozlit", "wormgpt", "xunfei-starfire", "you", "zapia",
        "zhipu-qingyan"
    )

    /**
     * r299: the last of the slice - the "could have a profile" remainder of r298. The two translators that
     * were in that list are not here: a translation box has no conversation to read, so they moved to the
     * no-transcript group instead of getting a profile.
     */
    private val pack5 = listOf(
        "musely-ai", "newly", "google-labs", "freebuff", "pi", "phind",
        "v0", "cerebras", "felo", "liner", "copilot-gh"
    )

    private val everyPack get() = pack + pack2 + pack3 + pack4 + pack5

    private fun profiles(): JSONObject {
        val file = File("src/main/assets/scraper_profiles.json")
        assertTrue("the profiles asset must exist at ${file.absolutePath}", file.exists())
        return JSONObject(file.readText())
    }

    private fun entries(): List<JSONObject> {
        val root = JSONObject(File("src/main/assets/provider_catalog.json").readText())
        val array = root.getJSONArray("entries")
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    private fun profile(id: String): JSONObject? {
        val array = profiles().getJSONArray("profiles")
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            if (item.optString("providerId") == id) return item
        }
        return null
    }

    @Test
    fun everyProviderInThePackHasAProfileWithHostsAndSelectors() {
        for (id in everyPack) {
            val item = profile(id)
            assertTrue("$id must have a profile", item != null)
            assertTrue("$id must have host patterns", item!!.getJSONArray("hostPatterns").length() > 0)
            assertTrue("$id must have a turn selector", item.optString("messageTurnSelector").isNotBlank())
            assertTrue("$id must have an assistant selector", item.optString("assistantMessageSelector").isNotBlank())
            assertTrue("$id must have input selectors", item.getJSONArray("inputSelectors").length() > 0)
        }
    }

    @Test
    fun everyProfileInThePackIsMarkedUnverifiedWithItsSource() {
        for (id in everyPack) {
            val item = profile(id)!!
            assertFalse("$id must not claim verified selectors", item.optBoolean("selectorsVerified", true))
            assertTrue("$id must say what its selectors came from", item.optString("selectorSource").isNotBlank())
            assertTrue(item.optString("selectorSource").contains("not checked against a live page"))
        }
    }

    @Test
    fun theCataloguePointsAtTheNewProfilesInsteadOfTheGenericOne() {
        val byId = entries().associateBy { it.optString("id") }
        for (id in everyPack) {
            val entry = byId[id]
            assertTrue("$id must be in the catalogue", entry != null)
            assertEquals("$id must point at its own profile", id, entry!!.optString("profileId"))
        }
    }

    @Test
    fun aProfileFromBeforeTheFieldStillReadsAsVerified() {
        val gemini = profile("gemini")!!
        assertFalse("gemini predates the field and must not be marked", gemini.has("selectorsVerified"))
        val parsed = ScraperProfile(
            providerId = "gemini",
            displayName = "Gemini",
            hostPatterns = listOf("gemini.google.com"),
            messageTurnSelector = "message-content",
            userMessageSelector = "user-query",
            assistantMessageSelector = "model-response",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        assertTrue(parsed.selectorsVerified)
        assertNull("a verified profile has nothing to confess", parsed.selectorConfidenceLabel())
    }

    @Test
    fun anUnverifiedProfileSaysSoInOneLineTheAppCanShow() {
        val parsed = ScraperProfile(
            providerId = "venice",
            displayName = "Venice",
            hostPatterns = listOf("venice.ai"),
            messageTurnSelector = "article",
            userMessageSelector = "[data-role='user']",
            assistantMessageSelector = "[data-role='assistant']",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList(),
            selectorsVerified = false,
            selectorSource = "URL from the catalogue; selectors are the generic set"
        )
        assertEquals(
            "Selectors unverified: URL from the catalogue; selectors are the generic set",
            parsed.selectorConfidenceLabel()
        )
        // r289: the manage screen prints this line, so the model must answer for a provider it has a label
        // for and for one it does not.
        val model = com.multiai.browser.data.catalog.ProviderManageModel(
            providers = emptyList(),
            enabledIds = emptySet(),
            serviceOrder = emptyList(),
            favourites = emptySet(),
            selectors = mapOf("venice" to parsed.selectorConfidenceLabel()!!)
        )
        assertEquals(parsed.selectorConfidenceLabel(), model.selectorLabel("venice"))
        assertEquals("Verified", model.selectorLabel("gemini"))
    }

    @Test
    fun theProfileCountGrewAndNothingWasRemoved() {
        // r290: derived from the shipped files rather than pinned to a count typed by hand. The first pack
        // took the profiles 18 -> 26, the second 26 -> 38, the third 38 -> 85; what the test asserts now is
        // the invariant that survived all three: every catalogue entry names a profile that exists, and no
        // free no-account chat provider is left on the generic one.
        val array = profiles().getJSONArray("profiles")
        // r299: 149 profiles ship in the asset - the 85 of r290, r298's 53, and this round's 11. The floor
        // is the number the shipped file holds, not a guess: the per-entry checks below do the real work.
        assertTrue("the profiles asset must hold every pack", array.length() >= 149)
        val known = (0 until array.length()).map { array.getJSONObject(it).optString("providerId") }.toSet()
        for (entry in entries()) {
            val profileId = entry.optString("profileId").ifBlank { "generic" }
            assertTrue(
                entry.optString("id") + " names a profile that does not exist: " + profileId,
                known.contains(profileId)
            )
        }
        val stillGeneric = entries().filter { entry ->
            entry.optString("profileId").ifBlank { "generic" } == "generic" &&
                entry.optString("group") == "chatbot" &&
                entry.optString("pricing") in setOf("free", "freemium") &&
                !entry.optBoolean("loginRequired", true)
        }
        assertTrue(
            "the free no-account chat slice must be fully covered, still generic: " +
                stillGeneric.joinToString(", ") { it.optString("id") },
            stillGeneric.isEmpty()
        )
        for (id in listOf("chatgpt", "claude", "gemini", "deepseek", "grok", "perplexity", "copilot", "generic")) {
            assertTrue("$id must still be there", profile(id) != null)
        }
    }

    // ── r298: what is left on the generic profile, and why ───────────────────────────────────────────

    /**
     * The round's own accounting rule, checked against the shipped data: an entry may stay on the generic
     * profile only if its group has no chat transcript to capture, or if it is one of the named remainder
     * this round did not reach. Anything else left on generic is a gap nobody wrote down.
     */
    @Test
    fun everyEntryStillOnTheGenericProfileHasNoTranscriptToCapture() {
        // r299: the split r298 stated in a sentence is now the whole rule, because the remainder is empty.
        // A translator is here on purpose: deepl-translator is a translation box and maestra-live-translate
        // is live captioning - neither is a conversation with turns, so neither gets a turn profile.
        val noTranscript = setOf(
            "image generator", "video generator", "voice generator", "music generator",
            "presentation maker", "writing helper", "research assistant", "translator"
        )
        val generic = entries().filter { it.optString("profileId").ifBlank { "generic" } == "generic" }
        assertEquals(
            "every remaining generic entry must be one of the groups with no transcript",
            22,
            generic.size
        )
        for (entry in generic) {
            val id = entry.optString("id")
            val group = entry.optString("group")
            assertTrue(
                "$id is still on the generic profile and its group ($group) is not a no-transcript group",
                group in noTranscript
            )
        }
        assertTrue(
            "the two translators must be on the generic profile, not in a pack",
            generic.map { it.optString("id") }.containsAll(listOf("deepl-translator", "maestra-live-translate"))
        )
    }

    @Test
    fun noChatToolIsLeftOnTheGenericProfile() {
        val left = entries().filter { it.optString("group") == "chatbot" && it.optString("profileId").ifBlank { "generic" } == "generic" }
        assertTrue(
            "every chat tool must have its own profile: " + left.joinToString(", ") { it.optString("id") },
            left.isEmpty()
        )
    }
}
