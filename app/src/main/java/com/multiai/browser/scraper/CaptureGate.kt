package com.multiai.browser.scraper

/**
 * r329: whether the page a capture is about to read belongs to the profile that would read it.
 *
 * r322 narrowed `copilot-gh` to `github.com/copilot` and recorded the other half of that problem in its own
 * KDoc: a copilot-gh tab that navigates to a repository still resolves to its own profile, because
 * [ScraperConfigRepository.getProfile] falls back to the provider id when no host pattern matches. The read then
 * ran against a page the profile has no selectors for, and r312's empty-capture guard was the only thing between
 * that and a saved empty file - a guard that fires after the read, not before it.
 *
 * This is the check that runs before the read. It uses the same matcher profile resolution uses
 * ([ScraperConfigRepository.matchesHostPattern]), so a page the profile claims is never refused, and it compares
 * the tab's URL with the host rule of the profile the capture is already holding. It changes nothing about how a
 * profile is resolved: the fallback still resolves, the gate then says whether reading that page makes sense.
 *
 * Deliberately not judged here:
 *
 * - **`generic`** ([ScraperProfile.GENERIC_PROFILE_ID]) has no host patterns by design - it is the profile every
 *   unclaimed site falls back to - so refusing on it would refuse every capture on a site this app has no profile
 *   for, which is the opposite of what it is for.
 * - **A profile with no host patterns** has nothing to compare against, so there is nothing to refuse.
 * - **A tab with no URL, or a non-http one** (`about:blank`, a `chrome://` page) is not judged: a refusal would be
 *   a guess about a page nobody can name.
 */
object CaptureGate {

    /** Why a capture was refused, and what the user is told about it. */
    data class Refusal(
        val providerId: String,
        /** The name the user knows the provider by, as the tab carries it. */
        val providerLabel: String,
        /** The profile's own host rule, as written in the profile. */
        val hostRule: String,
        /** The page the tab is actually on: host and path, no query, no fragment. */
        val page: String
    ) {
        /**
         * The sentence the user sees. It names the page they are on, the rule the provider's pages follow, and
         * what to do next, because a refusal with no next step is a dead end.
         */
        fun sentence(): String =
            "This tab is on " + page + ", which is not a " + providerLabel + " page (" + providerLabel +
                " pages are " + hostRule + "). Nothing was captured. Open a " + providerLabel +
                " conversation and capture again."
    }

    /**
     * The refusal for this profile and page, or null when the capture may proceed.
     *
     * [providerLabel] is the label the tab carries; when it is blank the profile's own display name is used, so
     * the sentence never says "a  page".
     */
    fun refusal(
        profile: ScraperProfile,
        providerLabel: String,
        currentUrl: String?
    ): Refusal? {
        if (profile.providerId == ScraperProfile.GENERIC_PROFILE_ID) return null
        if (profile.hostPatterns.isEmpty()) return null
        val url = currentUrl?.trim().orEmpty()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        if (profile.hostPatterns.any { pattern -> ScraperConfigRepository.matchesHostPattern(url, pattern) }) {
            return null
        }
        val label = providerLabel.trim().ifBlank { profile.displayName }
        return Refusal(
            providerId = profile.providerId,
            providerLabel = label,
            hostRule = profile.hostPatterns.joinToString(" or "),
            page = pageOf(url)
        )
    }

    /** Host and path as the user would recognise them; the query and fragment are dropped, they add nothing. */
    private fun pageOf(url: String): String {
        val host = ScraperConfigRepository.extractHostFromUrl(url) ?: return url
        val path = ScraperConfigRepository.extractPathFromUrl(url)
        return if (path.isBlank() || path == "/") host else host + path
    }
}
