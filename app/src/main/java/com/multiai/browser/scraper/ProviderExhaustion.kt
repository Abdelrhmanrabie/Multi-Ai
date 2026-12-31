package com.multiai.browser.scraper

/**
 * What to tell a person when every provider refused.
 *
 * r172: the message was "Every configured AI provider refused: Groq, Cerebras. Add another provider in Settings or
 * try again later." — accurate, and useless in the one case that matters. On free tiers a refusal is almost always
 * a spent allowance with a known end, and the app already knows it: the cooldown store recorded the provider's own
 * `Retry-After`, or the moment it was refused. "Try again later" asks the user to guess a time the app is holding.
 *
 * So the message ends with when the first provider comes back. When none of them said, it says that instead of
 * inventing a time — a made-up countdown is worse than none, because the user waits for it.
 */
object ProviderExhaustion {

    fun message(
        tried: List<String>,
        soonestLabel: String?,
        soonestRecoveryEpochMs: Long?,
        nowEpochMs: Long,
        /**
         * r173: providers that refused because they were unreachable (a 5xx or a timeout), not because their
         * allowance was spent. The difference is the advice: an exhausted quota means wait for the reset, an
         * outage means trying again in a moment is worth one shot. Saying "try later" to an outage is wrong in
         * the one direction that costs the user time.
         */
        downLabels: List<String> = emptyList(),
        /**
         * r178: how many providers free-only mode refused to try at all. Without this the message says "every
         * configured AI provider refused" while a paid provider the user owns was never asked — the one case
         * where the fix is a single switch, and the message did not name it.
         */
        freeOnlySkipped: Int = 0
    ): String {
        val base = "Every configured AI provider refused: " + tried.joinToString(", ") + "."
        val recovery = when {
            soonestLabel.isNullOrBlank() || soonestRecoveryEpochMs == null -> null
            else -> "$soonestLabel is free again ${inWords(soonestRecoveryEpochMs - nowEpochMs)}."
        }
        val outage = when {
            downLabels.isEmpty() -> null
            downLabels.size == 1 -> "${downLabels.first()} was unreachable rather than out of quota, so it is worth one more try now."
            else -> "${downLabels.joinToString(", ")} were unreachable rather than out of quota, so one more try now is worth it."
        }
        val advice = if (outage != null) "Or add another provider in Settings." else {
            if (recovery != null) "Or add another provider in Settings."
            else "None of them said when it will be free again. Add another provider in Settings, or try later."
        }
        val skipped = when {
            freeOnlySkipped <= 0 -> null
            freeOnlySkipped == 1 -> "Free-only mode also skipped 1 paid provider; turn it off in Settings to try it."
            else -> "Free-only mode also skipped $freeOnlySkipped paid providers; turn it off in Settings to try them."
        }
        return listOfNotNull(base, recovery, outage, skipped, advice).joinToString(" ")
    }

    /**
     * A duration as a person would say it.
     *
     * Under a minute is "in under a minute" rather than "in 0 minutes": the second reads like a bug. Past two
     * hours the minutes stop mattering, so it rounds to hours — a free quota that resets "in 3 hours" is not a
     * countdown anyone watches.
     */
    fun inWords(remainingMs: Long): String {
        val minutes = remainingMs / 60_000L
        return when {
            remainingMs <= 0L -> "already"
            minutes < 1L -> "in under a minute"
            minutes < 120L -> "in $minutes ${if (minutes == 1L) "minute" else "minutes"}"
            // r366: a day is the boundary that was missing. A free tier's allowance usually resets daily, weekly or
            // monthly, and past two hours the old rule counted in hours for ever: a quota that resets tomorrow read
            // "in about 24 hours" and one that resets on the first of next month read "in about 720 hours". The
            // largest unit a person would say is the one to say, so a day and beyond counts in days.
            minutes < 1_440L -> {
                val hours = (minutes + 30L) / 60L
                "in about $hours hours"
            }
            else -> {
                val days = (minutes + 720L) / 1_440L
                "in about $days ${if (days == 1L) "day" else "days"}"
            }
        }
    }
    /**
     * r174: which provider in the chain comes back first, from what the cooldown store recorded.
     *
     * This lived inline in `CompressionService`, inside a 900-line function, comparing the chain's base URL to the
     * store's key with its own copy of the normalisation rule. Two copies of "what counts as the same provider"
     * is the exact shape that breaks silently: the store trims a trailing slash, a caller that does not match
     * loses the recovery line and the user is told "none of them said when" about a provider that did.
     *
     * [chain] is label to base URL in the order the request tried them; [cooldowns] is base URL to the epoch
     * millisecond it comes back. Returns the earliest pair, or null when nothing in the chain has a time.
     */
    fun soonestRecovery(
        chain: List<Pair<String, String>>,
        cooldowns: List<Pair<String, Long?>>
    ): Pair<String, Long>? =
        cooldowns
            .mapNotNull { (baseUrl, until) ->
                val at = until ?: return@mapNotNull null
                val key = normalizeBaseUrl(baseUrl)
                val label = chain.firstOrNull { normalizeBaseUrl(it.second) == key }?.first
                if (label == null) null else label to at
            }
            .minByOrNull { it.second }

    /** One rule for "the same provider", used by every caller that compares a stored key to a configured URL. */
    fun normalizeBaseUrl(baseUrl: String): String = baseUrl.trim().trimEnd('/').lowercase()

}
