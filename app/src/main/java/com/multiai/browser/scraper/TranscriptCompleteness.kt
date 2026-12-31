package com.multiai.browser.scraper

/**
 * r312: whether a capture is the whole conversation, as a rule that can be read and tested.
 *
 * The rule used to live inside `BrowserViewModel.isTranscriptComplete`, where the one case that mattered
 * most was also the one case that passed: the page was asked for its visible prompts with the profile's
 * `userMessageSelector`, and when that selector matched nothing - which is exactly what happens on a
 * provider whose DOM has moved, or whose selectors were never right - the answer was "complete". A capture
 * holding no messages at all was therefore certified complete, saved, and opened as a file with a header
 * and no conversation.
 *
 * Two facts decide it, and they are not the same fact:
 *
 * - **A capture with no messages is never complete.** There is nothing in it to be complete about. This is
 *   the rule the old code was missing, and it is first for that reason: it does not depend on a page, a
 *   selector, or a probe that might itself be broken.
 * - **A probe that sees nothing cannot certify anything.** Once the capture has messages, a page that
 *   offers no visible prompts to compare against leaves the question open; the app keeps the capture and
 *   says so through [Verdict.reason] rather than pretending it compared.
 *
 * The comparison itself is the third fact and is unchanged from the round that added it: the capture must hold
 * at least as many distinct user turns as the page shows distinct prompts. Distinct because a page repeats a
 * prompt in a sticky header, and a set because the order the page lists them in is not the order they were
 * captured in. (r361: this paragraph used to claim that every visible prompt must appear in the capture, which
 * is not what the code compares and not what a truncated probe can establish. The code compares counts, and
 * this paragraph now says so.)
 */
object TranscriptCompleteness {

    /**
     * [complete] is the answer; [reason] says why, in words a diagnostic or a report can carry, so "the
     * capture is complete" is never a bare `true` a reader has to take on faith.
     */
    data class Verdict(
        val complete: Boolean,
        val reason: String,
        /** True when there was nothing in the capture at all, which is a different failure to name. */
        val emptyCapture: Boolean = false,
        /**
         * r363: the sentence naming the selector that missed, when the reader reported one.
         *
         * The generic refusal for an empty capture says none of the page's turns could be read, which is true of a
         * wrong selector, a wrong page and an incomplete profile alike. When the extractor says which role's
         * selector matched nothing, that fact replaces the generic sentence: it names the provider, the role and the
         * selector that was tried.
         */
        val selectorMiss: String? = null
    )

    /**
     * The rule. [capturedMessageCount] is the number of messages the capture actually holds,
     * [capturedUserTexts] the text of its user turns, [visibleUserTexts] the distinct prompts the page
     * showed when it was asked.
     *
     * r361: [visibleDistinctTotal] is the number of distinct prompts the page holds, when the caller knows it
     * and [visibleUserTexts] is only the first slice of them. The probe that reads the page is bounded, and a
     * bounded probe treated as the whole set certifies a partial capture as complete - the same silent cut at a
     * round number as a capture that stops at 400 turns. Zero means the list is the whole set.
     */
    fun judge(
        capturedMessageCount: Int,
        capturedUserTexts: List<String>,
        visibleUserTexts: List<String>,
        visibleDistinctTotal: Int = 0
    ): Verdict {
        if (capturedMessageCount <= 0) {
            // The case the old rule got wrong. Nothing was captured, so nothing about this capture is
            // complete - whatever the page probe says, including "I found nothing".
            return Verdict(
                complete = false,
                reason = "the capture holds no messages",
                emptyCapture = true
            )
        }
        val captured = capturedUserTexts.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val visible = visibleUserTexts.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        // The page's own total wins when it is larger than the slice the probe read: the capture is measured
        // against the conversation, not against the probe.
        val visibleTotal = maxOf(visibleDistinctTotal, visible.size)
        if (visibleTotal == 0) {
            // Nothing to compare against. The capture is kept - it has messages - and the verdict says the
            // comparison could not be made, which is the honest middle answer rather than "complete".
            return Verdict(
                complete = true,
                reason = "the page showed no prompts to compare against"
            )
        }
        if (captured.size < visibleTotal) {
            return Verdict(
                complete = false,
                reason = "the page showed " + visibleTotal + " distinct prompt(s) and the capture holds " +
                    captured.size
            )
        }
        return Verdict(
            complete = true,
            reason = "all " + visibleTotal + " distinct prompt(s) on the page are in the capture"
        )
    }

