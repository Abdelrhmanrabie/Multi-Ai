package com.multiai.browser

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.ScraperProfile
import com.multiai.browser.scraper.TranscriptExtractor
import com.multiai.browser.scraper.TranscriptSegment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptExtractorTest {

    @Test
    fun formatsChronologicalMessagesAndTripleBacktickCodeBlocks() {
        val messages = listOf(
            ExtractedMessage(
                role = "user",
                segments = listOf(
                    TranscriptSegment(type = "text", language = "", content = "Write a Kotlin data class.")
                )
            ),
            ExtractedMessage(
                role = "assistant",
                segments = listOf(
                    TranscriptSegment(type = "text", language = "", content = "Here is a concise example:"),
                    TranscriptSegment(
                        type = "code",
                        language = "kotlin",
                        content = "data class Tab(val id: String, val url: String)"
                    )
                )
            )
        )

        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Claude",
            sourceUrl = "https://claude.ai/chat/123",
            pageTitle = "Kotlin Data Class",
            messages = messages,
            timestampMs = 1764004484000L
        )

        assertTrue(markdown.contains("> **Note:** Messages are listed in chronological order starting with the user's opening prompt (Turn 1 = User, Turn 2 = AI, etc., unless consecutive messages were sent)."))
        assertTrue(markdown.contains("### Turn 1"))
        assertTrue(markdown.contains("### Turn 2"))
        assertTrue(markdown.contains("```kotlin\ndata class Tab(val id: String, val url: String)\n```"))
        assertTrue(markdown.indexOf("### Turn 1") < markdown.indexOf("### Turn 2"))
    }

    @Test
    fun extractionScriptIncludesMainHeuristicFallbackAndParsesFlag() {
        val profile = ScraperProfile(
            providerId = "claude",
            displayName = "Claude",
            hostPatterns = listOf("claude.ai"),
            messageTurnSelector = "[data-testid='turn']",
            userMessageSelector = "[data-testid='user-msg']",
            assistantMessageSelector = "[data-testid='assistant-msg']",
            codeBlockSelector = "pre code, pre",
            stripSelectors = listOf("button")
        )
        val script = TranscriptExtractor.buildExtractionScript(profile)
        assertTrue(script.contains("document.querySelector('main')"))
        assertTrue(script.contains("usedHeuristicFallback"))

        val fallbackJson = """
            {
              "title": "Fallback Session",
              "url": "https://claude.ai/chat/fallback",
              "usedHeuristicFallback": true,
              "messages": [
                { "role": "user", "segments": [{ "type": "text", "language": "", "content": "Recover broken DOM" }] }
              ]
            }
        """.trimIndent()
        val parsed = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = fallbackJson,
            providerId = "claude",
            providerLabel = "Claude #1",
            fallbackUrl = "https://claude.ai",
            fallbackTitle = "Claude"
        )
        assertTrue(parsed.usedHeuristicFallback)
        assertFalse(parsed.messages.isEmpty())
    }

    @Test
    fun extractionScriptFormatsMarkdownHeadingsListsAndProviderFilename() {
        val profile = ScraperProfile(
            providerId = "gemini",
            displayName = "Gemini",
            hostPatterns = listOf("gemini.google.com"),
            messageTurnSelector = "user-query, model-response",
            userMessageSelector = "user-query",
            assistantMessageSelector = "model-response",
            codeBlockSelector = "pre code",
            stripSelectors = listOf("button")
        )
        val script = TranscriptExtractor.buildExtractionScript(profile)
        assertTrue(script.contains("tag.match(/^h([1-6])$/)"))
        assertTrue(script.contains("tag === 'ul' || tag === 'ol'"))
        assertTrue(script.contains("listContext.ordered"))
        assertTrue(script.contains("tag === 'code'"))

        val ts = 1764004484000L
        val safeProvider = "Gemini #1".replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
        assertTrue(safeProvider == "Gemini_1")
        val md = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "Gemini",
            sourceUrl = "https://gemini.google.com/app",
            pageTitle = "Compose Insets",
            messages = listOf(
                ExtractedMessage(
                    role = "assistant",
                    segments = listOf(
                        TranscriptSegment(
                            type = "text",
                            language = "",
                            content = "## Fix Checklist\n\n- Apply `statusBarsPadding()`\n- Apply `imePadding()`"
                        )
                    )
                )
            ),
            timestampMs = ts
        )
        assertTrue(md.contains("# Compose Insets"))
        assertTrue(md.contains("- **Provider**: Gemini"))
        assertTrue(md.contains("## Fix Checklist"))
        assertTrue(md.contains("- Apply `statusBarsPadding()`"))
    }

    @Test
    fun extractionScriptPrioritizesRoleAttributesExcludesBoilerplateAndGroupsSemanticTurns() {
        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "[data-message-author-role], article[data-testid^='conversation-turn-']",
            userMessageSelector = "[data-message-author-role='user']",
            assistantMessageSelector = "[data-message-author-role='assistant']",
            codeBlockSelector = "pre code, pre",
            stripSelectors = listOf("button", "footer", "[role='contentinfo']")
        )
        val script = TranscriptExtractor.buildExtractionScript(profile)

        assertTrue(script.contains("article[data-testid^=\"conversation-turn-\"]") || script.contains("article[data-testid^="))
        assertTrue(script.contains("whitespace-pre-wrap"))
        assertTrue(script.contains("get better writing help"))
        assertTrue(script.contains("log in for more personalized help"))
        assertTrue(script.contains("chatgpt is ai and can make mistakes"))
        assertTrue(script.contains("you'll get smarter responses"))
        assertTrue(script.contains("sign up for free"))
        assertTrue(script.contains("[role='contentinfo']"))
        assertTrue(script.contains("el.contains(seen[i])") || script.contains("other.contains(el)"))
    }

    @Test
    fun extractionScriptHandlesChatGptGuestUcTurnsAndSkipsEmptySrOnlyHeadings() {
        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "article[data-testid^='conversation-turn-'], [data-message-author-role], [data-turn]",
            userMessageSelector = "[data-message-author-role='user'], [data-turn='user']",
            assistantMessageSelector = "[data-message-author-role='assistant'], [data-turn='assistant']",
            codeBlockSelector = "pre code, pre",
            stripSelectors = listOf("button", ".sr-only", "[data-testid='copy-turn-action-button']", "footer", "[role='contentinfo']")
        )
        val script = TranscriptExtractor.buildExtractionScript(profile)

        assertTrue(script.contains("user-message-bubble-color"))
        assertTrue(script.contains("conversation-turn-"))
        assertTrue(script.contains("isRootContainer"))
        assertTrue(script.contains("hasMultipleDescendantTurns"))
        assertTrue(script.contains("if (!headingBody ||"))
        assertTrue(script.contains(".sr-only"))
    }

    @Test
    fun deepScrollHydrationScriptEnforcesMutationObserverAndSpinnerSettling() {
        val hydrator = TranscriptExtractor.buildScrollUpHydrationScript()
        assertTrue(hydrator.contains("maxIterations: 200"))
        assertTrue(hydrator.contains("1800"))
        assertTrue(hydrator.contains("topStableCycles >= 8"))
        assertTrue(hydrator.contains("historyBoundaryReached"))
        assertTrue(hydrator.contains("scroll_container_missing_for_long_history"))
        // r361: the single "limit reached" reason split in two, so a file can say whether the clock or the
        // step ceiling stopped the sweep. The old string no longer exists in the script.
        assertTrue(hydrator.contains("hydration_iteration_limit"))
        assertTrue(hydrator.contains("hydration_clock_limit_still_loading"))
        assertTrue(hydrator.contains("MutationObserver"))
        assertTrue(hydrator.contains("WheelEvent"))
        assertTrue(hydrator.contains("[role=\"progressbar\"], mat-spinner, .loading"))
        assertTrue(hydrator.contains("scroller.scrollTo"))
        assertTrue(hydrator.contains("fastExit: true"))
        assertTrue(hydrator.contains("renderedTurns < 6"))
        assertTrue(hydrator.contains("promoteLazyResources"))
        assertTrue(hydrator.contains("characterData: true"))
    }

    @Test
    fun tier1SessionApiParsersWalkChatGptTreeClaudeMessagesAndDeepSeekHistoryCleanly() {
        val chatGptJson = """
            {
              "title": "Kotlin Coroutines Audit",
              "current_node": "n4",
              "mapping": {
                "root": { "id": "root", "parent": null, "message": null },
                "n1": {
                  "id": "n1",
                  "parent": "root",
                  "message": {
                    "author": { "role": "user" },
                    "content": { "content_type": "text", "parts": ["Explain structured concurrency"] }
                  }
                },
                "n2_abandoned": {
                  "id": "n2_abandoned",
                  "parent": "n1",
                  "message": {
                    "author": { "role": "assistant" },
                    "content": { "content_type": "text", "parts": ["Old abandoned branch"] }
                  }
                },
                "n3": {
                  "id": "n3",
                  "parent": "n1",
                  "message": {
                    "author": { "role": "assistant" },
                    "content": { "content_type": "text", "parts": ["Use `coroutineScope`:\n```kotlin\nsuspend fun load() = coroutineScope { }\n```"] }
                  }
                },
                "n4": {
                  "id": "n4",
                  "parent": "n3",
                  "message": {
                    "author": { "role": "user" },
                    "content": { "content_type": "text", "parts": ["Thanks!"] }
                  }
                }
              }
            }
        """.trimIndent()

        val chatGptParsed = TranscriptExtractor.parseChatGptConversationJson(chatGptJson)!!
        assertTrue(chatGptParsed.extractionTier == "session_api")
        assertTrue(chatGptParsed.messages.size == 3)
        assertTrue(chatGptParsed.codeBlockCount == 1)
        assertFalse(chatGptParsed.markdownContent.contains("Old abandoned branch"))
        assertTrue(chatGptParsed.markdownContent.contains("```kotlin\nsuspend fun load() = coroutineScope { }\n```"))

        val claudeJson = """
            {
              "name": "Room Migration",
              "current_leaf_message_uuid": "m2",
              "chat_messages": [
                {
                  "uuid": "m1",
                  "sender": "human",
                  "parent_message_uuid": "00000000-0000-4000-8000-000000000000",
                  "content": [{ "type": "text", "text": "How do I migrate Room v3 to v4?" }]
                },
                {
                  "uuid": "m2",
                  "sender": "assistant",
                  "parent_message_uuid": "m1",
                  "content": [{ "type": "text", "text": "Define `MIGRATION_3_4` cleanly." }]
                }
              ]
            }
        """.trimIndent()

        val claudeParsed = TranscriptExtractor.parseClaudeConversationJson(claudeJson)!!
        assertTrue(claudeParsed.extractionTier == "session_api")
        assertTrue(claudeParsed.messages.size == 2)
        assertTrue(claudeParsed.messages[0].role == "user")
        assertTrue(claudeParsed.messages[1].role == "assistant")

        val deepSeekJson = """
            {
              "data": {
                "biz_data": {
                  "chat_session": { "title": "WebView Cookie Jar" },
                  "chat_messages": [
                    { "role": "USER", "fragments": [{ "type": "REQUEST", "content": "Check CookieManager" }] },
                    { "role": "ASSISTANT", "fragments": [{ "type": "THINK", "content": "internal reasoning" }, { "type": "RESPONSE", "content": "Call flush()." }] }
                  ]
                }
              }
            }
        """.trimIndent()

        val dsParsed = TranscriptExtractor.parseDeepSeekHistoryJson(deepSeekJson)!!
        assertTrue(dsParsed.extractionTier == "session_api")
        assertTrue(dsParsed.messages.size == 2)
        assertFalse(dsParsed.markdownContent.contains("internal reasoning"))
        assertTrue(dsParsed.markdownContent.contains("Call flush()."))
    }

    @Test
    fun tier1FetchScriptAndTier2AstMarkdownSupportTablesBlockquotesAndSilentFallback() {
        val fetchScript = TranscriptExtractor.buildSessionApiFetchScript("chatgpt")
        assertTrue(fetchScript.contains("/api/auth/session"))
        assertTrue(fetchScript.contains("/backend-api/conversation/"))
        assertTrue(fetchScript.contains("/api/organizations"))
        // r291: DeepSeek left this tier - its reader is PageDataLayer now, so this script must not
        // carry the history_messages fetch any more.
        assertFalse(fetchScript.contains("/api/v0/chat/history_messages"))
        assertTrue(fetchScript.contains("credentials: 'include'"))
        assertTrue(fetchScript.contains("finishFail"))

        val statusScript = TranscriptExtractor.buildSessionApiStatusScript()
        assertTrue(statusScript.contains("__multiAiSessionFetchState"))

        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "article[data-testid^='conversation-turn-']",
            userMessageSelector = "[data-message-author-role='user']",
            assistantMessageSelector = "[data-message-author-role='assistant']",
            codeBlockSelector = "pre code, pre",
            stripSelectors = listOf("button")
        )
        val extractScript = TranscriptExtractor.buildExtractionScript(profile)
        assertTrue(extractScript.contains("walkTable"))
        assertTrue(extractScript.contains("tag === 'blockquote'"))
        assertTrue(extractScript.contains("tag === 'strong'"))
        assertTrue(extractScript.contains("tag === 'a'"))
        assertTrue(extractScript.contains("listContext.depth"))
    }

    @Test
    fun chatGptTier1HandlesCanvasReplayCitationsDilFallbackAndContinuations() {
        val complexJson = """
            {
              "title": "Canvas & Citations Audit",
              "current_node": "n_assist_cont",
              "mapping": {
                "root": { "id": "root", "parent": null, "message": null },
                "n_sys": {
                  "id": "n_sys",
                  "parent": "root",
                  "message": {
                    "author": { "role": "system" },
                    "content": { "content_type": "text", "parts": ["Hidden system prompt"] }
                  }
                },
                "n_user": {
                  "id": "n_user",
                  "parent": "n_sys",
                  "message": {
                    "author": { "role": "user" },
                    "metadata": { "attachments": [{ "name": "spec.md", "mime_type": "text/markdown" }] },
                    "content": { "content_type": "text", "parts": ["Build Canvas doc with citations"] }
                  }
                },
                "n_preamble": {
                  "id": "n_preamble",
                  "parent": "n_user",
                  "message": {
                    "author": { "role": "assistant" },
                    "content": { "content_type": "text", "parts": ["Thinking preamble to drop"] }
                  }
                },
                "n_thoughts": {
                  "id": "n_thoughts",
                  "parent": "n_preamble",
                  "message": {
                    "author": { "role": "assistant" },
                    "content": { "content_type": "thoughts", "thoughts": [] }
                  }
                },
                "n_canvas_create_call": {
                  "id": "n_canvas_create_call",
                  "parent": "n_thoughts",
                  "message": {
                    "author": { "role": "assistant" },
                    "recipient": "canmore.create_textdoc",
                    "content": {
                      "content_type": "code",
                      "text": "{\"name\":\"app.ts\",\"type\":\"code/typescript\",\"content\":\"const v = 1;\\nexport default v;\"}"
                    }
                  }
                },
                "n_canvas_create_res": {
                  "id": "n_canvas_create_res",
                  "parent": "n_canvas_create_call",
                  "message": {
                    "author": { "role": "tool", "name": "canmore.create_textdoc" },
                    "metadata": {
                      "canvas": {
                        "textdoc_id": "doc_1",
                        "textdoc_type": "code/typescript",
                        "title": "app.ts",
                        "version": 1
                      }
                    },
                    "content": { "content_type": "text", "parts": ["Created"] }
                  }
                },
                "n_canvas_update_call": {
                  "id": "n_canvas_update_call",
                  "parent": "n_canvas_create_res",
                  "message": {
                    "author": { "role": "assistant" },
                    "recipient": "canmore.update_textdoc",
                    "content": {
                      "content_type": "code",
                      "text": "{\"updates\":[{\"pattern\":\"const v = 1;\",\"replacement\":\"const v = 2;\",\"multiple\":false}]}"
                    }
                  }
                },
                "n_canvas_update_res": {
                  "id": "n_canvas_update_res",
                  "parent": "n_canvas_update_call",
                  "message": {
                    "author": { "role": "tool", "name": "canmore.update_textdoc" },
                    "metadata": {
                      "canvas": {
                        "textdoc_id": "doc_1",
                        "textdoc_type": "code/typescript",
                        "title": "app.ts",
                        "from_version": 1,
                        "version": 2
                      }
                    },
                    "content": { "content_type": "text", "parts": ["Updated"] }
                  }
                },
                "n_assist_main": {
                  "id": "n_assist_main",
                  "parent": "n_canvas_update_res",
                  "message": {
                    "author": { "role": "assistant" },
                    "recipient": "all",
                    "metadata": {
                      "model_dil_v2": {
                        "fallbackMarkdown": "Confirmed <escape>**bold**</escape> via [cite1] \uE200url\uE202Guide\uE202https://example.com/guide\uE201 and \uE200entity\uE202[\"library\",\"Kotlin\"]\uE201."
                      },
                      "content_references": [
                        {
                          "matched_text": "[cite1]",
                          "type": "webpage",
                          "items": [{ "title": "Kotlin Docs", "url": "https://kotlinlang.org", "attribution": "Kotlin" }]
                        },
                        {
                          "type": "sources_footnote",
                          "sources": [{ "title": "Official Spec", "url": "https://example.com/spec" }]
                        }
                      ]
                    },
                    "content": { "content_type": "text", "parts": ["Fallback unused text"] }
                  }
                },
                "n_assist_cont": {
                  "id": "n_assist_cont",
                  "parent": "n_assist_main",
                  "message": {
                    "author": { "role": "assistant" },
                    "recipient": "all",
                    "content": { "content_type": "text", "parts": [" Continuation sentence."] }
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = TranscriptExtractor.parseChatGptConversationJson(complexJson)!!
        assertFalse(parsed.markdownContent.contains("Hidden system prompt"))
        assertFalse(parsed.markdownContent.contains("Thinking preamble to drop"))
        assertTrue(parsed.markdownContent.contains("- Attachment: spec.md"))
        assertTrue(parsed.markdownContent.contains("**Canvas Created: app.ts**"))
        assertTrue(parsed.markdownContent.contains("**Canvas Updated: app.ts**"))
        assertTrue(parsed.markdownContent.contains("const v = 2;"))
        assertTrue(parsed.markdownContent.contains("Confirmed **bold**"))
        assertTrue(parsed.markdownContent, parsed.markdownContent.contains("[Kotlin](<https://kotlinlang.org>)"))
        assertTrue(parsed.markdownContent.contains("[Guide](<https://example.com/guide>)"))
        assertTrue(parsed.markdownContent.contains("and Kotlin."))
        assertTrue(parsed.markdownContent.contains("Continuation sentence."))
        assertTrue(parsed.markdownContent.contains("**Sources:**"))
        assertTrue(parsed.markdownContent.contains("[Official Spec](<https://example.com/spec>)"))
        assertFalse(parsed.markdownContent.contains("\uE200"))
    }

    @Test
    fun tier1FetchScriptSupportsGptGizmosShareWorkspacesAndNoLongerDeepSeek() {
        val script = TranscriptExtractor.buildSessionApiFetchScript("chatgpt")
        assertTrue(script.contains("__reactRouterContext"))
        assertTrue(script.contains("/backend-api/share/"))
        assertTrue(script.contains("X-Authorization"))
        assertTrue(script.contains("/api/accounts/check/v4-2023-04-27"))
        assertTrue(script.contains("Chatgpt-Account-Id"))
        assertTrue(script.contains("<antml:thinking"))
        // r291: these two were the DeepSeek branch's own markers. They belong to the parser and to
        // PageDataLayer's reader now, not to this script.
        assertFalse(script.contains("current_message_id"))
        assertFalse(script.contains("ft !== 'SEARCH'"))
    }

    @Test
    fun tier2ScriptsAndDynamicFencesHandleReversedScrollersVirtualizedTurnsAndKatex() {
        val hydrator = TranscriptExtractor.buildScrollUpHydrationScript()
        assertTrue(hydrator.contains("createScrollPosition"))
        assertTrue(hydrator.contains("[data-app-action-timeline-scroll]"))
        assertTrue(hydrator.contains("overflowAnchor"))
        assertTrue(hydrator.contains("__multiAiHydratedTurnSnapshots"))

        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "article[data-testid^='conversation-turn-'], [data-turn-key]",
            userMessageSelector = "[data-message-author-role='user'], .bg-user-message",
            assistantMessageSelector = "[data-message-author-role='assistant']",
            codeBlockSelector = "pre code, pre",
            stripSelectors = listOf("button")
        )
        val extractScript = TranscriptExtractor.buildExtractionScript(profile)
        assertTrue(extractScript.contains("extractKatexTex"))
        assertTrue(extractScript.contains("data-turn-key"))
        assertTrue(extractScript.contains(".bg-user-message"))
        assertTrue(extractScript.contains("__multiAiHydratedTurnSnapshots"))

        val nestedFenceMarkdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = "ChatGPT",
            sourceUrl = "https://chatgpt.com/c/1",
            pageTitle = "Fence Test",
            messages = listOf(
                ExtractedMessage(
                    role = "assistant",
                    segments = listOf(
                        TranscriptSegment(
                            type = "code",
                            language = "markdown",
                            content = "Example:\n```kotlin\nprintln(1)\n```"
                        )
                    )
                )
            ),
            timestampMs = 1764004484000L
        )
        assertTrue(nestedFenceMarkdown.contains("````markdown"))
        assertTrue(nestedFenceMarkdown.contains("\n````"))
        val reparsed = TranscriptExtractor.splitMarkdownIntoSegments(
            "````markdown\nExample:\n```kotlin\nprintln(1)\n```\n````"
        )
        assertTrue(reparsed.size == 1 && reparsed[0].type == "code" && reparsed[0].language == "markdown")
    }

    @Test
    fun tier2ExtractionScriptAppliesTurndownWhitespaceFlankingInlineCodeListsImagesAndTables() {
        val profile = ScraperProfile(
            providerId = "claude",
            displayName = "Claude",
            hostPatterns = listOf("claude.ai"),
            messageTurnSelector = ".font-claude-response",
            userMessageSelector = "[data-testid='user-message']",
            assistantMessageSelector = ".font-claude-response",
            codeBlockSelector = "pre code, pre",
            stripSelectors = listOf("button")
        )
        val script = TranscriptExtractor.buildExtractionScript(profile)

        assertTrue(script.contains("formatTurndownInlineCode"))
        assertTrue(script.contains("escapeTurndownLinkDest"))
        assertTrue(script.contains("escapeTurndownLinkTitle"))
        assertTrue(script.contains("escapeTurndownImageAlt"))
        assertTrue(script.contains("wrapInlineDelimiter"))
        assertTrue(script.contains("joinMarkdownStrings"))
        assertTrue(script.contains("extractCellInlineMarkdown"))
        assertTrue(script.contains("tag === 'img'"))
        assertTrue(script.contains("getAttribute('start')"))
        assertTrue(script.contains("isPreWrapElement"))
    }

    @Test
    fun deepSeekTier1HandlesEnvelopeValidationBranchesFilesThinkTagsAndSearchCitations() {
        val errorEnvelope = """
            {
              "code": 0,
              "data": { "biz_code": 40003, "biz_msg": "Token expired", "biz_data": null }
            }
        """.trimIndent()
        assertTrue(TranscriptExtractor.parseDeepSeekHistoryJson(errorEnvelope) == null)

        val richPayload = """
            {
              "code": 0,
              "msg": "",
              "data": {
                "biz_code": 0,
                "biz_data": {
                  "chat_session": { "title": "DeepSeek Citations & Files", "current_message_id": 4 },
                  "chat_messages": [
                    {
                      "message_id": 1,
                      "parent_id": null,
                      "role": "USER",
                      "fragments": [{ "type": "FILE", "file_name": "schema.sql" }]
                    },
                    {
                      "message_id": 2,
                      "parent_id": 1,
                      "role": "ASSISTANT",
                      "fragments": [{ "type": "RESPONSE", "content": "ABANDONED_BRANCH" }]
                    },
                    {
                      "message_id": 3,
                      "parent_id": 1,
                      "role": "USER",
                      "content": "Check Kotlin 2.1 release <think>user scratch</think>"
                    },
                    {
                      "message_id": 4,
                      "parent_id": 3,
                      "role": "ASSISTANT",
                      "fragments": [
                        {
                          "type": "SEARCH",
                          "content": "Found 2 web pages",
                          "results": [
                            { "cite_index": 1, "title": "Kotlin 2.1 Docs", "site_name": "Kotlin", "url": "https://kotlinlang.org/docs/whatsnew21.html" }
                          ]
                        },
                        { "type": "THINK", "content": "hidden chain of thought" },
                        { "type": "RESPONSE", "content": "<think>inline tag</think>Kotlin 2.1 ships guard conditions [citation:1]." }
                      ]
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val parsed = TranscriptExtractor.parseDeepSeekHistoryJson(richPayload)!!
        assertTrue(parsed.messages.size == 3)
        assertTrue(parsed.markdownContent.contains("- Attachment: schema.sql"))
        assertFalse(parsed.markdownContent.contains("ABANDONED_BRANCH"))
        assertFalse(parsed.markdownContent.contains("Found 2 web pages"))
        assertFalse(parsed.markdownContent.contains("hidden chain of thought"))
        assertFalse(parsed.markdownContent.contains("inline tag"))
        assertFalse(parsed.markdownContent.contains("[citation:1]"))
        assertTrue(parsed.markdownContent.contains("([Kotlin](<https://kotlinlang.org/docs/whatsnew21.html>))"))
        assertTrue(parsed.markdownContent.contains("**Sources:**"))

        // r291: the DeepSeek branch is gone from this script. DeepSeek is read by PageDataLayer, which
        // hands the raw body to parseDeepSeekHistoryJson; PageDataLayerTest proves that path still works.
        val fetchScript = TranscriptExtractor.buildSessionApiFetchScript("deepseek")
        // The script may name the provider without reading it, so the check is for the reader's own
        // strings rather than for the word: a blanket word test would fail on a provider label and say
        // nothing about whether a second fetch exists.
        assertFalse(fetchScript.contains("history_messages"))
        assertFalse(fetchScript.contains("dsSearchSources"))
        assertFalse(fetchScript.contains("cache_version=0"))
        // The "Thought for 12 seconds" label filter is DOM work, not API work: it lives in the
        // extraction script's node filter (buildExtractionScript), not in the JSON fetch script. The
        // fetch script carries the API branches; asserting the label filter here asserted the wrong
        // artifact. The behaviour is still asserted, against the script that actually implements it.
        val deepSeekProfile = ScraperProfile(
            providerId = "deepseek",
            displayName = "DeepSeek",
            hostPatterns = listOf("chat.deepseek.com"),
            messageTurnSelector = ".ds-message",
            userMessageSelector = ".fbb737a4",
            assistantMessageSelector = ".ds-markdown",
            codeBlockSelector = "pre code",
            stripSelectors = listOf(".ds-think-content"),
            inputSelectors = listOf("textarea")
        )
        assertTrue(
            TranscriptExtractor.buildExtractionScript(deepSeekProfile).contains("thought\\s+for")
        )
    }

    @Test
    fun singleFileIntersectionHookGeminiHeadingsAndEscapedShareRouteStaySynced() {
        val hookScript = TranscriptExtractor.INTERSECTION_HOOK_SCRIPT
        assertTrue(hookScript.contains("window.IntersectionObserver"))
        assertTrue(hookScript.contains("__multiAiTriggerAllIntersections"))
        assertTrue(hookScript.contains("isIntersecting: true"))

        val hydrator = TranscriptExtractor.buildScrollUpHydrationScript(18_000L)
        assertTrue(hydrator.contains("__multiAiTriggerAllIntersections"))
        assertTrue(hydrator.contains("single-file-lazy-loaded"))
        assertTrue(hydrator.contains("attributes: true"))
        assertTrue(hydrator.contains("data-srcset"))

        val profile = ScraperProfile(
            providerId = "gemini",
            displayName = "Gemini",
            hostPatterns = listOf("gemini.google.com"),
            messageTurnSelector = "user-query, model-response",
            userMessageSelector = "user-query",
            assistantMessageSelector = "model-response",
            codeBlockSelector = "pre code",
            stripSelectors = listOf(".cdk-visually-hidden", ".query-label"),
            inputSelectors = listOf("rich-textarea div[contenteditable='true']"),
            fileInputSelector = "input[type='file']"
        )
        val extractionScript = TranscriptExtractor.buildExtractionScript(profile)
        assertTrue(extractionScript.contains("gemini said"))
        assertTrue(extractionScript.contains("أنت قلت"))
        assertTrue(extractionScript.contains("قال"))
        assertTrue(extractionScript.contains(".cdk-visually-hidden"))

        val chatGptFetchScript = TranscriptExtractor.buildSessionApiFetchScript("chatgpt")
        assertTrue(chatGptFetchScript.contains("routes/share.${'$'}shareId.(${'$'}action)"))
        // r363: both selectors moved into ExtractionSelectors and are interpolated as JavaScript strings, so they
        // are double-quoted and JSON-escaped now. What they select is unchanged, and the assertion reads the table
        // rather than a second copy of the text, so it cannot drift from the selector the script really uses.
        assertTrue(
            extractionScript.contains(
                "el.closest(" + org.json.JSONObject.quote(
                    com.multiai.browser.scraper.ExtractionSelectors.SHIPPED.reasoningPanels
                ) + ")"
            )
        )
        assertTrue(
            extractionScript.contains(
                "matchesAny(el, " + org.json.JSONObject.quote(
                    com.multiai.browser.scraper.ExtractionSelectors.SHIPPED.structuralTurnMarkers
                ) + ")"
            )
        )

        assertTrue(ScraperConfigRepository.matchesHostPattern("https://gemini.google.com/app", "gemini.google.com"))
        assertTrue(ScraperConfigRepository.matchesHostPattern("https://aistudio.google.com/prompts/new", "aistudio.google.com"))
        assertFalse(ScraperConfigRepository.matchesHostPattern("https://accounts.google.com/o/oauth2/auth", "gemini.google.com"))
        assertFalse(ScraperConfigRepository.matchesHostPattern("https://chatgpt.com/c/123?next=https://gemini.google.com", "gemini.google.com"))
    }

    @Test
    fun chunkedDeliveryScriptContainsSessionIdAndChunkCalls() {
        val script = TranscriptExtractor.buildChunkedDeliveryScript("sess_123", chunkSize = 49_152)
        assertTrue(script.contains("sess_123"))
        assertTrue(script.contains("ChunkedTranscriptBridge.onChunk"))
        assertTrue(script.contains("ChunkedTranscriptBridge.onComplete"))
        assertTrue(script.contains("ChunkedTranscriptBridge.onError"))
        assertTrue(script.contains("window.__multiAiLastExtractedMarkdown"))
        assertTrue(script.contains("TextEncoder"))
        assertTrue(script.contains("49152"))
    }

    @Test
    fun extractionStoreScriptStoresMarkdownAndMeta() {
        val profile = ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "article[data-testid^='conversation-turn-']",
            userMessageSelector = "[data-message-author-role='user']",
            assistantMessageSelector = "[data-message-author-role='assistant']",
            codeBlockSelector = "pre code, pre",
            stripSelectors = listOf("button")
        )
        val script = TranscriptExtractor.buildExtractionStoreScript(profile)
        assertTrue(script.contains("window.__multiAiLastExtractedMarkdown"))
        assertTrue(script.contains("window.__multiAiLastExtractedMeta"))
        assertTrue(script.contains("messageCount"))
        assertTrue(script.contains("codeBlockCount"))
        assertTrue(script.contains("extractionTier"))
        assertTrue(script.contains("stored: true"))
        // The inner extraction script must still be present
        assertTrue(script.contains("document.querySelector('main')"))
    }

    @Test
    fun metadataScriptReadsFromWindowGlobals() {
        val script = TranscriptExtractor.buildMetadataScript()
        assertTrue(script.contains("window.__multiAiLastExtractedMarkdown"))
        assertTrue(script.contains("window.__multiAiLastExtractedMeta"))
        assertTrue(script.contains("markdownByteLength"))
        assertTrue(script.contains("messageCount"))
        assertTrue(script.contains("codeBlockCount"))
        assertTrue(script.contains("extractionTier"))
    }

    /**
     * r391: a message with no role is not an assistant turn.
     *
     * The script drops an unattributed turn and counts it, and this is the Kotlin half of the same rule: if a
     * roleless message ever reaches this reader, it is dropped and counted too, rather than falling into the
     * `else` that used to make every unknown message an assistant turn. The file then says how many, in the same
     * note the instant harvest writes.
     */
    @Test
    fun aMessageWithNoRoleIsDroppedAndCountedRatherThanCalledAssistant() {
        val payload = """
            {"title":"T","url":"https://x","extractionTier":"dom_hydrated","messages":[
              {"role":"user","segments":[{"type":"text","content":"question"}]},
              {"role":"","segments":[{"type":"text","content":"unattributed answer"}]},
              {"role":"assistant","segments":[{"type":"text","content":"answer"}]}
            ],"unclassifiedTurns":0}
        """.trimIndent()
        val parsed = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = payload,
            providerId = "x",
            providerLabel = "X",
            fallbackUrl = "https://x",
            fallbackTitle = "T"
        )
        assertEquals(2, parsed.messages.size)
        assertFalse(parsed.messages.any { it.segments.any { segment -> segment.content.contains("unattributed") } })
        assertTrue(parsed.markdownContent.contains("1 turn(s) on the page could not be given a role"))
        assertEquals(parsed.partialNote, "1 turn(s) on the page could not be given a role from X's own selectors, " +
            "so they were left out rather than labelled. This file is missing them.")
    }

    @Test
    fun parseEvaluateJavascriptResultAcceptsOverrideFilePath() {
        // When called with overrides (chunked path), markdownContent is still populated
        // from whatever messages the metadata JSON carries, and the new fields are set.
        val metaJson = """
            {
              "title": "Large Chat",
              "url": "https://chatgpt.com/c/abc",
              "messageCount": 0,
              "codeBlockCount": 2,
              "usedHeuristicFallback": false,
              "extractionTier": "dom_hydrated",
              "markdownByteLength": 4000000
            }
        """.trimIndent()
        val parsed = TranscriptExtractor.parseEvaluateJavascriptResult(
            rawEvalResult = metaJson,
            providerId = "chatgpt",
            providerLabel = "ChatGPT",
            fallbackUrl = "https://chatgpt.com",
            fallbackTitle = "ChatGPT",
            overrideTranscriptFilePath = "/data/data/com.multiai.browser/files/transcripts/transcript_1234.md",
            overridePreviewText = "# Large Chat\n\n- **Provider**: ChatGPT"
        )
        assertTrue(parsed.transcriptFilePath == "/data/data/com.multiai.browser/files/transcripts/transcript_1234.md")
        assertTrue(parsed.previewText.startsWith("# Large Chat"))
        assertTrue(parsed.codeBlockCount == 2)
        assertTrue(parsed.extractionTier == "dom_hydrated")
        assertTrue(parsed.pageTitle == "Large Chat")
    }

    @Test
    fun chunkedTranscriptBridgeWritesChunksAndSignalsCompletion() = runBlocking {
        val bridge = com.multiai.browser.scraper.ChunkedTranscriptBridge()
        val tmpFile = java.io.File.createTempFile("test_transcript", ".md")
        try {
            val sessionId = "test_sess_1"
            bridge.startSession(sessionId, tmpFile.absolutePath)
            // Simulate JS bridge calls on a background thread
            val thread = Thread {
                bridge.onChunk(sessionId, 0, 2, "# Hello\n\n")
                bridge.onChunk(sessionId, 1, 2, "Second chunk.")
                bridge.onComplete(sessionId, 2)
            }
            thread.start()
            val (path, preview) = bridge.awaitCompletion(sessionId, timeoutMs = 5_000L)
            assertTrue(path == tmpFile.absolutePath)
            assertTrue(preview.contains("# Hello"))
            val content = tmpFile.readText(Charsets.UTF_8)
            assertTrue(content.contains("# Hello"))
            assertTrue(content.contains("Second chunk."))
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun chunkedTranscriptBridgePreviewCapAt500Chars() = runBlocking {
        val bridge = com.multiai.browser.scraper.ChunkedTranscriptBridge()
        val tmpFile = java.io.File.createTempFile("test_preview", ".md")
        try {
            val sessionId = "test_preview_sess"
            bridge.startSession(sessionId, tmpFile.absolutePath)
            val longChunk = "A".repeat(600)
            bridge.onChunk(sessionId, 0, 1, longChunk)
            bridge.onComplete(sessionId, 1)
            val (_, preview) = bridge.awaitCompletion(sessionId, timeoutMs = 5_000L)
            assertTrue(preview.length <= 500)
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun chunkedTranscriptBridgeErrorPathSignalsException() = runBlocking {
        val bridge = com.multiai.browser.scraper.ChunkedTranscriptBridge()
        val tmpFile = java.io.File.createTempFile("test_error", ".md")
        try {
            val sessionId = "test_error_sess"
            bridge.startSession(sessionId, tmpFile.absolutePath)
            bridge.onError(sessionId, "js_exception_test")
            var threw = false
            try {
                bridge.awaitCompletion(sessionId, timeoutMs = 5_000L)
            } catch (e: RuntimeException) {
                threw = true
                assertTrue(e.message?.contains("js_exception_test") == true)
            }
            assertTrue(threw)
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun theExportedMarkdownSaysWhichSelectorGenerationProducedIt() {
        // r135 put the generation on the transcript, r136 in the diagnostic log. The export is the file the
        // user keeps and hands on, and it was the last place that could not answer "which selectors ran".
        val withVersion = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "ChatGPT",
            sourceUrl = "https://chatgpt.com/c/abc",
            pageTitle = "A chat",
            messageCount = 2,
            timestampMs = 1_800_000_000_000L,
            extractionTier = "dom",
            selectorVersion = "2026-11"
        )
        assertTrue(withVersion.contains("- **Selectors**: 2026-11"))

        // A page that reports no generation says nothing rather than printing an empty field.
        val without = TranscriptExtractor.formatTranscriptHeader(
            providerLabel = "ChatGPT",
            sourceUrl = "https://chatgpt.com/c/abc",
            pageTitle = "A chat",
            messageCount = 2,
            timestampMs = 1_800_000_000_000L,
            extractionTier = "dom"
        )
        assertTrue(!without.contains("**Selectors**"))
    }

    @Test
    fun theManualCaptureReportsWhichGenerationItResolved() {
        // r143 put the generation in the whole-page export header and named this path as the one still
        // silent: the renderer resolved a generation but never reported it back, so the manual_scroll
        // header could not say which selectors produced the file.
        val profile = com.multiai.browser.scraper.ScraperProfile(
            providerId = "chatgpt",
            displayName = "ChatGPT",
            hostPatterns = listOf("chatgpt.com"),
            messageTurnSelector = "[data-turn]",
            userMessageSelector = "[data-turn='user']",
            assistantMessageSelector = "[data-turn='assistant']",
            codeBlockSelector = "pre code",
            stripSelectors = emptyList()
        )
        val script = TranscriptExtractor.buildManualCaptureScript(profile, "session-1")
        assertTrue(
            "the start response must carry the resolved generation",
            script.contains("matchedVersion: (typeof cfg !== 'undefined' && cfg && cfg.matchedVersion) || null")
        )
    }
}

