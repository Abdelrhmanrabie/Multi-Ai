package com.multiai.browser

import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.ScraperProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r254: per-provider strip and code-block selectors for the nine profiles added in r253.
 *
 * The failure this guards against is quiet. Until this round the nine carried ChatGPT's strip list, so a
 * Grok transcript was stripped with selectors written for ChatGPT's chrome and Grok's own action bars and
 * thinking panels survived into the brief. Nothing crashes; the output is just wrong, which is the worse
 * kind of wrong.
 *
 * The other direction is the dangerous one. These lists decide what is *deleted* from a transcript, so an
 * over-broad entry eats a line of the conversation and the loss looks like the model's fault. The guard
 * for that is [noStripSelectorDeletesConversationStructure]: no entry may be a bare structural tag, so no
 * profile can strip every `pre`, `div` or `span` on the page.
 *
 * Read the invariants as written, including their exceptions: `generic` is not a site and keeps the
 * shared list; `zai` has no chrome list in any source this round read and says so here rather than
 * pretending.
 */
class ProviderStripAndCodeBlockTest {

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

    private fun profiles(): List<ScraperProfile> =
        ScraperConfigRepository.parseConfigJson(profilesFile.readText()).profiles

    private fun profile(id: String): ScraperProfile =
        profiles().firstOrNull { it.providerId == id }
            ?: throw AssertionError("no profile for $id")

    /** The nine that r253 added, which are the ones this round gives their own lists. */
    private val addedInR253 = listOf(
        "grok", "perplexity", "copilot", "mistral", "qwen", "kimi", "zai", "poe", "meta-ai"
    )

    /**
     * The six entries every profile shares. Chrome by definition: a button, a screen-reader-only label, a
     * hidden node, a separator, a page footer.
     */
    private val sharedBase = listOf(
        "button", ".sr-only", "[aria-hidden='true']", "[role='separator']", "footer", "[role='contentinfo']"
    )

    /**
     * A profile whose strip list is still the shared convention, with the reason. Checked in both
     * directions so this cannot quietly become a list of excuses: an entry here must be one of the nine,
     * and must actually still carry only the shared base.
     */
    private val stillOnConvention: Map<String, String> = mapOf(
        "zai" to "no chrome list in any keeper read: ophel's zai config declares only input, response " +
            "container and stop button, ace's zai parser has no noise selectors, and agent-bubbles does " +
            "not cover chat.z.ai at all"
    )

    @Test
    fun noAddedProfileInheritsChatgptsStripList() {
        val chatgpt = profile("chatgpt").stripSelectors
        for (id in addedInR253) {
            val strip = profile(id).stripSelectors
            if (stillOnConvention.containsKey(id)) continue
            assertTrue(
                "$id still carries exactly ChatGPT's strip list, which is the silent copy this round removes",
                strip != chatgpt
            )
        }
    }

    @Test
    fun everyAddedProfileCarriesAtLeastOneSelectorOfItsOwn() {
        val chatgpt = profile("chatgpt").stripSelectors.toSet()
        for (id in addedInR253) {
            if (stillOnConvention.containsKey(id)) continue
            val own = profile(id).stripSelectors.toSet() - sharedBase.toSet() - chatgpt
            assertTrue("$id adds no selector that is not shared base or ChatGPT's", own.isNotEmpty())
        }
    }

    @Test
    fun theConventionExceptionsNameRealProfilesAndReallyAreOnTheConvention() {
        val ids = profiles().map { it.providerId }
        for ((id, reason) in stillOnConvention) {
            assertTrue("$id is not a profile", id in ids)
            assertTrue("$id has an empty reason", reason.isNotBlank())
            assertEquals(
                "$id is listed as still on the convention but carries more than the shared base",
                sharedBase.toSet(),
                profile(id).stripSelectors.toSet()
            )
        }
    }

    @Test
    fun noStripSelectorDeletesConversationStructure() {
        // A bare tag here would delete every such element on the page, including the conversation itself.
        val structural = setOf(
            "pre", "code", "p", "div", "span", "li", "ul", "ol", "table", "tr", "td",
            "article", "main", "section", "header", "h1", "h2", "h3", "h4", "h5", "h6",
            "blockquote", "strong", "em", "a", "img", "body", "html", "*"
        )
        for (p in profiles()) {
            for (entry in p.stripSelectors) {
                val normalised = entry.trim().lowercase()
                assertTrue(
                    "${p.providerId} strips the bare element '$entry', which can delete conversation content",
                    normalised !in structural
                )
                assertTrue(
                    "${p.providerId} has an empty strip entry",
                    normalised.isNotEmpty()
                )
            }
        }
    }

    @Test
    fun everyCodeBlockSelectorCanStillFindAPlainPre() {
        for (p in profiles()) {
            assertTrue(
                "${p.providerId} has no code block selector",
                p.codeBlockSelector.isNotBlank()
            )
            assertTrue(
                "${p.providerId} code block selector does not fall back to a plain <pre>, so a code " +
                    "block the provider renders as a bare pre is lost: ${p.codeBlockSelector}",
                p.codeBlockSelector.contains("pre")
            )
        }
    }

    @Test
    fun zaiFindsCodeMirrorBlocksRatherThanOnlyPre() {
        // ace's zai parser rebuilds code blocks from CodeMirror 6 (.cm-editor, .cm-line), which is not a
        // <pre> at all. If this selector ever loses .cm-editor, every z.ai code block silently disappears.
        val selector = profile("zai").codeBlockSelector
        assertTrue("zai must look for CodeMirror blocks: $selector", selector.contains(".cm-editor"))
        assertTrue("zai must keep the plain-pre fallback: $selector", selector.contains("pre"))
    }

    @Test
    fun genericIsNotASiteAndKeepsTheSharedConvention() {
        // The catch-all is not a provider: it has no hosts, and it must not be given a provider's chrome.
        val generic = profile(ScraperProfile.GENERIC_PROFILE_ID)
        assertTrue("generic must not declare hosts", generic.hostPatterns.isEmpty())
        assertTrue(
            "generic must not carry a provider's code-block selector: ${generic.codeBlockSelector}",
            generic.codeBlockSelector == "pre code, pre"
        )
    }
}
