package com.multiai.browser.scraper

import org.json.JSONObject
import org.json.JSONTokener

/**
 * r321: how much of a DOM read had actually rendered, per assistant turn.
 *
 * The history sweep (r320) makes the page load its own history; it cannot make the page finish. A sweep can
 * end with the top of the conversation reached and still leave turns that are skeletons - the model's answer
 * mounted but not painted, a code block not yet replaced by its editor, a table not yet filled. Until this
 * round the app reported block integrity for the payload readers and nothing at all for the DOM reader, so a
 * file from a scroll capture could be missing content and say nothing about it.
 *
 * Ported from ophel (GPL-3.0, commit cc7decd3), whose three functions decide whether a turn is still a
 * skeleton. The judgement is theirs, the Kotlin is this app's:
 *
 * - `src/adapters/chatgpt.ts:5284` `isAssistantBodyNodeHydrated`: a body under
 *   `CHATGPT_BG_GUARD_UNHYDRATED_HEIGHT_PX` (48, declared at `chatgpt.ts:255`) is not hydrated; text of at
 *   least `CHATGPT_BG_GUARD_UNHYDRATED_TEXT_LENGTH` (24, `chatgpt.ts:257`) characters means it is; a body at
 *   least `CHATGPT_BG_GUARD_HYDRATED_LARGE_HEIGHT_PX` (180, `chatgpt.ts:256`) tall with any text at all means
 *   it is; otherwise rich content decides.
 * - `src/adapters/chatgpt.ts:5270` `isRichContentHydrated`: a `pre, table, img, canvas, .cm-editor, .katex`
 *   node counts only when `rect.height >= 24 && rect.width > 0` (the 24 is written inline there, not a
 *   named constant).
 * - `src/adapters/chatgpt.ts:5256` `hasVisibleLoadingIndicatorInside`: a `[data-loading-indicator]` inside the
 *   turn, not inside a `button, header, form`, with a non-zero rect and not `display:none` /
 *   `visibility:hidden`, means the turn is still loading whatever else it contains.
 *
 * What is deliberately **not** ported, because it needs the page's own outline payload that this app does not
 * read on the DOM path: the branch in `isTurnElementLoadingOrUnhydrated` (`chatgpt.ts:5297`) that compares the
 * turn against `expectedPlainLength` / `expectedWeight` (`CHATGPT_BG_GUARD_HYDRATION_MIN_PLAIN_LENGTH` 120,
 * `CHATGPT_BG_GUARD_HYDRATION_MIN_WEIGHT` 360, `chatgpt.ts:253-254`), and the distance walk in
 * `hasPendingHydrationAboveTarget` (`chatgpt.ts:5367`) that only looks at the last
 * `CHATGPT_BG_GUARD_HYDRATION_CHECK_TURN_LIMIT` (3, `chatgpt.ts:251`) turns within
 * `CHATGPT_BG_GUARD_HYDRATION_MAX_DISTANCE_PX` (6000, `chatgpt.ts:252`) of the scroll container's top. Both
 * answer "is something above me still loading", which the sweep already answers for the whole page; what this
 * report adds is the per-turn verdict on the turns that were read.
 *
 * The thresholds below are the same numbers as ophel's, and a test pins each one by feeding a measurement one
 * pixel or one character either side of it, so a changed number fails without the constant being referenced.
 */
object HydrationCheck {

    /** `CHATGPT_BG_GUARD_UNHYDRATED_HEIGHT_PX` at `ophel/src/adapters/chatgpt.ts:255`. */
    const val MIN_BODY_HEIGHT_PX = 48

    /** `CHATGPT_BG_GUARD_UNHYDRATED_TEXT_LENGTH` at `ophel/src/adapters/chatgpt.ts:257`. */
    const val MIN_TEXT_LENGTH = 24

    /** `CHATGPT_BG_GUARD_HYDRATED_LARGE_HEIGHT_PX` at `ophel/src/adapters/chatgpt.ts:256`. */
    const val LARGE_BODY_HEIGHT_PX = 180

