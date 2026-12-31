package com.multiai.browser.scraper

/**
 * r363: the extraction script's selectors, in one table.
 *
 * The comparison map's row 1 said the same thing twice: the capture path resolves its selectors from a table
 * ([CaptureSelectors], resolved per page at runtime), and the extraction path did not - its provider markers were
 * string literals scattered through the injected JavaScript of [TranscriptExtractor.buildExtractionScript]. Fifteen
 * of them mention ChatGPT's own markers, and the rest name Claude's, Gemini's and DeepSeek's. A page change meant
 * finding every one of them.
 *
 * This object is the table. It holds the markers that were literals, in one row per provider where a provider
 * differs, and the script interpolates the row it is built for. The values are the literals exactly as they were:
 * **no selector changes in this round**, which is the round's own condition. Where a selector is wrong today it is
 * still wrong, and the report names it rather than fixing it inside a refactor.
 *
 * What stays where it was:
 * - the **turn, user, assistant and code-block selectors** were never literals here. They come from
 *   [ScraperProfile], which is per-provider data in `scraper_profiles.json` with its own `versions` rows, and the
 *   page still decides at runtime which generation applies. That half of the table already existed; this object
 *   does not duplicate it.
 * - the **structural CSS** (`table`, `tr`, `th, td`, `pre, article, section, ul, ol`) is not a provider marker and
 *   stays in the script.
 *
 * A note on why one row and not five: today the union of these markers is applied to every provider, and it works
 * because a marker that is not on the page matches nothing. Splitting the union per provider would be a behaviour
 * change, and this round does not make one. [forProvider] is where such a split goes: add a row and the provider
 * stops sharing the baseline, with no edit to the script.
 */
object ExtractionSelectors {

    /** The provider id a row that applies to every provider carries. */
    const val SHIPPED_ID = "*"

    /**
     * One provider's extraction markers.
     *
     * Every field is a string the script used to carry as a literal. [roleAttributes] are attribute *names*
     * (`data-turn`), because the script reads them with `getAttribute`; [roleAttributeSelector] is the
     * `[data-turn]` form for the sites that query. [turnTestIdPrefix] is interpolated inside a regular expression,
     * so it must stay regex-safe - it is `conversation-turn-` and nothing else.
     */
    data class Row(
        val label: String,
        /** Attribute names the role reader tries, in order. */
        val roleAttributes: List<String>,
        /** The same attributes as a selector, for the one site that queries rather than reads an attribute. */
        val roleAttributeSelector: String,
        /** The bubble classes that mean "the person wrote this". */
        val userBubbles: String,
        /** The content roots that mean "a model wrote this". */
        val assistantContent: String,
        /** The copy-turn action button, which only a model turn carries. */
        val assistantAction: String,
        /** A model's reasoning panel: present on the page, never part of the answer. */
        val reasoningPanels: String,
        /** Where a code block's language badge rides. */
        val codeBadge: String,
        /** The ChatGPT turn test id prefix, used as a regex and as a selector prefix. */
        val turnTestIdPrefix: String,
        /** The turn candidates the structural pass looks for, in order. */
        val individualTurnSelectors: List<String>,
        /** The markers that mean "this element is itself a turn", for the descendant check. */
        val structuralTurnMarkers: String,
        /**
         * Priority 1A's own selector: the ChatGPT article and turn-key markers only.
         *
         * Kept separate from [liveTurnSelector] on purpose. The two look alike and are not the same selector: the
         * live count includes `[data-message-author-role]`, and Priority 1A does not - it has its own fallback for
         * those nodes immediately after. Collapsing them into one field would have widened a priority pass, which
         * is a behaviour change this round does not make.
         */
        val chatGptTurnSelector: String,
        /** The turns that are mounted on the page right now. */
        val liveTurnSelector: String,
        /** Gemini's own elements for a prompt and for an answer. */
        val geminiUserRoots: String,
        val geminiAssistantRoots: String,
        /** What the content-root heuristic treats as a sign of real content. */
        val contentSignals: String
    ) {
        /** [assistantContent] plus the copy-turn action, which is what the role reader looks for. */
        val assistantMarkers: String
            get() = assistantContent + ", " + assistantAction
    }

