package com.multiai.browser.scraper

import org.json.JSONObject

/**
 * r352: a provider catalogue fetched from a remote source, validated, and kept only when it is safe to use.
 *
 * The model follows ophel's remote config registry (`src/core/remote-config-types.ts`, commit `cc7decd3`,
 * GPL-3.0): a document that carries a schema version the build must recognise
 * (`REMOTE_CONFIG_INDEX_SCHEMA_VERSION`, `remote-config-constants.ts:1`), a monotonic revision, per-entry
 * required fields validated one by one with the path of the bad field in the message
 * (`validatePackEntry`, `remote-config-types.ts:238-299`), and a refusal that leaves the previous state untouched
 * (`performCheck`, `remote-config-manager.ts:621-628`, which writes `lastError` and keeps `active`).
 * **Pattern and shape adopted, no code copied.** ophel also signs its registry and downloads per-site files;
 * neither is here, because this app's catalogue is one document and there is no signing key to trust - what
 * replaces the signature is stated below and in the settings screen: the remote file cannot move traffic.
 *
 * What a remote file may change, exactly:
 *
 * - the selectors a provider's page is read with, and its display name;
 * - it may **add** a provider that this build does not ship, on exact hosts it names.
 *
 * What it may not do, each one a refusal with a reason rather than a silent drop:
 *
 * - change the hosts of a provider this build ships, because those hosts are where the app navigates and what
 *   decides which site a tab is on - a remote file that could move `chatgpt` to another host is a redirect;
 * - give a new provider a wildcard host, or a host this build already ships, because either way it would
 *   capture an existing provider's traffic;
 * - carry any endpoint, API base URL or key: the catalogue has no such field, and the parser that reads it
 *   ([ScraperConfigRepository.parseConfigJson]) reads selectors and host patterns only.
 */
data class RemoteCatalogueDocument(
    /** The catalogue's own version, from the file. It must never go backwards. */
    val version: Int,
    val config: ScraperConfig,
    val profileIds: List<String>
)

sealed interface RemoteCatalogueResult {
    data class Accepted(val catalogue: RemoteCatalogueDocument) : RemoteCatalogueResult
    data class Rejected(val reason: String) : RemoteCatalogueResult
}

/** The last remote file this app accepted, and where it came from, so the screen can say both. */
data class CachedRemoteCatalogue(
    val text: String,
    val version: Int,
    val sourceUrl: String,
    val fetchedAtMs: Long
)

/** Where an accepted file is kept between runs. An interface so the rules can be tested without a Context. */
interface RemoteCatalogueCache {
    fun load(): CachedRemoteCatalogue?
    fun save(cached: CachedRemoteCatalogue)
    fun clear()
}

/** The network, as one call. An interface so a failed fetch is a value a test can hand in. */
interface RemoteCatalogueSource {
    suspend fun fetch(url: String): Result<String>
}

object RemoteCatalogue {

    /**
     * The document schema this build understands. A file that says anything else is refused, because a newer
     * schema is written by a build that knows more fields than this one can check.
     */
    const val SUPPORTED_SCHEMA_VERSION = 1

    /** ophel's cap on the index it fetches (`REMOTE_CONFIG_MAX_INDEX_BYTES`, `remote-config-constants.ts:6`). */
    const val MAX_BYTES = 512 * 1024

    private val HOST_PATTERN = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

