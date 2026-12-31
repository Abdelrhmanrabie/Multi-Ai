package com.multiai.browser.scraper

import org.json.JSONObject

/**
 * r286: what the page will actually accept, and what this app does not know.
 *
 * The point of this file is the second half of that sentence. A brief handed to a provider that silently
 * cuts it is the failure the round exists to prevent, and the fix is not a bigger guess - it is a probe
 * that reports only what the page itself shows, and says "unknown" everywhere else.
 *
 * Three facts, each with a confidence:
 *
 * - **the model the page is set to** - read from the page's own picker when one can be read; otherwise
 *   unknown. The app never substitutes the model id it has in settings, because that is what the app
 *   would send, not what the page will accept.
 * - **whether an attachment is possible** - measured by asking the page for the profile's file input.
 *   A "yes" here is a real element on this page; a "no" is also real (the element is absent); only a
 *   failure to run the probe is unknown.
 * - **how much context it accepts** - no page in this app's profile set states a token budget, so this
 *   is **unknown** for every provider. That is reported as unknown rather than filled with a number from
 *   a table nobody here can check.
 *
 * No source is cited for the numbers because there are no numbers: the ledger for this round is the
 * absence of a claim. The closest mechanism in the ledger is `ModelDiscovery` (r-), which lists models
 * from an OpenAI-compatible `/models` endpoint; that answers "which models exist", never "how much
 * context this page takes".
 */
enum class ContextConfidence { MEASURED, UNKNOWN }

/** What the probe found, and where each answer came from. */
data class ContextFacts(
    val providerId: String,
    val model: String?,
    val attachmentPossible: Boolean?,
    val contextTokens: Int?,
    val confidence: ContextConfidence,
    /** One line per fact, saying how it was established or why it was not. */
    val source: String,
    val reason: String
) {
    val knowsContextLimit: Boolean get() = contextTokens != null
}

/** How a brief of a given size sits against what is known. */
enum class BriefFit { FITS, TIGHT, TOO_LONG, UNKNOWN }

data class FitVerdict(val fit: BriefFit, val sentence: String) {
    /** True only when the app has a number to stand on; a warning is never dressed as a measurement. */
    val isMeasured: Boolean get() = fit != BriefFit.UNKNOWN
}

/**
 * r292: what the handoff shows before it types, and whether it stops for a tap first.
 *
 * [verdict] is [ContextProbe.fit]'s own result, carried here untouched. The handoff prints
 * [FitVerdict.sentence] and never re-derives it, so there is one calculation of the verdict in the app
 * and the sentence the user reads is the sentence the probe produced.
 */
data class HandoffGate(
    val verdict: FitVerdict,
    val briefChars: Int,
    val needsConfirmation: Boolean,
    val probeRan: Boolean
)

object ContextProbe {

    /** The answer when the probe could not run at all. */
    fun unknown(providerId: String, reason: String): ContextFacts = ContextFacts(
        providerId = providerId,
        model = null,
        attachmentPossible = null,
        contextTokens = null,
        confidence = ContextConfidence.UNKNOWN,
        source = "nothing was read from the page",
        reason = reason
    )

    /**
     * Builds the facts from the probe's raw answer. [raw] is the JSON the page returned, or null when the
     * script did not answer; every field is optional, and a missing field stays unknown rather than
     * defaulting to something plausible.
     */
    fun fromProbe(providerId: String, raw: String?): ContextFacts {
        if (raw.isNullOrBlank()) return unknown(providerId, "the page did not answer the probe")
        val obj = runCatching { JSONObject(unwrap(raw)) }.getOrNull()
            ?: return unknown(providerId, "the probe's answer could not be read")
        val model = obj.optString("model").trim().takeIf { it.isNotBlank() && it != "null" }
        val attachment = when {
            obj.has("attachmentPossible") && !obj.isNull("attachmentPossible") -> obj.optBoolean("attachmentPossible")
            else -> null
        }
        // A page that names its own token budget is trusted; none in this app's profile set does today, so
        // this stays null in practice and the fit verdict stays unknown. It is read rather than assumed.
        val tokens = if (obj.has("contextTokens") && !obj.isNull("contextTokens")) {
            obj.optInt("contextTokens", 0).takeIf { it > 0 }
        } else {
            null
        }
        val modelSource = if (model != null) "the page's own model label" else "the page shows no model label this probe can read"
        val attachmentSource = when (attachment) {
            true -> "the page has the profile's file input"
            false -> "the page has no file input for this profile"
            null -> "the page did not answer about attachments"
        }
        val tokenSource = if (tokens != null) "the page states its own context size" else "no page in this app's profiles states a context size"
        val confidence = if (model != null || attachment != null) ContextConfidence.MEASURED else ContextConfidence.UNKNOWN
        return ContextFacts(
            providerId = providerId,
            model = model,
            attachmentPossible = attachment,
            contextTokens = tokens,
            confidence = confidence,
            source = "model: $modelSource; attachment: $attachmentSource; context size: $tokenSource",
            reason = if (tokens == null) {
                "this app does not know how much context this page accepts"
            } else {
                "the page stated its context size"
            }
        )
    }

