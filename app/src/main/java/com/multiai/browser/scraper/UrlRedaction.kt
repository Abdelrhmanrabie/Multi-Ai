package com.multiai.browser.scraper

/**
 * One rule for what part of a URL may leave the app, applied to every artifact a diagnostic produces.
 *
 * Round 136 noticed the two diagnostics disagreeing about headers; this is the same disagreement one
 * field over, and worse. The text log has redacted URLs since it was written — host kept, path and
 * query dropped — with the reason stated in the code: provider URLs carry conversation ids and the log
 * is meant to be shared. The `.har` written beside it in the same save kept the full URL, and a HAR is
 * the artifact whose whole purpose is being handed to someone else.
 *
 * The query string is the sharper half of that. Credentials normally ride in a header here (the Gemini
 * key does), but any OpenAI-compatible base URL the user configures may take one as `?key=` or
 * `?api-key=`, and a header-redaction rule would never see it. Keeping the host and dropping everything
 * after it removes the whole class instead of enumerating parameter names.
 *
 * What a HAR still carries after this: method, host, status, timings, header names, sizes, and the
 * redacted header values. That is what a diagnostic is for. The path was never the diagnosis.
 *
 * r149: the authority is not just a host. `scheme://user:password@host` and the key-as-username shape some
 * OpenAI-compatible gateways accept (`https://sk-…@api.example.com`) put a credential *before* the first `/`,
 * which is exactly the part this rule kept — so the class this file claims to remove survived in the one
 * place it was not looked for. Userinfo is now dropped outright: a username is not part of a diagnosis, and
 * a placeholder would still print half a credential.
 */
object UrlRedaction {

    /**
     * Group 1 is `scheme://`, group 2 the host and port, group 3 everything from the first `/` on.
     *
     * The optional `[^/@\s]*@` between the scheme and the host is the userinfo this file used to keep. It
     * must be matched before the host group, or `[^/\s]+` swallows `user:pass@host` whole and the credential
     * is printed as if it were the hostname.
     */
    private val URL_PATH_REGEX = Regex("(https?://)(?:[^/@\\s]*@)?([^/\\s]+)(/[^\\s]*)?")

    const val PATH_PLACEHOLDER = "/[path]"

    /** Scheme and host only. A URL with no path is returned as scheme plus host, with no placeholder. */
    fun redact(url: String): String {
        val match = URL_PATH_REGEX.find(url) ?: return url
        return safeUrl(match)
    }

    /** Every URL inside a line of log text, redacted the same way. */
    fun redactAll(text: String): String = URL_PATH_REGEX.replace(text) { match -> safeUrl(match) }

    /** The one composition both entry points use, so the two cannot drift apart. */
    private fun safeUrl(match: MatchResult): String {
        val schemeAndHost = match.groupValues[1] + match.groupValues[2]
        return if (match.groupValues[3].isEmpty()) schemeAndHost else schemeAndHost + PATH_PLACEHOLDER
    }
}
