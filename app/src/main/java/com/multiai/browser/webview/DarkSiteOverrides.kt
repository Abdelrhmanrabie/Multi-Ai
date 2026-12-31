package com.multiai.browser.webview

/**
 * The sites the user has told the app to leave alone.
 *
 * A forced dark filter is a guess about someone else's page, and some pages lose that guess: a canvas app, a
 * site with its own dark map, anything that draws its own colours. Without an override the only way out is to
 * turn dark mode off for every site, which punishes the pages that were fine.
 *
 * The rule is per host, not per URL: a site's pages share a look, and an override that had to be repeated for
 * every path would be forgotten on the next link. Hosts are compared lowercase and without `www.`, because the
 * same site arrives spelled both ways depending on how the user got there.
 *
 * Storage is injected. This class owns the rule — what counts as the same host, what an override means — and
 * nothing about where the list lives, so the rule is testable without a Context and the caller can keep the list
 * in whatever it already uses.
 */
class DarkSiteOverrides(private val storage: Storage) {

    interface Storage {
        fun read(): Set<String>
        fun write(hosts: Set<String>)
    }

    /** Every host the user has excluded, normalised. */
    fun hosts(): Set<String> = storage.read().mapNotNull { normaliseHost(it) }.toSet()

    /** Whether [url]'s host is excluded. A URL with no host is never excluded. */
    fun isExcluded(url: String?): Boolean {
        val host = hostOf(url) ?: return false
        return storage.read().any { normaliseHost(it) == host }
    }

    /**
     * Excludes or includes [url]'s host, and returns the resulting list.
     *
     * Adding an already-excluded host is a no-op rather than an error: the caller is a menu item that can be
     * pressed twice, and the second press must not toggle the opposite way by accident.
     */
    fun setExcluded(url: String?, excluded: Boolean): Set<String> {
        val host = hostOf(url) ?: return hosts()
        val current = hosts()
        val next = if (excluded) current + host else current - host
        storage.write(next)
        return next
    }

    /** Excludes or includes a host given directly, for a settings screen that lists them. */
    /** r275: the restore path. Normalised on the way in, so a backup cannot introduce a host this app would
     *  never have stored itself. */
    fun replaceHosts(hosts: Set<String>): Set<String> {
        storage.write(hosts.mapNotNull { normaliseHost(it) }.toSet())
        return this.hosts()
    }

    fun setHostExcluded(host: String, excluded: Boolean): Set<String> {
        val normalised = normaliseHost(host) ?: return hosts()
        val current = hosts()
        val next = if (excluded) current + normalised else current - normalised
        storage.write(next)
        return next
    }

    companion object {

        /** The host of a URL, normalised, or null when there is nothing usable in it. */
        fun hostOf(url: String?): String? {
            val raw = url?.trim().orEmpty()
            if (raw.isEmpty()) return null
            if (raw.startsWith("about:") || raw.startsWith("data:") || raw.startsWith("javascript:")) return null
            val withScheme = if (raw.contains("://")) raw else "https://$raw"
            val host = runCatching { java.net.URI(withScheme).host }.getOrNull() ?: return null
            return normaliseHost(host)
        }

        /** Lowercase, no `www.`, no port, no trailing dot. Null for anything that is not a host. */
        fun normaliseHost(host: String?): String? {
            val cleaned = host?.trim()?.lowercase()?.removeSuffix(".")?.substringBefore(':').orEmpty()
            if (cleaned.isEmpty()) return null
            if (cleaned == "localhost") return cleaned
            if (!cleaned.contains('.')) return null
            return cleaned.removePrefix("www.")
        }
    }
}