    /** The inline 24 in `isRichContentHydrated`, `ophel/src/adapters/chatgpt.ts:5277`. */
    const val MIN_RICH_CONTENT_HEIGHT_PX = 24

    /** One assistant turn as the page measured it. All lengths are CSS pixels, text is characters. */
    data class Measurement(
        val heightPx: Int,
        val textLength: Int,
        /** The tallest `pre, table, img, canvas, .cm-editor, .katex` node with a non-zero width, or 0. */
        val richContentHeightPx: Int,
        val loadingIndicatorVisible: Boolean,
        /** A rendered block (`p, ul, ol, blockquote, h1-h3, pre, table, img, canvas, .cm-editor, .katex`). */
        val hasContentBlock: Boolean
    )

    /** One turn that did not look loaded, with the reason a reader can check against the page. */
    data class UnhydratedTurn(val turnNumber: Int, val reason: String)

    /**
     * Every assistant turn the read measured, and the ones that still looked unhydrated.
     *
     * [renderSet] is the set the page was measured with (r324). Null when the caller did not name one, which is
     * the judgement tested on its own; a real read always names it, and a set without the provider's own
     * evidence makes the line say so.
     */
    data class Report(
        val totalTurns: Int,
        val unhydrated: List<UnhydratedTurn>,
        val renderSet: ProviderRenderSets.RenderSet? = null
    ) {
        val complete: Boolean
            get() = unhydrated.isEmpty()
    }

    /**
     * The verdict for one turn, in ophel's order: a visible loading indicator first, then the body's height
     * and text, then rich content, and finally a rendered block as the last piece of evidence.
     *
     * [turnNumber] is 1-based among the assistant turns that were measured, which is what the report names.
     */
    fun judge(measurements: List<Measurement>): Report {
        val unhydrated = mutableListOf<UnhydratedTurn>()
        measurements.forEachIndexed { index, m ->
            val number = index + 1
            val reason = when {
                m.loadingIndicatorVisible ->
                    "a loading indicator was visible inside it"
                m.heightPx < MIN_BODY_HEIGHT_PX ->
                    "the body is " + m.heightPx + " px tall, under the " + MIN_BODY_HEIGHT_PX +
                        " px a rendered body has"
                m.textLength >= MIN_TEXT_LENGTH -> null
                m.heightPx >= LARGE_BODY_HEIGHT_PX && m.textLength > 0 -> null
                m.richContentHeightPx >= MIN_RICH_CONTENT_HEIGHT_PX -> null
                m.hasContentBlock -> null
                else ->
                    "the body is " + m.heightPx + " px tall with " + m.textLength +
                        " character(s) of text and no rendered block"
            }
            if (reason != null) unhydrated.add(UnhydratedTurn(number, reason))
        }
        return Report(totalTurns = measurements.size, unhydrated = unhydrated)
    }

    /**
     * The line that always goes in the header, so a fully loaded read says so too.
     *
     * A read that measured nothing says exactly that. "0 of 0 turns looked loaded" would read as a clean
     * capture, and a page that rendered nothing is the opposite of a clean capture.
     */
    fun summaryLine(report: Report): String {
        val set = report.renderSet
        val unverified = if (set != null && !set.ownEvidence) {
            " (block set unverified for this provider)"
        } else {
            ""
        }
        if (report.totalTurns == 0) {
            return "- **Hydration**: no assistant turns were measured on the page, so this read cannot say " +
                "whether anything was still loading" + unverified
        }
        return "- **Hydration**: " + (report.totalTurns - report.unhydrated.size) + " of " + report.totalTurns +
            " assistant turns looked loaded" + (if (report.complete) "" else " (not complete)") + unverified
    }

