package com.multiai.browser

import com.multiai.browser.scraper.ExtractionSelectors
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptCompleteness
import com.multiai.browser.scraper.TranscriptExtractor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r363: the extraction selectors are a table, and the script reads it.
 *
 * Before this round the extraction script carried its provider markers as literals inside the injected JavaScript:
 * fifteen of them mention ChatGPT's own markers, and the rest name Claude's, Gemini's and DeepSeek's. A page change
 * meant finding every one. These tests pin the table's values, pin that every provider's own selectors still reach
 * the script it is built for, and pin that a selector which misses says which provider and which role.
 *
 * The per-provider test reads `scraper_profiles.json` itself rather than a hand-typed copy of it: a copy would drift
 * from the shipped data and then pass while the app was reading something else.
 */
class ExtractionSelectorsTest {

    /** Walks up from the working directory, because the test's cwd is not fixed across runners (r332). */
    private fun shippedProfiles(): JSONArray {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            for (candidate in listOf(
                File(dir, "app/src/main/assets/scraper_profiles.json"),
                File(dir, "src/main/assets/scraper_profiles.json")
            )) {
                if (candidate.isFile) {
                    return JSONObject(candidate.readText()).getJSONArray("profiles")
                }
            }
            dir = dir.parentFile
        }
        throw AssertionError("scraper_profiles.json not found above " + File("").absolutePath)
    }

    private fun profileOf(entry: JSONObject): ScraperProfile = ScraperProfile(
        providerId = entry.getString("providerId"),
        displayName = entry.optString("displayName", entry.getString("providerId")),
        hostPatterns = emptyList(),
        messageTurnSelector = entry.optString("messageTurnSelector", ""),
        userMessageSelector = entry.optString("userMessageSelector", ""),
        assistantMessageSelector = entry.optString("assistantMessageSelector", ""),
        codeBlockSelector = entry.optString("codeBlockSelector", "pre code"),
        stripSelectors = emptyList()
    )

    // ── the table's own values ──────────────────────────────────────────────────────────────────────

    @Test
    fun theShippedRowHoldsTheMarkersTheScriptUsedToCarry() {
        val row = ExtractionSelectors.SHIPPED
        // ChatGPT's turn test id, used both as a regex and as a selector prefix.
        assertEquals("conversation-turn-", row.turnTestIdPrefix)
        // The role attributes the reader tries, in order.
        assertEquals(
            listOf("data-message-author-role", "data-turn", "data-author", "data-role"),
            row.roleAttributes
        )
        assertEquals("[data-message-author-role], [data-turn], [data-author]", row.roleAttributeSelector)
        assertEquals(".user-message-bubble-color, .bg-user-message, [class*=\"user-message\"]", row.userBubbles)
        assertEquals(".markdown, .prose", row.assistantContent)
        assertEquals(
            ".markdown, .prose, [data-testid='copy-turn-action-button']",
            row.assistantMarkers
        )
        // r390: widened from the DeepSeek markers alone. Every provider that marks a reasoning part is named here,
        // because a reasoning block no list names is text the transcript silently loses.
        assertEquals(
            ".ds-think-content, .ds-thinking, model-thoughts, [data-message-part-type='thinking'], " +
                "[data-message-part-type='reasoning'], .mistral-thinking, .le-chat-thinking, .thinking-panel, " +
                "[data-testid='thinking'], [data-testid='reasoning']",
            row.reasoningPanels
        )
        assertEquals(
            ".md-code-block-infostring, .code-block-decoration > span, .code-header-actions span",
            row.codeBadge
        )
        // The sixteen turn candidates, in the order they were in before this round.
        assertEquals(16, row.individualTurnSelectors.size)
        assertEquals("article[data-testid^=\"conversation-turn-\"]", row.individualTurnSelectors.first())
        assertEquals("[role=\"article\"]", row.individualTurnSelectors.last())
        assertEquals(
            "article[data-testid^=\"conversation-turn-\"], [data-turn-key], user-query, model-response",
            row.structuralTurnMarkers
        )
        // Two selectors that look alike and are not the same: Priority 1A does not read the role attribute, the
        // live-mount count does.
        assertEquals("article[data-testid^=\"conversation-turn-\"], [data-turn-key]", row.chatGptTurnSelector)
        assertEquals(
            "article[data-testid^=\"conversation-turn-\"], [data-turn-key], [data-message-author-role]",
            row.liveTurnSelector
        )
        assertEquals(
            "user-query, .user-query-container, [data-test-id=\"user-query\"], .query-text",
            row.geminiUserRoots
        )
        assertEquals(
            "model-response, .model-response-text, message-content, .markdown, " +
                "[data-test-id=\"model-response\"]",
            row.geminiAssistantRoots
        )
        assertEquals(
            ".markdown, .prose, .user-message-bubble-color, .bg-user-message, .whitespace-pre-wrap",
            row.contentSignals
        )
    }

    @Test
    fun everyProviderSharesTheBaselineTodayBecauseNoneDiffersYet() {
        // The honest state of the table: one row. A provider that needs its own is added to the override map and
        // stops sharing the baseline, with no edit to the script.
        assertTrue(ExtractionSelectors.providersWithOwnRow().isEmpty())
        assertSame(ExtractionSelectors.SHIPPED, ExtractionSelectors.forProvider("chatgpt"))
        assertSame(ExtractionSelectors.SHIPPED, ExtractionSelectors.forProvider("gemini"))
        // The lookup is case- and whitespace-insensitive, so a config that spells a provider oddly still matches.
        assertSame(ExtractionSelectors.SHIPPED, ExtractionSelectors.forProvider(" ChatGPT "))
        assertSame(ExtractionSelectors.SHIPPED, ExtractionSelectors.forProvider(""))
    }

    // ── every provider's own selectors still reach its script ──────────────────────────────────────

    @Test
    fun everyShippedProviderSelectorReachesTheScriptBuiltForIt() {
        val profiles = shippedProfiles()
        assertTrue("the shipped profile list is empty", profiles.length() > 0)
        var checked = 0
        for (index in 0 until profiles.length()) {
            val entry = profiles.optJSONObject(index) ?: continue
            val profile = profileOf(entry)
            val script = TranscriptExtractor.buildExtractionScript(profile)
            for ((role, selector) in listOf(
                "turn" to profile.messageTurnSelector,
                "user" to profile.userMessageSelector,
                "assistant" to profile.assistantMessageSelector
            )) {
                if (selector.isBlank()) continue
                // The profile's selector reaches the page as a JavaScript string literal; JSONObject.quote is what
                // the script builder uses, so the same quoting is what this asserts.
                assertTrue(
                    profile.providerId + " " + role + " selector missing from its script",
                    script.contains(JSONObject.quote(selector))
                )
                checked += 1
            }
        }
        // A loop that checked nothing would pass silently, so the count is asserted too.
        assertTrue("no selector was checked at all", checked > 50)
    }

    /** One provider's script: its own turn selector, and the marker the table says belongs to it. */
    private fun assertProviderScript(providerId: String, marker: String) {
        val profiles = shippedProfiles()
        val entry = (0 until profiles.length())
            .map { profiles.getJSONObject(it) }
            .first { it.getString("providerId") == providerId }
        val profile = profileOf(entry)
        val script = TranscriptExtractor.buildExtractionScript(profile)
        assertTrue(
            providerId + " lost its own turn selector",
            script.contains(JSONObject.quote(profile.messageTurnSelector))
        )
        assertTrue(providerId + " lost its own user selector", script.contains(JSONObject.quote(profile.userMessageSelector)))
        // The markers are joined into one selector string and that whole string is quoted for JavaScript, so a
        // marker is asserted in its escaped form: ChatGPT's carries double quotes, which become \" inside the
        // literal. The other three carry none and are unchanged by the escaping.
        val escapedMarker = marker.replace("\\", "\\\\").replace("\"", "\\\"")
        assertTrue(
            providerId + " script lost the table marker " + marker,
            script.contains(escapedMarker)
        )
        assertTrue(
            providerId + "'s marker must come from the table",
            ExtractionSelectors.SHIPPED.individualTurnSelectors.contains(marker)
        )
    }

    @Test
    fun theChatGptScriptReadsChatGptsOwnMarkers() {
        assertProviderScript("chatgpt", "article[data-testid^=\"conversation-turn-\"]")
    }

    @Test
    fun theClaudeScriptReadsClaudesOwnMarkers() {
        assertProviderScript("claude", ".font-claude-message")
    }

    @Test
    fun theGeminiScriptReadsGeminisOwnMarkers() {
        assertProviderScript("gemini", "user-query")
    }

    @Test
    fun theDeepSeekScriptReadsDeepSeeksOwnMarkers() {
        assertProviderScript("deepseek", ".ds-markdown")
    }

    @Test
    fun theScriptsMarkersAreTheTablesValuesAtEverySite() {
        val row = ExtractionSelectors.SHIPPED
        val script = TranscriptExtractor.buildExtractionScript(profileOf(shippedProfiles().getJSONObject(0)))
        // The turn test id prefix used to be typed into a regex literal and into two selectors. r391 removed the
        // `^prefix(\\d+)$` regex along with the turn-number parity that was its only reader, so what is left to pin is
        // that the prefix still reaches the script from the table rather than being typed into it.
        assertTrue(script, script.contains("/^" + row.turnTestIdPrefix + "/.test("))
        assertTrue(
            "the turn id prefix must arrive from the table",
            script.contains(row.turnTestIdPrefix)
        )
        // The sixteen turn candidates arrive as one joined string, so the array cannot be edited in the script.
        assertTrue(
            script,
            script.contains(
                "var INDIVIDUAL_TURN_SELECTOR = " + JSONObject.quote(row.individualTurnSelectors.joinToString(", ")) + ";"
            )
        )
        // r390: three sites now, not two. The two that strip a reasoning panel out of the turn's own text are still
        // there, and the collector that captures it as its own segment is the third. All three interpolate the
        // table's value; none of them types the marker out.
        assertEquals(
            3,
            Regex(Regex.escape(row.reasoningPanels)).findAll(script).count()
        )
        // And the role attributes are read by name at the three sites that read them.
        assertEquals(
            5,
            Regex(Regex.escape(JSONObject.quote(row.roleAttributes[0]))).findAll(script).count()
        )
    }

    /**
     * r391: the two positional rules came out of the shared script.
     *
     * A turn's number is where it sits in the list, not what it is, and the old body ended with
     * `return index % 2 === 0 ? 'user' : 'assistant'` - so a page that named none of its turns produced a file in
     * which half of them were labelled by arithmetic. The turn-number parity above it was the same guess with one
     * more step. What is left is evidence, and a turn without evidence is dropped and counted.
     */
    @Test
    fun theScriptNeverInventsARoleFromPosition() {
        val script = TranscriptExtractor.buildExtractionScript(profileOf(shippedProfiles().getJSONObject(0)))
        // The rule is about what the code does, so the comment that records what was removed is not evidence of it.
        // Strip comment lines before looking, or this test fails on its own documentation.
        val code = script.lines().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")
        assertFalse(
            "the index parity must not be in the script",
            code.contains("index % 2 === 0 ? 'user' : 'assistant'")
        )
        assertFalse(
            "the turn-number parity must not be in the script",
            code.contains("(turnNum % 2 === 1)")
        )
        // The one way into the turn list, and the count that makes the omission visible.
        assertTrue(script.contains("function pushTurn(els, anchor, role)"))
        assertTrue(script.contains("if (!role) { unclassifiedTurns++; return; }"))
        assertTrue(
            "the count has to reach the payload the file is built from",
            script.contains("unclassifiedTurns: unclassifiedTurns")
        )
    }

    // ── a miss says which provider and which role ─────────────────────────────────────────────────

    @Test
    fun aMissingSelectorNamesTheProviderAndTheRole() {
        val profile = ScraperProfile(
            providerId = "gemini",
            displayName = "Gemini",
            hostPatterns = emptyList(),
            messageTurnSelector = "user-query",
            userMessageSelector = "user-query",
            assistantMessageSelector = "",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        assertEquals(listOf("assistant"), ExtractionSelectors.missingRoles(profile))
        val sentence = ExtractionSelectors.missingSelectorMessage("Gemini", "assistant")
        assertTrue(sentence, sentence.contains("Gemini"))
        assertTrue(sentence, sentence.contains("assistant"))
        assertTrue(sentence, sentence.contains("no assistant selector"))
    }

    @Test
    fun aSelectorThatMatchedNothingNamesTheSelectorToo() {
        val sentence = ExtractionSelectors.missMessage("ChatGPT", "user", "[data-turn='user']")
        assertTrue(sentence, sentence.contains("ChatGPT"))
        assertTrue(sentence, sentence.contains("user selector"))
        assertTrue(sentence, sentence.contains("[data-turn='user']"))
        assertTrue(sentence, sentence.contains("layout has probably changed"))
    }

    @Test
    fun theProfileSelectorForARoleIsTheOneTheSentenceShows() {
        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = emptyList(),
            messageTurnSelector = "article[data-testid^='conversation-turn-']",
            userMessageSelector = "[data-turn='user']",
            assistantMessageSelector = "[data-turn='assistant']",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        assertEquals("article[data-testid^='conversation-turn-']", ExtractionSelectors.selectorForRole(profile, "turn"))
        assertEquals("[data-turn='user']", ExtractionSelectors.selectorForRole(profile, "user"))
        assertEquals("[data-turn='assistant']", ExtractionSelectors.selectorForRole(profile, "assistant"))
        assertEquals("", ExtractionSelectors.selectorForRole(profile, "something-else"))
    }

    @Test
    fun theScriptReportsWhichRoleMissedWhenNothingWasRead() {
        val script = TranscriptExtractor.buildExtractionScript(profileOf(shippedProfiles().getJSONObject(0)))
        assertTrue(script, script.contains("function firstMissedRole()"))
        assertTrue(script, script.contains("selectorMiss: messages.length === 0 ? firstMissedRole() : null"))
        // A capture with messages never reports a miss.
        assertFalse(script, script.contains("selectorMiss: firstMissedRole()"))
    }

    @Test
    fun theParserCarriesTheMissedRoleOntoTheTranscript() {
        val payload = JSONObject().apply {
            put("title", "A page")
            put("url", "https://gemini.google.com/app/1")
            put("usedHeuristicFallback", false)
            put("extractionTier", "dom_hydrated")
            put("selectorMiss", "assistant")
            put("messages", JSONArray())
        }.toString()
        val transcript = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = payload,
            providerId = "gemini",
            providerLabel = "Gemini",
            fallbackUrl = "https://gemini.google.com/app/1",
            fallbackTitle = "A page"
        )
        assertEquals("assistant", transcript.selectorMiss)
        // And a capture that says nothing about a miss carries null rather than an empty string.
        val clean = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = JSONObject().apply {
                put("title", "A page")
                put("messages", JSONArray())
            }.toString(),
            providerId = "gemini",
            providerLabel = "Gemini",
            fallbackUrl = "https://gemini.google.com/app/1",
            fallbackTitle = "A page"
        )
        assertNull(clean.selectorMiss)
    }

    @Test
    fun theRefusalUsesTheMissSentenceInsteadOfTheGenericOne() {
        val generic = TranscriptCompleteness.refusalMessage(
            TranscriptCompleteness.Verdict(complete = false, reason = "the capture holds no messages", emptyCapture = true)
        )
        assertFalse(generic, generic.contains("Gemini"))
        val named = TranscriptCompleteness.refusalMessage(
            TranscriptCompleteness.Verdict(
                complete = false,
                reason = "the capture holds no messages",
                emptyCapture = true,
                selectorMiss = "Nothing was read from this Gemini page: its assistant selector (model-response) " +
                    "matched no elements, so the page's layout has probably changed."
            )
        )
        assertTrue(named, named.contains("Gemini"))
        assertTrue(named, named.contains("assistant selector"))
        assertTrue(named, named.contains("model-response"))
    }
}
