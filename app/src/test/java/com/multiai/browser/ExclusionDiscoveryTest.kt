package com.multiai.browser

import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r264: structural discovery by exclusion, from `agent-bubbles` `src/adapters/browser/attach.mjs`
 * (MIT). That extractor names, per provider, the page furniture that is never a message: action bars,
 * thought panels, toolbars, menus, source lists. This round ships those lists as data and lets the
 * structural fallback consult them.
 *
 * The three rules the parent set for the round, and where each is proved here:
 *
 * 1. The lists are data in `scraper_profiles.json`, not Kotlin constants.
 *    -> `everyListIsInTheFileAndReachesTheScript`, `theSharedChromeListIsPrependableAndNotDuplicated`.
 * 2. A discovered capture is labelled as discovered, in the existing selector-version field rather
 *    than in a parallel one.
 *    -> `theDiscoveryLabelRidesTheExistingSelectorVersionField`.
 * 3. Discovery runs only when the positive selectors produced nothing, and can never override a
 *    positive match.
 *    -> `theExclusionFilterCannotReachAPositiveMatch`, which is a position test over the generated
 *    script: the filter is armed inside the fallback and called nowhere before it.
 *
 * The JSON is read from disk because a JVM unit test has no AssetManager (same as
 * `ProviderProfileCoverageTest`).
 */
class ExclusionDiscoveryTest {