    /**
     * How a brief of [briefChars] characters sits against the facts.
     *
     * With no known context size the answer is `UNKNOWN`, and the sentence says plainly that the app does
     * not know and that nothing is cut here. It never reports a fit it cannot stand on.
     */
    fun fit(facts: ContextFacts, briefChars: Int): FitVerdict {
        val tokens = facts.contextTokens
        if (tokens == null) {
            return FitVerdict(
                BriefFit.UNKNOWN,
                "This app does not know how much context ${facts.providerId} accepts. The brief goes over " +
                    "whole (" + briefChars + " characters); nothing is cut here, and whether the page keeps " +
                    "all of it cannot be promised."
            )
        }
        // Four characters per token is the usual rough ratio; a quarter is held back so a brief that
        // "fits" on paper still fits after the page adds its own prompt.
        val budgetChars = (tokens.toLong() * 4L * 3L / 4L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return when {
            briefChars > budgetChars -> FitVerdict(
                BriefFit.TOO_LONG,
                "The brief is $briefChars characters and this page states a budget of about $budgetChars. " +
                    "Shorten it or send it as an attachment."
            )
            briefChars > budgetChars * 6 / 10 -> FitVerdict(
                BriefFit.TIGHT,
                "The brief is $briefChars characters against a stated budget of about $budgetChars. It " +
                    "should fit, with little room left."
            )
            else -> FitVerdict(
                BriefFit.FITS,
                "The brief is $briefChars characters against a stated budget of about $budgetChars."
            )
        }
    }

    /**
     * r292: the handoff gate.
     *
     * [probeRaw] is the probe's raw answer, or null when the script did not answer at all. [pageWillBeReplaced]
     * is true when the target is about to open a fresh chat, in which case the page that will receive the brief
     * has not loaded yet and nothing is claimed about the page in front of us.
     *
     * This asks for a confirmation; it never refuses a handoff. Every branch returns a gate, and the caller
     * types the brief whatever the verdict said. When the probe could not run the gate asks for nothing, so
     * the handoff proceeds exactly as it did before this round.
     */
    fun handoffGate(
        providerId: String,
        probeRaw: String?,
        briefChars: Int,
        pageWillBeReplaced: Boolean = false
    ): HandoffGate {
        if (briefChars <= 0) {
            return HandoffGate(
                verdict = fit(unknown(providerId, "there is no brief to hand over"), 0),
                briefChars = 0,
                needsConfirmation = false,
                probeRan = false
            )
        }
        if (probeRaw == null && !pageWillBeReplaced) {
            return HandoffGate(
                verdict = fit(unknown(providerId, "the probe could not run"), briefChars),
                briefChars = briefChars,
                needsConfirmation = false,
                probeRan = false
            )
        }
        val facts = if (pageWillBeReplaced) {
            unknown(
                providerId,
                "the target opens a fresh chat, so the page that will receive the brief has not loaded yet"
            )
        } else {
            fromProbe(providerId, probeRaw)
        }
        val verdict = fit(facts, briefChars)
        return HandoffGate(
            verdict = verdict,
            briefChars = briefChars,
            // A measured "it fits" is the only verdict that needs no tap. Everything else - tight, too long,
            // and the unknown that every provider gives today - is shown before the brief goes over.
            needsConfirmation = verdict.fit != BriefFit.FITS,
            probeRan = !pageWillBeReplaced
        )
    }

    /**
     * The script that asks the page. It reads only what is on the page: a model label if one can be found
     * next to the composer, and whether the profile's file input exists. It never guesses a token count.
     */
    fun buildProbeScript(profile: ScraperProfile): String {
        val fileSelector = JSONObject.quote(profile.fileInputSelector.orEmpty())
        return """
            (function() {
              try {
                var fileSelector = $fileSelector;
                var attachmentPossible = null;
                if (fileSelector) {
                  try { attachmentPossible = !!document.querySelector(fileSelector); } catch (_) { attachmentPossible = null; }
                }
                // A model label, if the page shows one next to the composer. Read, never invented.
                var model = '';
                try {
                  var nodes = document.querySelectorAll('[data-testid*="model"], [aria-label*="model" i], button[aria-haspopup="listbox"]');
                  for (var i = 0; i < nodes.length && !model; i++) {
                    var text = String((nodes[i].innerText || nodes[i].textContent || '')).trim();
                    if (text && text.length <= 60) model = text;
                  }
                } catch (_) {}
                return JSON.stringify({
                  model: model,
                  attachmentPossible: attachmentPossible,
                  contextTokens: null
                });
              } catch (e) {
                return JSON.stringify({ model: '', attachmentPossible: null, contextTokens: null, error: 'probe_failed' });
              }
            })();
        """.trimIndent()
    }

    private fun unwrap(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return runCatching { JSONObject("{\"v\":$trimmed}").getString("v") }.getOrDefault(trimmed)
        }
        return trimmed
    }
}