    /**
     * The baseline: every marker the script carried as a literal, unchanged.
     *
     * The KDoc on each field names the provider a marker came from, so the next reader can tell which of these is
     * load-bearing for which page without opening the script.
     */
    val SHIPPED = Row(
        label = "shipped extraction markers",
        // ChatGPT: data-message-author-role. DeepSeek and Claude: data-turn and data-author.
        roleAttributes = listOf("data-message-author-role", "data-turn", "data-author", "data-role"),
        roleAttributeSelector = "[data-message-author-role], [data-turn], [data-author]",
        // ChatGPT's user bubble classes.
        userBubbles = ".user-message-bubble-color, .bg-user-message, [class*=\"user-message\"]",
        // The markdown containers every provider renders an answer into.
        assistantContent = ".markdown, .prose",
        assistantAction = "[data-testid='copy-turn-action-button']",
        // DeepSeek's thought panels, and the `model-thoughts` element Gemini uses.
        // r390: widened so the reasoning is captured as its own part instead of being deleted with the page
        // furniture. The DeepSeek markers were the only ones here; a reasoning block that no list names is text the
        // transcript silently loses, and Mistral marks its own with a part type.
        reasoningPanels = ".ds-think-content, .ds-thinking, model-thoughts, " +
            "[data-message-part-type='thinking'], [data-message-part-type='reasoning'], " +
            ".mistral-thinking, .le-chat-thinking, .thinking-panel, " +
            "[data-testid='thinking'], [data-testid='reasoning']",
        // DeepSeek's code-block badge.
        codeBadge = ".md-code-block-infostring, .code-block-decoration > span, .code-header-actions span",
        turnTestIdPrefix = "conversation-turn-",
        individualTurnSelectors = listOf(
            "article[data-testid^=\"conversation-turn-\"]",
            "[data-turn-key]",
            "[data-message-author-role]",
            "[data-testid=\"user-message\"]",
            ".font-claude-message",
            ".font-claude-response",
            "user-query",
            "model-response",
            "[data-test-id=\"user-query\"]",
            "[data-test-id=\"model-response\"]",
            ".fbb737a4",
            ".ds-markdown",
            ".ds-message--user",
            ".ds-message--assistant",
            "[data-message]",
            "[role=\"article\"]"
        ),
        structuralTurnMarkers = "article[data-testid^=\"conversation-turn-\"], [data-turn-key], user-query, " +
            "model-response",
        chatGptTurnSelector = "article[data-testid^=\"conversation-turn-\"], [data-turn-key]",
        liveTurnSelector = "article[data-testid^=\"conversation-turn-\"], [data-turn-key], " +
            "[data-message-author-role]",
        geminiUserRoots = "user-query, .user-query-container, [data-test-id=\"user-query\"], .query-text",
        geminiAssistantRoots = "model-response, .model-response-text, message-content, .markdown, " +
            "[data-test-id=\"model-response\"]",
        contentSignals = ".markdown, .prose, .user-message-bubble-color, .bg-user-message, .whitespace-pre-wrap"
    )

    /**
     * Rows that replace the baseline for one provider.
     *
     * Empty today, and that is the honest state: no provider's marker set differs from the union, so no provider
     * needs its own row and none gets one. A provider that does need one is added here, which is the whole point of
     * the table - the alternative was a sixteenth literal in the script.
     */
    private val overrides: Map<String, Row> = emptyMap()

    /** The row the extraction script is built with for this provider. */
    fun forProvider(providerId: String): Row =
        overrides[providerId.trim().lowercase()] ?: SHIPPED

    /** The provider ids that ship their own row. Used by the tests and by the report. */
    fun providersWithOwnRow(): List<String> = overrides.keys.sorted()

    /**
     * r363: the roles a profile has no selector for, if any.
     *
     * A profile with a blank user selector cannot be read for user turns, and until now the only sign of it was a
     * capture with no messages and no explanation. Naming the role is the difference between "nothing was read" and
     * "this app has no user selector for this provider".
     */
    fun missingRoles(profile: ScraperProfile): List<String> {
        val missing = mutableListOf<String>()
        if (profile.messageTurnSelector.isBlank()) missing.add("turn")
        if (profile.userMessageSelector.isBlank()) missing.add("user")
        if (profile.assistantMessageSelector.isBlank()) missing.add("assistant")
        return missing
    }

    /**
     * The sentence for a page the extractor could not read because it has no selector for one role.
     *
     * It names the provider and the role, which is the fact a person can act on: the app's profile for that
     * provider is incomplete, not the page.
     */
    fun missingSelectorMessage(providerLabel: String, role: String): String =
        "Nothing was read from this " + providerLabel + " page: this app has no " + role +
            " selector for this provider, so it cannot tell which elements are " + role + " turns."

    /**
     * The sentence for a page whose selector exists and matched nothing.
     *
     * [selector] is the one the profile ships, so the sentence says which selector was tried. A selector that
     * matched nothing is the ordinary way a provider redesign shows up, and it is a different fact from a missing
     * selector.
     */
    fun missMessage(providerLabel: String, role: String, selector: String): String =
        "Nothing was read from this " + providerLabel + " page: its " + role + " selector (" + selector +
            ") matched no elements, so the page's layout has probably changed."

    /** The selector a role maps to in a profile, for [missMessage]. Blank when the profile has none. */
    fun selectorForRole(profile: ScraperProfile, role: String): String = when (role) {
        "turn" -> profile.messageTurnSelector
        "user" -> profile.userMessageSelector
        "assistant" -> profile.assistantMessageSelector
        else -> ""
    }
}
