package com.multiai.browser.scraper

/**
 * r277: tiered selector healing.
 *
 * The app already had two of the three tiers: the profile's own selectors (with its versioned generations,
 * [SelectorVersioning]) and the structural fallback over `<main>` (r264). What it did not have is the third: when
 * the structural fallback is the only thing that can read a page, that fact was recorded in the transcript and then
 * forgotten, so the next capture walked the same three priorities again and the user paid the same cost on every
 * page load.
 *
 * Healing here means one thing: the page itself proposes a selector that would have found the turns directly, the
 * proposal is checked against a small set of rules, and if it passes it is stored for that provider and tried
 * **first** next time. The profile's selectors are never touched - they stay a tier, and they are what runs the
 * moment the healed selector stops matching.
 *
 * Their model, and the difference: `scrapemend` (`src/scrapemend/scraper.py`, MIT, commit below) caches selectors
 * per schema+host and heals with an LLM call when the cached set stops matching. We do the same cache-first shape
 * without the model: the healing proposal comes from the DOM that just worked, so it costs one extra query, and the
 * only thing that can go wrong is a proposal that is too generic - which is exactly what [acceptable] refuses.
 */
enum class SelectorTier(val label: String) {
    /** A selector this app learned from a page it read with the structural fallback. */
    HEALED("healed"),

    /** The profile's own selectors, including its versioned generations. */
    PROFILE("profile"),

    /** The structural fallback: no selector matched, so the page's shape was read instead. */
    STRUCTURAL("structural")
}

/** One learned selector, with enough context to explain it later and to expire it if it stops working. */
data class HealedSelector(
    val providerId: String,
    val selector: String,
    val savedAtEpochMs: Long,
    /** How many turns the capture that produced it read, so a one-turn accident is not treated as a discovery. */
    val turnsSeen: Int
)

object SelectorHealing {

    /** A heal is only worth recording when the fallback read a conversation, not a single stray node. */
    const val MIN_TURNS_TO_HEAL = 2

    /** A selector longer than this is a path through one render, not a description of the page. */
    const val MAX_SELECTOR_LENGTH = 160

    /** Bare tags: they match everything, so "healing" to one of them is a guess wearing a selector's clothes. */
    private val BARE_TAGS = setOf(
        "*", "html", "body", "main", "div", "section", "article", "p", "span", "ul", "ol", "li"
    )

    /** The order the extraction tries. A healed selector is a candidate, never a replacement. */
    fun tiers(hasHealedSelector: Boolean): List<SelectorTier> =
        if (hasHealedSelector) {
            listOf(SelectorTier.HEALED, SelectorTier.PROFILE, SelectorTier.STRUCTURAL)
        } else {
            listOf(SelectorTier.PROFILE, SelectorTier.STRUCTURAL)
        }

    /**
     * Whether a selector the page proposed is specific enough to be worth storing.
     *
     * The rules are all the same idea - a selector that would match half the page is not a description of the
     * conversation, and a selector tied to a child index is a description of one render.
     */
    fun acceptable(selector: String?): Boolean {
        val candidate = selector?.trim().orEmpty()
        if (candidate.isEmpty() || candidate.length > MAX_SELECTOR_LENGTH) return false
        if (candidate.lowercase() in BARE_TAGS) return false
        if (candidate.contains(":nth-child(") || candidate.contains(":nth-of-type(")) return false
        if (candidate.contains(',')) return false
        // A class or an attribute is the hook that makes it specific; a bare tag chain is not.
        return candidate.contains('.') || candidate.contains('[')
    }

    /**
     * Whether a finished capture should become a healed selector: only when the structural tier is what read the
     * page, and only when it read enough of it to be a conversation.
     */
    fun shouldHeal(tier: SelectorTier, turns: Int): Boolean =
        tier == SelectorTier.STRUCTURAL && turns >= MIN_TURNS_TO_HEAL

    /** The record to store, or null when the proposal does not pass [acceptable]. */
    fun record(
        providerId: String,
        proposedSelector: String?,
        turns: Int,
        nowMs: Long
    ): HealedSelector? {
        if (providerId.isBlank()) return null
        if (!acceptable(proposedSelector)) return null
        if (turns < MIN_TURNS_TO_HEAL) return null
        return HealedSelector(
            providerId = providerId,
            selector = proposedSelector!!.trim(),
            savedAtEpochMs = nowMs,
            turnsSeen = turns
        )
    }

    /** The sentence the diagnostic log gets, so a build can be told which tier read the page. */
    fun describe(tier: SelectorTier): String = when (tier) {
        SelectorTier.HEALED -> "read with a healed selector"
        SelectorTier.PROFILE -> "read with the provider's own selectors"
        SelectorTier.STRUCTURAL -> "read by the structural fallback; the profile's selectors found nothing"
    }
}