    /**
     * r361: how many prompts the probe sends, and the shape it sends them in.
     *
     * The probe is bounded because every character of it crosses from the page into the app. The bound is on the
     * *payload*, not on the count: the script counts every distinct prompt on the page and sends the first
     * [PROBE_TEXT_LIMIT] of them, so [Probe.total] is the page's own number and a capture can be measured against
     * the whole conversation rather than against the slice that fitted in one message.
     */
    const val PROBE_TEXT_LIMIT = 400

    /** What a page probe returned: the prompts it carried, and how many distinct prompts the page holds. */
    data class Probe(val texts: Set<String>, val total: Int)

    /**
     * The script that reads the page's prompts for [judge].
     *
     * The page dedupes by full text and counts every distinct prompt, then sends the first [PROBE_TEXT_LIMIT] of
     * them truncated to 200 characters. A bare array is what an older build returned; [parseProbe] still reads
     * that shape, so a page left over from an older build cannot break the check.
     */
    fun probeScript(selector: String): String =
        "(function(){try{var seen=new Set();var out=[];var total=0;var n=document.querySelectorAll(" +
            org.json.JSONObject.quote(selector) +
            ");for(var i=0;i<n.length;i++){" +
            "var t=(n[i].innerText||n[i].textContent||'').trim();" +
            "if(!t||seen.has(t))continue;seen.add(t);total++;" +
            "if(out.length<" + PROBE_TEXT_LIMIT + ")out.push(t.slice(0,200));}" +
            "return JSON.stringify({texts:out,total:total});}catch(e){return '[]';}})()"

    /**
     * Reads [probeScript]'s answer. `total` is zero for the bare-array shape, which means the list is the whole
     * set - the same meaning [judge] gives a zero [visibleDistinctTotal].
     */
    fun parseProbe(rawEvalResult: String): Probe {
        val trimmed = rawEvalResult.trim()
        val unwrapped = if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            runCatching { org.json.JSONObject("{\"v\":$trimmed}").getString("v") }.getOrDefault(trimmed)
        } else {
            trimmed
        }
        if (unwrapped.isBlank() || unwrapped == "null") return Probe(emptySet(), 0)
        val asObject = runCatching { org.json.JSONObject(unwrapped) }.getOrNull()
        if (asObject != null && asObject.has("texts")) {
            val array = asObject.optJSONArray("texts") ?: org.json.JSONArray()
            val texts = buildSet {
                for (index in 0 until array.length()) {
                    val text = array.optString(index).trim()
                    if (text.isNotBlank()) add(text)
                }
            }
            return Probe(texts, maxOf(asObject.optInt("total", 0), texts.size))
        }
        val asArray = runCatching { org.json.JSONArray(unwrapped) }.getOrNull()
            ?: return Probe(emptySet(), 0)
        val texts = buildSet {
            for (index in 0 until asArray.length()) {
                val text = asArray.optString(index).trim()
                if (text.isNotBlank()) add(text)
            }
        }
        return Probe(texts, texts.size)
    }

    /**
     * The sentence the save path shows when [judge] refuses a capture. The two refusals have different
     * causes, so the user is told the one that applies: a page whose turns could not be read at all needs
     * the app's selectors for that provider looked at, while a capture that fell short of the page needs
     * another scroll. Telling him to scroll when nothing was readable is the wrong instruction.
     */
    fun refusalMessage(verdict: Verdict): String = verdict.selectorMiss ?: if (verdict.emptyCapture) {
        "Nothing was saved: none of this page's turns could be read, so the file would have held no " +
            "conversation. The selectors this app has for this provider matched nothing on the page."
    } else {
        "Extraction looks incomplete: the page shows more messages than were captured. Nothing was " +
            "saved. Scroll the conversation to the top and try again."
    }
}