    private val profilesFile = repoFile("src/main/assets/scraper_profiles.json")

    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "could not find $relative from ${root.absolutePath}; tried " +
                    candidates.joinToString { it.absolutePath }
            )
    }

    private fun shipped() = ScraperConfigRepository.parseConfigJson(profilesFile.readText())

    private fun profile(id: String): ScraperProfile =
        shipped().profiles.first { it.providerId == id }

    private fun script(id: String): String = TranscriptExtractor.buildExtractionScript(profile(id))

    /**
     * The providers whose source has an exclusion list. Twelve of the eighteen profiles: the other six
     * (`duckai`, `zai`, `notebooklm`, `joyland`, `gemini-cloud-assist`, and `generic`) have none in
     * `attach.mjs`, and they keep exactly the fallback they had before this round. That is the honest
     * half of the round, so it is a test rather than a sentence in a report.
     */
    private val providersWithAListInTheSource = setOf(
        "chatgpt", "gemini", "claude", "deepseek", "perplexity", "grok",
        "qwen", "mistral", "poe", "kimi", "copilot", "meta-ai"
    )

    @Test
    fun theShippedListsCoverExactlyTheProvidersThatHaveOneInTheSource() {
        val withList = shipped().profiles.filter { it.exclusionSelectors.isNotEmpty() }
            .map { it.providerId }
            .toSet()
        assertEquals(
            "profiles carrying an exclusion list: $withList",
            providersWithAListInTheSource,
            withList
        )
        // And the rest really are empty rather than carrying a base list nobody chose for them.
        val without = shipped().profiles.filter { it.exclusionSelectors.isEmpty() }.map { it.providerId }
        assertEquals(
            "profiles with no exclusion list: $without",
            shipped().profiles.map { it.providerId }.toSet() - providersWithAListInTheSource,
            without.toSet()
        )
    }

    @Test
    fun aProviderWithoutAListShipsNoExclusionsToThePage() {
        // The rule that keeps those six providers unchanged is the cfg key, not a flag inside the JS:
        // with no key the script arms nothing and the fallback runs as it always did.
        for (id in listOf("duckai", "generic", "zai", "notebooklm", "joyland", "gemini-cloud-assist")) {
            assertTrue("$id should carry no exclusion list", profile(id).exclusionSelectors.isEmpty())
            assertFalse(
                "$id must not ship an excludedAncestors key to the page",
                script(id).contains("\"excludedAncestors\":")
            )
        }
        // The mechanism itself is in the shared builder, so every profile gets the code; only the
        // data varies. A mechanism that only exists for some profiles is the bug this asserts against.
        assertTrue(script("generic").contains("function isExcludedNode"))
        assertTrue(script("generic").contains("exclusion-discovery"))
    }

    @Test
    fun everyListIsInTheFileAndReachesTheScript() {
        val chatgpt = profile("chatgpt")
        assertTrue(
            "chatgpt's own selectors should survive parsing: ${chatgpt.exclusionSelectors}",
            chatgpt.exclusionSelectors.contains("[data-testid*='thought']")
        )
        val cfg = script("chatgpt")
        assertTrue("the list must reach the page script", cfg.contains("\"excludedAncestors\":\""))
        assertTrue(
            "the first selector of the merged list must be in the shipped cfg",
            cfg.contains("[data-testid*='thought']")
        )
    }

    @Test
    fun theSharedChromeListIsPrependableAndNotDuplicated() {
        // The shared furniture (menus, dialogs, toolbars, buttons) is written once at the top of the
        // file and prepended to a profile's own list; a profile that repeats one of those selectors
        // must not end up with it twice.
        val base = JSONObject(profilesFile.readText()).getJSONArray("discoveryExclusionsBase")
        assertTrue("the shared list should not be empty", base.length() > 10)
        val baseList = (0 until base.length()).map { base.getString(it) }
        val chatgpt = profile("chatgpt").exclusionSelectors
        assertTrue("the shared list is prepended", chatgpt.take(baseList.size) == baseList)
        assertEquals("no selector appears twice", chatgpt.size, chatgpt.toSet().size)

        val duplicated = ScraperConfigRepository.parseConfigJson(
            """
            {
              "version": 13,
              "discoveryExclusionsBase": ["nav", "[role='dialog']"],
              "profiles": [
                {
                  "providerId": "chatgpt", "displayName": "ChatGPT", "hostPatterns": ["chatgpt.com"],
                  "messageTurnSelector": "article", "userMessageSelector": ".u",
                  "assistantMessageSelector": ".a", "codeBlockSelector": "pre code",
                  "stripSelectors": [],
                  "exclusionSelectors": ["[role='dialog']", "[data-testid*='thought']"]
                }
              ]
            }
            """.trimIndent()
        ).profiles.single()
        assertEquals(
            listOf("nav", "[role='dialog']", "[data-testid*='thought']"),
            duplicated.exclusionSelectors
        )
    }

    @Test
    fun theExclusionFilterCannotReachAPositiveMatch() {
        val generated = script("chatgpt")
        val priority3 = generated.indexOf("// Priority 3")
        assertTrue("the fallback marker should be in the script", priority3 > 0)

        // Defined early (functions are hoisted), but called nowhere before the fallback: no priority
        // that reads a profile selector can be filtered by these lists.
        assertTrue(
            "isExcludedNode should be defined before the fallback",
            generated.substring(0, priority3).contains("function isExcludedNode")
        )
        assertFalse(
            "no call site may exist before the fallback",
            generated.substring(0, priority3).contains("!isExcludedNode(el)")
        )
        assertTrue(generated.contains("&& !isExcludedNode(el) &&"))
        assertTrue(generated.contains("|| isExcludedNode(child) ||"))
        assertTrue(
            "the first call site is inside the fallback",
            generated.indexOf("!isExcludedNode(el)") > priority3
        )

        // The filter is armed only inside the `items.length === 0` block, so a positive match stops
        // the fallback before the lists are ever consulted.
        val armed = generated.indexOf("useExclusionFilter = exclusionsUsable();")
        assertTrue("the filter is armed inside the fallback", armed > priority3)
        val fallbackGuard = generated.indexOf("if (items.length === 0) {")
        assertTrue("the arming line comes after the fallback guard", armed > fallbackGuard)

        // Two passes: if the list rejects everything, the second pass runs the fallback exactly as it
        // ran before this round, so a list that does not fit the page cannot cost a capture.
        assertTrue(generated.contains("for (var p3pass = 0; p3pass < 2 && items.length === 0; p3pass++)"))
        assertTrue(generated.contains("if (p3pass === 1) useExclusionFilter = false;"))
    }

    @Test
    fun theDiscoveryLabelRidesTheExistingSelectorVersionField() {
        val raw = JSONObject.quote(
            """
            {"title":"T","url":"https://chatgpt.com/c/x","usedHeuristicFallback":true,
             "extractionTier":"dom_hydrated","matchedVersion":"exclusion-discovery",
             "messages":[{"role":"user","segments":[{"type":"text","language":"","content":"hello there"}]}]}
            """.trimIndent()
        )
        val parsed = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = raw,
            providerId = "chatgpt",
            providerLabel = "ChatGPT",
            fallbackUrl = "https://chatgpt.com/c/x",
            fallbackTitle = "T"
        )
        assertEquals("exclusion-discovery", parsed.matchedSelectorVersion)
        assertTrue(parsed.usedHeuristicFallback)

        // The artefact already prints this field, so a discovered capture is visible in the transcript
        // header without a second field and without a new reader.
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "ChatGPT",
            sourceUrl = "https://chatgpt.com/c/x",
            pageTitle = "T",
            messages = parsed.messages,
            timestampMs = 1766400000000L,
            extractionTier = parsed.extractionTier,
            usedHeuristicFallback = parsed.usedHeuristicFallback,
            selectorVersion = parsed.matchedSelectorVersion
        )
        assertTrue(markdown.contains("- **Selectors**: exclusion-discovery"))
        assertTrue(markdown.contains("heuristic fallback: yes"))

        // A version label is untouched by this round: it still wins when a version produced the turns.
        val versioned = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = JSONObject.quote(
                """{"title":"T","url":"https://chatgpt.com/c/x","matchedVersion":"chatgpt-2026-01","messages":[]}"""
            ),
            providerId = "chatgpt",
            providerLabel = "ChatGPT",
            fallbackUrl = "https://chatgpt.com/c/x",
            fallbackTitle = "T"
        )
        assertEquals("chatgpt-2026-01", versioned.matchedSelectorVersion)
        assertNull(
            "a transcript with no matchedVersion stays null",
            TranscriptExtractor.parseEvaluateJavascriptResult(
                rawEvalResult = JSONObject.quote("""{"messages":[]}"""),
                providerId = "chatgpt",
                providerLabel = "ChatGPT",
                fallbackUrl = "u",
                fallbackTitle = "t"
            ).matchedSelectorVersion
        )
    }

    @Test
    fun theDeliberateOmissionsStayOut() {
        // The source's lists exclude `form`, `pre` and `code` because its extractor re-adds code blocks
        // afterwards, and they exclude the provider's user-turn containers because they are trimming
        // assistant bodies. In a turn-discovery pass those selectors would delete the user's own
        // messages and code-only turns, so they are not shipped, and this test keeps them out.
        val forbidden = setOf(
            "form", "pre", "code", "[role='feed']", "[data-ab-managed]"
        )
        val all = shipped().profiles.flatMap { it.exclusionSelectors }
        assertTrue("the shipped lists should not be empty", all.isNotEmpty())
        for (selector in all) {
            assertFalse("$selector is one of the deliberate omissions", selector in forbidden)
            assertFalse(
                "$selector names a user turn, which discovery must keep",
                selector.contains("user", ignoreCase = true) || selector.contains("human", ignoreCase = true)
            )
            assertFalse(
                "$selector contains a comma, which joinToString would split into two selectors",
                selector.contains(',')
            )
        }
    }
}
