package com.multiai.browser

import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.SelectorVersion
import com.multiai.browser.scraper.SelectorVersioning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The versioned selector table (row 1 of the comparison map): a provider redesign should be a row
 * appended to a file, and a page that has not migrated yet should still read from the older row.
 */
class SelectorVersioningTest {

    private fun v(label: String, released: String, turn: String, assistant: String) = SelectorVersion(
        label = label,
        releasedAt = released,
        messageTurnSelector = turn,
        userMessageSelector = turn,
        assistantMessageSelector = assistant,
        codeBlockSelector = "pre code"
    )

    private val older = v("2025-06-legacy", "2025-06", "article[data-testid^='conversation-turn-']", ".markdown")
    private val newer = v("2026-11-turns", "2026-11", "[data-turn]", "[data-turn='assistant']")

    @Test
    fun theNewestVersionComesFirstWhateverOrderTheFileListsThemIn() {
        assertEquals(listOf(newer, older), SelectorVersioning.newestFirst(listOf(older, newer)))
        assertEquals(listOf(newer, older), SelectorVersioning.newestFirst(listOf(newer, older)))
    }

    @Test
    fun theNewestVersionThatMatchesThePageWins() {
        val chosen = SelectorVersioning.choose(listOf(older, newer)) { it.label == "2025-06-legacy" }
        assertEquals(older, chosen)
    }

    @Test
    fun anOlderVersionStillReadsWhenTheNewOneNoLongerMatches() {
        // The whole point: the provider redesigned, the new selectors are dead, the old ones still
        // describe the page that is on screen.
        val chosen = SelectorVersioning.choose(listOf(older, newer)) { version ->
            version.messageTurnSelector.contains("conversation-turn")
        }
        assertEquals(older, chosen)
    }

    @Test
    fun noMatchIsNullRatherThanTheOldestVersionByDefault() {
        // Falling back to "some version" would read the wrong elements and produce a transcript that
        // looks plausible and is not the conversation.
        assertNull(SelectorVersioning.choose(listOf(older, newer)) { false })
    }

    @Test
    fun aVersionWithNoUsableSelectorsIsNotAVersion() {
        assertTrue(older.hasSelectors())
        assertTrue(!v("broken", "2026-12", "", "").hasSelectors())
        assertTrue(!v("half", "2026-12", "[data-turn]", "").hasSelectors())
    }

