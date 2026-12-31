package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject

/**
 * r310: the selectors the capture path watches a page with, as a value in one place.
 *
 * Row 1 of the comparison map named this gap: the selectors that decide which nodes are turns while the
 * page is being scrolled lived as string literals inside the injected JavaScript, so a provider redesign
 * meant editing `TranscriptExtractor.kt` rather than adding a row to a file. The extraction path was
 * already data (`scraper_profiles.json` plus the versioned rows in [SelectorVersion]); the capture path was
 * not, and one of its two literals was the selector the whole manual capture depends on.
 *
 * A [CaptureSelectors] is one generation of a provider's capture contract: the label and release month that
 * name it, the selector that finds a turn, and the selectors the scroll spool needs to do its job without
 * mistaking furniture for content. [SHIPPED] is the baseline the app has always used - the exact strings
 * that were inline before this round - and a provider's own rows live in `scraper_profiles.json` under
 * `captureVersions`, so a redesign is an entry rather than a code change.
 *
 * Deliberately the same rules as [SelectorVersioning]: the page decides, not a date. The newest row whose
 * turn selector actually matches the page wins, and a page that matches no row gets the baseline - which is
 * what every page gets today, because no provider has a row yet.
 */
data class CaptureSelectors(
    /** Human label for the generation, e.g. `2026-12-baseline`. Never parsed. */
    val label: String,
    /** Sortable release marker, `YYYY-MM`. Text, compared as text; no date library involved. */
    val releasedAt: String,
    /** Finds one turn on the page. Required: without it the capture has nothing to watch. */
    val turnSelector: String,
    /** The subset the spool snapshots before a virtualized list recycles it. */
    val virtualTurnSelector: String = "",
    /** The page's busy indicator, so settling is not guessed from a timeout alone. */
    val spinnerSelector: String = "",
    /** Markers a provider renders at the top of a conversation, when it renders one. */
    val historyStartSelectors: List<String> = emptyList(),
    /** The elements the scroll spool may scroll. Required, for the same reason as [turnSelector]. */
    val scrollRootSelector: String
) {

    /**
     * Whether this generation can drive a capture at all.
     *
     * A row that cannot find a turn or cannot find something to scroll is not a generation of anything, and
     * it is rejected at load rather than at capture: a capture that starts and watches nothing produces a
     * transcript that looks like an empty conversation, which is the one failure this app must not have.
     */
    fun isUsable(): Boolean = turnSelector.isNotBlank() && scrollRootSelector.isNotBlank()

    /** The shape the injected script reads. One object per generation, so the page never parses text. */
    fun toJson(): JSONObject = JSONObject().apply {
        put("label", label)
        put("releasedAt", releasedAt)
        put("turnSelector", turnSelector)
        put("virtualTurnSelector", virtualTurnSelector)
        put("spinnerSelector", spinnerSelector)
        put("historyStartSelectors", JSONArray(historyStartSelectors))
        put("scrollRootSelector", scrollRootSelector)
    }

    companion object {

        /**
         * The baseline: the exact selector strings that were inline in `buildManualCaptureScript` and in the
         * two hydration scripts before this round.
         *
         * It is a Kotlin value rather than only a JSON row for one reason: a JVM test builds a profile
         * without a Context, and the capture script must still have a selector set to emit. The shipped
         * `scraper_profiles.json` carries the same set under `captureDefaults`, that block wins when it is
         * present, and a test asserts the two agree so they cannot drift apart quietly.
         */
        val SHIPPED = CaptureSelectors(
            label = "2026-12-baseline",
            releasedAt = "2026-12",
            turnSelector = "[data-turn-key], [data-turn-id-container], " +
                "article[data-testid^=\"conversation-turn-\"]",
            virtualTurnSelector = "[data-turn-key], [data-turn-id-container], " +
                "article[data-testid^=\"conversation-turn-\"]",
            spinnerSelector = "[role=\"progressbar\"], mat-spinner, .loading, [aria-busy=\"true\"], " +
                "[data-chatgpt-conversation-selection-target] > div > [role=\"status\"]",
            historyStartSelectors = listOf(
                "[data-testid*=\"conversation-start\" i]",
                "[data-testid*=\"start-of-conversation\" i]",
                "[data-testid*=\"history-start\" i]",
                "[data-testid*=\"chat-beginning\" i]"
            ),
            scrollRootSelector = "[data-app-action-timeline-scroll], [data-scroll-root], main, " +
                "[class*=\"overflow-y-auto\"], [class*=\"overflow-auto\"]"
        )

        /**
         * One row from the file, or a thrown error that names where the row is and what is wrong with it.
         *
         * [where] is the caller's description of the position, e.g. `captureDefaults` or
         * `profile 'chatgpt' captureVersions[1]`, so the message a person reads in Settings says which entry
         * to fix instead of "invalid configuration".
         */
        fun fromJson(obj: JSONObject, where: String): CaptureSelectors {
            val label = obj.optString("label").trim()
            if (label.isEmpty()) {
                throw IllegalArgumentException("$where: 'label' is missing, so the row cannot be named in a transcript")
            }
            val releasedAt = obj.optString("releasedAt").trim()
            if (!RELEASE_PATTERN.matches(releasedAt)) {
                throw IllegalArgumentException(
                    "$where ('$label'): 'releasedAt' must be a release month like 2026-12, was '$releasedAt'"
                )
            }
            val turnSelector = obj.optString("turnSelector").trim()
            if (turnSelector.isEmpty()) {
                throw IllegalArgumentException(
                    "$where ('$label'): 'turnSelector' is empty, so the row can never find a turn"
                )
            }
            val scrollRootSelector = obj.optString("scrollRootSelector").trim()
            if (scrollRootSelector.isEmpty()) {
                throw IllegalArgumentException(
                    "$where ('$label'): 'scrollRootSelector' is empty, so the row can never scroll the page"
                )
            }
            return CaptureSelectors(
                label = label,
                releasedAt = releasedAt,
                turnSelector = turnSelector,
                virtualTurnSelector = obj.optString("virtualTurnSelector").trim(),
                spinnerSelector = obj.optString("spinnerSelector").trim(),
                historyStartSelectors = obj.optJSONArray("historyStartSelectors").toStringList(),
                scrollRootSelector = scrollRootSelector
            )
        }

        /**
         * Newest first, by [releasedAt] then label, so a file written in any order resolves the same way.
         * The same ordering [SelectorVersioning.newestFirst] applies, for the same reason.
         */
        fun newestFirst(rows: List<CaptureSelectors>): List<CaptureSelectors> =
            rows.sortedWith(
                compareByDescending<CaptureSelectors> { it.releasedAt.trim() }
                    .thenByDescending { it.label.trim() }
            )

        /**
         * The generation a page is captured with: the newest row whose turn selector matches it, or
         * [defaults] when no row does.
         *
         * Falling back to the baseline rather than to "some row" is the whole contract. A row is a claim
         * about a specific page generation; applying one to a page it does not describe reads the wrong
         * elements, and the transcript that comes out is plausible and wrong.
         */
        fun choose(
            rows: List<CaptureSelectors>,
            defaults: CaptureSelectors,
            matches: (CaptureSelectors) -> Boolean
        ): CaptureSelectors = newestFirst(rows).firstOrNull { matches(it) } ?: defaults

        private val RELEASE_PATTERN = Regex("""^\d{4}-\d{2}$""")

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return buildList {
                for (i in 0 until length()) {
                    val value = optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }
    }
}


/**
 * r320: the selectors the history sweep watches a page with, as a value in one place.
 *
 * These are deliberately not [CaptureSelectors.SHIPPED]. A capture generation describes one provider's
 * current turn markup, and a page that matches no row still has to be swept. The sweep runs before any
 * profile row is resolved, so its set has to name every provider's turn markup at once, which is why it is
 * broader than a baseline row and why it lives here rather than in `scraper_profiles.json`.
 *
 * Before this round the same six strings were written out twice, inside two injected scripts, and the two
 * copies had already drifted: one sweep counted `user-query`/`model-response`/`.font-claude-message` turns and
 * the other did not, so the same page could report two different turn counts depending on which builder a
 * caller used. The script that owns the sweep reads these values; nothing else may hold a copy.
 */
object HydrationSelectors {

    /** Every provider's turn markup the sweep counts, in one selector. */
    const val TURN_SELECTOR = "user-query, model-response, [data-test-id=\"user-query\"], " +
        "[data-test-id=\"model-response\"], article[data-testid^=\"conversation-turn-\"], " +
        "[data-turn-key], [data-message-author-role], [data-turn], [data-testid=\"user-message\"], " +
        ".font-claude-message, .font-claude-response, .ds-markdown, .query-container, .response-container"

    /** The subset snapshotted before a virtualized list recycles a turn. */
    const val VIRTUAL_TURN_SELECTOR = "[data-turn-key], [data-turn-id-container], " +
        "article[data-testid^=\"conversation-turn-\"], user-query, model-response, " +
        "[data-test-id=\"user-query\"], [data-test-id=\"model-response\"]"

    /** The page's busy indicator, so settling is not guessed from a timeout alone. */
    const val SPINNER_SELECTOR = "[role=\"progressbar\"], mat-spinner, .loading, [aria-busy=\"true\"], " +
        "[data-chatgpt-conversation-selection-target] > div > [role=\"status\"]"

    /** Markers a provider renders at the top of a conversation, when it renders one. */
    val HISTORY_START_SELECTORS: List<String> = listOf(
        "[data-testid*=\"conversation-start\" i]",
        "[data-testid*=\"start-of-conversation\" i]",
        "[data-testid*=\"history-start\" i]",
        "[data-testid*=\"chat-beginning\" i]"
    )

    /** Elements the sweep may scroll, including Gemini's `<infinite-scroller>`. */
    const val SCROLL_ROOT_SELECTOR = "[data-app-action-timeline-scroll], [data-scroll-root], main, " +
        "infinite-scroller, [data-testid*=\"scroll\"], [data-test-id*=\"scroll\"], " +
        "[class*=\"overflow-y-auto\"], [class*=\"overflow-auto\"]"

    /** Gemini's history lives inside this element, and its parent is the real scroll container. */
    const val GEMINI_SCROLLER_SELECTOR =
        "infinite-scroller, [data-test-id=\"chat-history-container\"], conversation-container"
}