    /**
     * The note and the list for a read that left turns unhydrated. Empty when every turn looked loaded, so a
     * clean file carries the summary line and nothing else.
     *
     * [moment] is the clause the sentence says about when the page was looked at, and it has to be true for
     * the path that measured. The programmatic read measures the page it just extracted and passes the
     * default. The manual capture (r323) measures once, when the capture ends, and says so - the same report,
     * a different truth about when it was taken.
     */
    fun warningLines(report: Report, moment: String = "when this page was read"): List<String> {
        if (report.complete) return emptyList()
        val lines = mutableListOf<String>()
        lines.add(
            "> **Note:** " + report.unhydrated.size +
                " assistant turn(s) still looked unhydrated " + moment + "; what is below may be" +
                " missing content the page had not rendered yet."
        )
        lines.add("")
        for (turn in report.unhydrated) {
            lines.add("- assistant turn " + turn.turnNumber + ": " + turn.reason)
        }
        return lines
    }

    /**
     * Reads the measurement script's JSON. A page that returned nothing usable gives a report of zero turns
     * rather than a claim that everything loaded: "nothing measured" and "everything fine" are different
     * statements and the file must not confuse them.
     */
    fun parse(raw: String?, renderSet: ProviderRenderSets.RenderSet? = null): Report {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return Report(totalTurns = 0, unhydrated = emptyList(), renderSet = renderSet)
        val obj = runCatching { JSONObject(unwrapJsString(text)) }.getOrNull()
            ?: return Report(totalTurns = 0, unhydrated = emptyList(), renderSet = renderSet)
        val turns = obj.optJSONArray("turns")
            ?: return Report(totalTurns = 0, unhydrated = emptyList(), renderSet = renderSet)
        val measurements = buildList {
            for (i in 0 until turns.length()) {
                val t = turns.optJSONObject(i) ?: continue
                add(
                    Measurement(
                        heightPx = t.optInt("h", 0),
                        textLength = t.optInt("t", 0),
                        richContentHeightPx = t.optInt("rich", 0),
                        loadingIndicatorVisible = t.optBoolean("busy", false),
                        hasContentBlock = t.optBoolean("block", false)
                    )
                )
            }
        }
        return judge(measurements).copy(renderSet = renderSet)
    }

    /**
     * r323: whether a measurement was taken on the page the caller captured.
     *
     * The manual capture measures when the capture ends, and by then the tab may have moved - a redirect, a
     * link the user followed, a reload onto another conversation. A report of the wrong page is worse than no
     * report, because it is a confident statement about content it never saw. [expectedUrl] is compared on
     * host and path only: query and fragment change between two visits to the same conversation, and a
     * payload with no URL at all cannot be confirmed, so it is refused.
     */
    fun matchesPage(raw: String?, expectedUrl: String?): Boolean {
        if (expectedUrl.isNullOrBlank()) return true
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return false
        val obj = runCatching { JSONObject(unwrapJsString(text)) }.getOrNull() ?: return false
        val measured = obj.optString("url")
        if (measured.isBlank()) return false
        return samePage(measured, expectedUrl)
    }

    /** Host and path, lowercased, with any trailing slash removed. Query and fragment are ignored. */
    private fun samePage(a: String, b: String): Boolean {
        val ha = ScraperConfigRepository.extractHostFromUrl(a) ?: return false
        val hb = ScraperConfigRepository.extractHostFromUrl(b) ?: return false
        if (ha != hb) return false
        fun pathOf(url: String): String =
            ScraperConfigRepository.extractPathFromUrl(url).trimEnd('/')
        return pathOf(a) == pathOf(b)
    }

    /**
     * The WebView hands back the script's return value JSON-encoded as a string, so a payload arrives as
     * `"{\"turns\":[...]}"` and not as the object. Unwrapping here rather than at the caller keeps the
     * report readable from a test with the same string the app really receives.
     */
    private fun unwrapJsString(text: String): String {
        if (!text.startsWith("\"")) return text
        return runCatching { JSONTokener(text).nextValue() as? String }.getOrNull() ?: text
    }
}