    @Test
    fun theParserReadsVersionsAndDropsUnusableOnes() {
        val json = """
            {
              "version": 10,
              "profiles": [
                {
                  "providerId": "chatgpt",
                  "displayName": "ChatGPT",
                  "hostPatterns": ["chatgpt.com"],
                  "messageTurnSelector": "[data-turn]",
                  "userMessageSelector": "[data-turn='user']",
                  "assistantMessageSelector": "[data-turn='assistant']",
                  "codeBlockSelector": "pre code",
                  "stripSelectors": [],
                  "versions": [
                    { "label": "2025-06-legacy", "releasedAt": "2025-06",
                      "messageTurnSelector": "article[data-testid^='conversation-turn-']",
                      "userMessageSelector": "[data-message-author-role='user']",
                      "assistantMessageSelector": ".markdown", "codeBlockSelector": "pre code" },
                    { "label": "broken", "releasedAt": "2026-01",
                      "messageTurnSelector": "", "assistantMessageSelector": "" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val config = ScraperConfigRepository.parseConfigJson(json)
        val profile = config.profiles.single()
        assertEquals(1, profile.versions.size)
        assertEquals("2025-06-legacy", profile.versions.single().label)
        // The flat fields are untouched: a profile with versions still describes itself the old way.
        assertEquals("[data-turn]", profile.messageTurnSelector)
    }

    @Test
    fun aProfileWithNoVersionsParsesExactlyAsBefore() {
        val json = """
            {
              "version": 9,
              "profiles": [
                {
                  "providerId": "claude",
                  "displayName": "Claude",
                  "hostPatterns": ["claude.ai"],
                  "messageTurnSelector": "[data-testid='user-message']",
                  "userMessageSelector": "[data-testid='user-message']",
                  "assistantMessageSelector": ".font-claude-message",
                  "codeBlockSelector": "pre code",
                  "stripSelectors": []
                }
              ]
            }
        """.trimIndent()

        val profile = ScraperConfigRepository.parseConfigJson(json).profiles.single()
        assertTrue(profile.versions.isEmpty())
        assertEquals(".font-claude-message", profile.assistantMessageSelector)
    }

    private fun profileWithVersions(): com.multiai.browser.scraper.ScraperProfile =
        com.multiai.browser.scraper.ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "[data-turn]",
            userMessageSelector = "[data-turn='user']",
            assistantMessageSelector = "[data-turn='assistant']",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList(),
            // Deliberately in the wrong order: the script must receive them newest first.
            versions = listOf(older, newer)
        )

    @Test
    fun theExtractionScriptReceivesTheGenerationsNewestFirstAndResolvesThemInThePage() {
        val script = com.multiai.browser.scraper.TranscriptExtractor.buildExtractionScript(profileWithVersions())

        // The resolver is present and only runs when there are versions to resolve.
        assertTrue(script.contains("cfg.matchedVersion"))
        assertTrue(script.contains("cfg.versions.length"))

        // Newest first: the newer label appears before the older one in the emitted JSON.
        val newerAt = script.indexOf("2026-11-turns")
        val olderAt = script.indexOf("2025-06-legacy")
        assertTrue("both labels must be present", newerAt >= 0 && olderAt >= 0)
        assertTrue("newest must be emitted first", newerAt < olderAt)
    }

    @Test
    fun aProfileWithNoVersionsEmitsNoResolver() {
        val profile = profileWithVersions().copy(versions = emptyList())
        val script = com.multiai.browser.scraper.TranscriptExtractor.buildExtractionScript(profile)
        // The resolver block is emitted with the script but finds nothing to do; the flat selectors are
        // what the page uses, which is the behaviour every page had before versions existed.
        assertTrue(script.contains("\"messageTurnSelector\":\"[data-turn]\""))
        assertTrue(!script.contains("\"versions\":"))
    }

    @Test
    fun theManualCaptureScriptResolvesTheSameGenerationsAsTheWholePageScan() {
        // The renderer path and the scan path must agree about which selectors describe the page, or a
        // handoff rendered turn by turn would use a different generation than the transcript it feeds.
        val script = com.multiai.browser.scraper.TranscriptExtractor.buildManualCaptureScript(
            profileWithVersions(),
            sessionId = "ses_test"
        )
        assertTrue(script.contains("cfg.versions.length"))
        assertTrue(script.contains("cfg.matchedVersion"))
        val newerAt = script.indexOf("2026-11-turns")
        val olderAt = script.indexOf("2025-06-legacy")
        assertTrue("both labels must be present", newerAt >= 0 && olderAt >= 0)
        assertTrue("newest must be emitted first", newerAt < olderAt)
    }

    @Test
    fun theTranscriptRecordsWhichGenerationThePageResolvedTo() {
        val payload = """
            {
              "title": "Chat",
              "url": "https://chatgpt.com/c/1",
              "extractionTier": "dom_hydrated",
              "matchedVersion": "2026-11-turns",
              "messages": [
                { "role": "user", "segments": [ { "type": "text", "content": "hi" } ] }
              ]
            }
        """.trimIndent()
        val transcript = com.multiai.browser.scraper.TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = payload,
            providerId = "chatgpt",
            providerLabel = "ChatGPT",
            fallbackUrl = "https://chatgpt.com",
            fallbackTitle = "ChatGPT"
        )
        assertEquals("2026-11-turns", transcript.matchedSelectorVersion)
    }

    @Test
    fun aTranscriptFromAProfileWithNoVersionsRecordsNothing() {
        val payload = """
            { "title": "Chat", "url": "https://chatgpt.com/c/1", "matchedVersion": null,
              "messages": [ { "role": "user", "segments": [ { "type": "text", "content": "hi" } ] } ] }
        """.trimIndent()
        val transcript = com.multiai.browser.scraper.TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = payload,
            providerId = "chatgpt",
            providerLabel = "ChatGPT",
            fallbackUrl = "https://chatgpt.com",
            fallbackTitle = "ChatGPT"
        )
        org.junit.Assert.assertNull(transcript.matchedSelectorVersion)
    }
}