    /**
     * Read [text] as a remote catalogue for a build whose shipped catalogue is [shipped].
     *
     * [lastAcceptedVersion] is the version of the file already in use (0 when none), so a re-fetched older file
     * cannot roll the app back. Every failure returns [RemoteCatalogueResult.Rejected] with a sentence that
     * names what is wrong and where - the caller keeps what it had.
     */
    fun evaluate(
        text: String,
        shipped: ScraperConfig,
        lastAcceptedVersion: Int = 0
    ): RemoteCatalogueResult {
        if (text.isBlank()) return RemoteCatalogueResult.Rejected("the file is empty")
        val bytes = text.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_BYTES) {
            return RemoteCatalogueResult.Rejected(
                "the file is " + bytes + " bytes, more than the " + MAX_BYTES + "-byte limit"
            )
        }
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: return RemoteCatalogueResult.Rejected("the file is not JSON")

        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            return RemoteCatalogueResult.Rejected(
                "it is written for catalogue schema " + schemaVersion + ", and this build reads schema " +
                    SUPPORTED_SCHEMA_VERSION
            )
        }

        val version = root.optInt("version", -1)
        if (version < 1) {
            return RemoteCatalogueResult.Rejected("it carries no catalogue version")
        }
        val floor = maxOf(shipped.version, lastAcceptedVersion)
        if (version < floor) {
            return RemoteCatalogueResult.Rejected(
                "its catalogue version " + version + " is older than the " + floor + " already in use"
            )
        }

        val config = runCatching { ScraperConfigRepository.parseConfigJson(text) }.getOrElse { error ->
            return RemoteCatalogueResult.Rejected(
                "its profile table cannot be read: " + (error.localizedMessage ?: "unknown error")
            )
        }

        val profilesArray = root.optJSONArray("profiles")
            ?: return RemoteCatalogueResult.Rejected("it has no 'profiles' array")

        val shippedHosts = shipped.profiles.associate { profile ->
            profile.providerId to profile.hostPatterns.map { it.trim().lowercase() }
        }
        val shippedHostSet = shippedHosts.values.flatten().toSet()
        val seenIds = HashSet<String>()

        for (index in 0 until profilesArray.length()) {
            val item = profilesArray.optJSONObject(index)
                ?: return RemoteCatalogueResult.Rejected("profiles[" + index + "] is not an object")
            val id = item.optString("providerId").trim()
            if (id.isEmpty()) {
                return RemoteCatalogueResult.Rejected("profiles[" + index + "] has no providerId")
            }
            if (!seenIds.add(id)) {
                return RemoteCatalogueResult.Rejected("it lists the provider '" + id + "' twice")
            }
            if (item.optString("displayName").isBlank()) {
                return RemoteCatalogueResult.Rejected("the provider '" + id + "' has no displayName")
            }
            val hosts = item.optJSONArray("hostPatterns")?.let { array ->
                buildList {
                    for (i in 0 until array.length()) {
                        val host = array.optString(i).trim().lowercase()
                        if (host.isNotEmpty()) add(host)
                    }
                }
            }.orEmpty()
            val inputSelectors = item.optJSONArray("inputSelectors")?.let { array ->
                buildList {
                    for (i in 0 until array.length()) {
                        val selector = array.optString(i).trim()
                        if (selector.isNotEmpty()) add(selector)
                    }
                }
            }.orEmpty()
            if (inputSelectors.isEmpty()) {
                return RemoteCatalogueResult.Rejected(
                    "the provider '" + id + "' does not say where its input box is (inputSelectors)"
                )
            }

            val shippedHostsForId = shippedHosts[id]
            if (shippedHostsForId != null) {
                if (hosts.toSet() != shippedHostsForId.toSet()) {
                    return RemoteCatalogueResult.Rejected(
                        "it would move '" + id + "' from " + shippedHostsForId.joinToString(", ") + " to " +
                            hosts.joinToString(", ") + ", and where a shipped provider goes is not something a " +
                            "remote file may change"
                    )
                }
            } else {
                // A new provider has to name exact hosts: an entry with none would be a row that can never be
                // used, and a wildcard could capture a provider this build already reads.
                if (hosts.isEmpty()) {
                    return RemoteCatalogueResult.Rejected("the new provider '" + id + "' names no host")
                }
                for (host in hosts) {
                    if (!HOST_PATTERN.matches(host)) {
                        return RemoteCatalogueResult.Rejected(
                            "the new provider '" + id + "' names '" + host + "', which is not a plain host name"
                        )
                    }
                    if (host in shippedHostSet) {
                        return RemoteCatalogueResult.Rejected(
                            "the new provider '" + id + "' claims '" + host + "', which this build already ships"
                        )
                    }
                }
            }
        }

        return RemoteCatalogueResult.Accepted(
            RemoteCatalogueDocument(
                version = version,
                config = config,
                profileIds = config.profiles.map { it.providerId }
            )
        )
    }
}

/** What one refresh did, in the terms the screen and the log need. */
sealed interface RemoteCatalogueRefresh {
    data class Accepted(val version: Int, val sourceUrl: String) : RemoteCatalogueRefresh
    data class Rejected(val reason: String) : RemoteCatalogueRefresh
    data class Failed(val reason: String) : RemoteCatalogueRefresh
}

/**
 * One refresh: fetch, validate, and keep the result only when it is accepted.
 *
 * A failed fetch and a refused file both leave the cache exactly as it was, which is what makes "a failed fetch
 * never costs a provider that worked before" a property of this class rather than a promise. It is separate
 * from the view model so a fake source that throws is a test.
 */
class RemoteCatalogueRefresher(
    private val source: RemoteCatalogueSource,
    private val cache: RemoteCatalogueCache,
    private val shipped: () -> ScraperConfig,
    private val now: () -> Long = { System.currentTimeMillis() }
) {

    suspend fun refresh(url: String): RemoteCatalogueRefresh {
        val target = url.trim()
        if (target.isEmpty()) return RemoteCatalogueRefresh.Rejected("no address to fetch from")
        if (!target.startsWith("https://")) {
            return RemoteCatalogueRefresh.Rejected("the address must start with https://")
        }
        val text = source.fetch(target).getOrElse { error ->
            return RemoteCatalogueRefresh.Failed(error.localizedMessage ?: "the fetch failed")
        }
        val previous = cache.load()?.version ?: 0
        return when (val result = RemoteCatalogue.evaluate(text, shipped(), previous)) {
            is RemoteCatalogueResult.Rejected -> RemoteCatalogueRefresh.Rejected(result.reason)
            is RemoteCatalogueResult.Accepted -> {
                cache.save(
                    CachedRemoteCatalogue(
                        text = text,
                        version = result.catalogue.version,
                        sourceUrl = target,
                        fetchedAtMs = now()
                    )
                )
                RemoteCatalogueRefresh.Accepted(result.catalogue.version, target)
            }
        }
    }
}
