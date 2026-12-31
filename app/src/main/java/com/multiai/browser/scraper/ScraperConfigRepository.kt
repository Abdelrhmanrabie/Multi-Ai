package com.multiai.browser.scraper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI

data class QuotaTriggers(
    val textPatterns: List<String> = DEFAULT_TEXT_PATTERNS,
    val bannerSelectors: List<String> = DEFAULT_BANNER_SELECTORS,
    val transientTextPatterns: List<String> = DEFAULT_TRANSIENT_PATTERNS,
    val cooldownMs: Long = 30_000L,
    val debounceMs: Long = 450L,
    val longChatThresholdChars: Int = DEFAULT_LONG_CHAT_THRESHOLD_CHARS
) {
    companion object {
        const val DEFAULT_LONG_CHAT_THRESHOLD_CHARS = 25_000

        /**
         * Only phrasing that states an exhausted allowance. Generic strings such as
         * "Too many requests", "limit reached" or "quota exceeded" appear in ordinary chat text and
         * in unrelated UI, and one of them matching used to lock a provider for five hours.
         */
        val DEFAULT_TEXT_PATTERNS = listOf(
            "You've reached your limit",
            "You've reached the current usage cap",
            "You've reached the message limit",
            "You've used all your messages",
            "Message cap reached"
        )

        /** Server or network trouble. Worth a note, never a provider switch. */
        val DEFAULT_TRANSIENT_PATTERNS = listOf(
            "Something went wrong",
            "Network error",
            "Error in message stream",
            "Server is busy",
            "Internal server error",
            "Failed to fetch"
        )
        val DEFAULT_BANNER_SELECTORS = listOf(
            "[role='alert']",
            "[data-role='quota-banner']"
        )
    }
}

data class ScraperProfile(
    val providerId: String,
    val displayName: String,
    val hostPatterns: List<String>,
    val messageTurnSelector: String,
    val userMessageSelector: String,
    val assistantMessageSelector: String,
    val codeBlockSelector: String,
    val stripSelectors: List<String>,
    val inputSelectors: List<String> = DEFAULT_INPUT_SELECTORS,
    val fileInputSelector: String? = "input[type='file']",
    val quotaTriggers: QuotaTriggers = QuotaTriggers(),
    /**
     * Older generations of this provider's selectors, newest first when read through
     * [SelectorVersioning]. Empty means "the flat fields above are the only generation", which is what
     * every profile written before this round means, so nothing has to migrate.
     */
    val versions: List<SelectorVersion> = emptyList(),
    /**
     * r310: this provider's capture generations, newest first when read through [CaptureSelectors].
     *
     * A row here replaces the app's baseline capture selectors for the pages it matches, so a provider
     * redesign is an entry in `scraper_profiles.json` rather than an edit to the injected script. Empty
     * means "the baseline in [ScraperConfig.captureDefaults] is the only generation", which is what every
     * profile means today.
     */
    val captureVersions: List<CaptureSelectors> = emptyList(),
    /**
     * r264: the page furniture this provider's site puts next to a conversation (action bars, thought
     * panels, toolbars, menus, source lists), as selectors. Read only by the structural fallback in
     * [TranscriptExtractor.buildExtractionScript], and only once the profile's own selectors have
     * produced nothing, so a positive match is never filtered by them.
     *
     * The data is in `scraper_profiles.json`: `discoveryExclusionsBase` holds the chrome every page
     * shares, and a profile's own `exclusionSelectors` are prepended to it here. Empty means the
     * provider has no exclusion list in the source this round read (`agent-bubbles`), and such a
     * provider keeps exactly the fallback it had before: six of the eighteen profiles are in that
     * group and are named in `ExclusionDiscoveryTest`.
     */
    val exclusionSelectors: List<String> = emptyList(),
    /**
     * r288: whether these selectors were ever checked against a live page, and what they were based on.
     *
     * A pack written from a catalogue URL and this app's generic selector set is useful - the provider
     * becomes readable in principle instead of falling through to the generic profile - but it must not
     * present itself as tested. The default is true so every profile written before this field existed
     * keeps the meaning it had; a pack that was not opened is marked false, with [selectorSource] saying
     * exactly what it came from.
     */
    val selectorsVerified: Boolean = true,
    val selectorSource: String = ""
) {
    /** The line the app shows for this profile's confidence. Absent when the profile predates the field. */
    fun selectorConfidenceLabel(): String? = when {
        selectorsVerified -> null
        selectorSource.isNotBlank() -> "Selectors unverified: $selectorSource"
        else -> "Selectors unverified: no page was opened for this profile"
    }
    companion object {
        /** r222: the profile every site without one of its own is scraped with. */
        const val GENERIC_PROFILE_ID = "generic"

        val DEFAULT_INPUT_SELECTORS = listOf(
            "#prompt-textarea",
            "div.ProseMirror[contenteditable='true']",
            "rich-textarea div[contenteditable='true']",
            "textarea",
            "div[contenteditable='true']",
            "[contenteditable='plaintext-only']",
            "[role='textbox']"
        )
    }
}

data class ScraperConfig(
    val version: Int,
    val profiles: List<ScraperProfile>,
    /**
     * r310: the capture selectors a page is watched with when the provider has no row for it.
     *
     * Read from the file's `captureDefaults` block, so a selector the capture path uses can be corrected
     * without a rebuild, exactly like the rest of this file. When the block is absent the app's own
     * [CaptureSelectors.SHIPPED] baseline applies, which is what every config written before this round
     * means and what every test JSON without the block gets.
     */
    val captureDefaults: CaptureSelectors = CaptureSelectors.SHIPPED
)

/** r352: which table is actually in use, so the screen can say it and a test can assert it. */
enum class CatalogueOrigin {
    /** The person's own edited copy of the selector file. It wins over everything. */
    EDITED,

    /** A remote catalogue this build accepted. */
    REMOTE,

    /** The catalogue this build ships, which is also what a broken or absent file falls back to. */
    SHIPPED
}

/** r310: what a load produced, and why it is not the file that was asked for when it is not. */
data class ConfigLoadOutcome(
    val config: ScraperConfig,
    val warning: String?,
    /** r352: which table this is. Shipped unless a caller says otherwise, which is what every pre-r352 call means. */
    val origin: CatalogueOrigin = CatalogueOrigin.SHIPPED
)

/**
 * Loads customizable CSS/DOM scraper profiles, input selectors, and quota triggers from
 * `File(appContext.filesDir, "scraper_profiles.json")`, automatically seeded on first run
 * from `app/src/main/assets/scraper_profiles.json` so users can live-edit broken selectors
 * in Settings without rebuilding the APK.
 *
 * r352: a catalogue fetched from an address the person names sits between those two, and
 * [parseWithRemote] is the whole precedence rule: their edited file, then the remote file, then the shipped
 * table. The remote text is set through [setRemoteCatalogue]; nothing in this class fetches anything.
 */
class ScraperConfigRepository(private val appContext: Context) {

    companion object {
        private const val ASSET_FILE_NAME = "scraper_profiles.json"
        private const val EDITABLE_FILE_NAME = "scraper_profiles.json"

        fun parseConfigJson(jsonText: String): ScraperConfig {
            val root = JSONObject(jsonText)
            val version = root.optInt("version", 1)
            // r264: the chrome list every page shares, written once in the file and prepended to the
            // profiles that carry their own list. A profile with no list gets nothing, not the base:
            // otherwise every provider would silently start running exclusion discovery.
            val discoveryExclusionsBase = root.optJSONArray("discoveryExclusionsBase").toStringList()
            // r310: the capture path's baseline selectors, in the file so a selector it uses can be fixed
            // without a rebuild. Absent means the app's own baseline, which is what every config written
            // before this round means; present but incomplete is an error that names the field.
            val captureDefaults = root.optJSONObject("captureDefaults")?.let {
                CaptureSelectors.fromJson(it, "captureDefaults")
            } ?: CaptureSelectors.SHIPPED
            val profilesArray = root.optJSONArray("profiles")
                ?: throw IllegalArgumentException("scraper_profiles.json must define a 'profiles' array")
            if (profilesArray.length() == 0) {
                throw IllegalArgumentException("scraper_profiles.json 'profiles' array cannot be empty")
            }
            val profiles = buildList {
                for (i in 0 until profilesArray.length()) {
                    val item = profilesArray.optJSONObject(i) ?: continue
                    val quotaObj = item.optJSONObject("quotaTriggers")
                    val quotaTriggers = if (quotaObj != null) {
                        QuotaTriggers(
                            textPatterns = quotaObj.optJSONArray("textPatterns").toStringList()
                                .ifEmpty { QuotaTriggers.DEFAULT_TEXT_PATTERNS },
                            bannerSelectors = quotaObj.optJSONArray("bannerSelectors").toStringList()
                                .ifEmpty { QuotaTriggers.DEFAULT_BANNER_SELECTORS },
                            transientTextPatterns =
                                quotaObj.optJSONArray("transientTextPatterns").toStringList()
                                    .ifEmpty { QuotaTriggers.DEFAULT_TRANSIENT_PATTERNS },
                            cooldownMs = quotaObj.optLong("cooldownMs", 30_000L).coerceAtLeast(1_000L),
                            debounceMs = quotaObj.optLong("debounceMs", 450L).coerceAtLeast(100L),
                            longChatThresholdChars = quotaObj.optInt(
                                "longChatThresholdChars",
                                QuotaTriggers.DEFAULT_LONG_CHAT_THRESHOLD_CHARS
                            ).coerceAtLeast(1_000)
                        )
                    } else {
                        QuotaTriggers()
                    }

                    val versions = item.optJSONArray("versions").let { array ->
                        if (array == null) {
                            emptyList()
                        } else {
                            buildList {
                                for (v in 0 until array.length()) {
                                    val obj = array.optJSONObject(v) ?: continue
                                    val entry = SelectorVersion(
                                        label = obj.optString("label"),
                                        releasedAt = obj.optString("releasedAt"),
                                        messageTurnSelector = obj.optString("messageTurnSelector"),
                                        userMessageSelector = obj.optString("userMessageSelector"),
                                        assistantMessageSelector = obj.optString("assistantMessageSelector"),
                                        codeBlockSelector = obj.optString("codeBlockSelector", "pre code, pre")
                                    )
                                    // A version with no turn selector and no assistant selector cannot
                                    // describe a page, so it is dropped here rather than failing later.
                                    if (entry.hasSelectors()) add(entry)
                                }
                            }
                        }
                    }

                    val ownExclusions = item.optJSONArray("exclusionSelectors").toStringList()
                    val exclusionSelectors = if (ownExclusions.isEmpty()) {
                        emptyList()
                    } else {
                        (discoveryExclusionsBase + ownExclusions).distinct()
                    }

                    val inputSelectors = item.optJSONArray("inputSelectors").toStringList()
                        .ifEmpty { ScraperProfile.DEFAULT_INPUT_SELECTORS }
                    val fileInputSelector = item.optString("fileInputSelector")
                        .takeIf { it.isNotBlank() }

                    // r310: this provider's capture generations, validated here so a bad row stops the load
                    // with a message that names the profile and the row instead of failing at capture.
                    val captureVersions = item.optJSONArray("captureVersions").let { array ->
                        if (array == null) {
                            emptyList()
                        } else {
                            val providerId = item.optString("providerId")
                            val parsed = buildList {
                                for (v in 0 until array.length()) {
                                    val obj = array.optJSONObject(v)
                                        ?: throw IllegalArgumentException(
                                            "profile '$providerId' captureVersions[$v]: not a JSON object"
                                        )
                                    add(CaptureSelectors.fromJson(obj, "profile '$providerId' captureVersions[$v]"))
                                }
                            }
                            val duplicate = parsed.groupBy { it.label }.entries.firstOrNull { it.value.size > 1 }
                            if (duplicate != null) {
                                throw IllegalArgumentException(
                                    "profile '$providerId': captureVersions has two rows labelled " +
                                        "'${duplicate.key}', so which generation a page used would depend on order"
                                )
                            }
                            CaptureSelectors.newestFirst(parsed)
                        }
                    }

                    add(
                        ScraperProfile(
                            providerId = item.optString("providerId"),
                            displayName = item.optString("displayName"),
                            hostPatterns = item.optJSONArray("hostPatterns").toStringList(),
                            messageTurnSelector = item.optString("messageTurnSelector"),
                            userMessageSelector = item.optString("userMessageSelector"),
                            assistantMessageSelector = item.optString("assistantMessageSelector"),
                            codeBlockSelector = item.optString("codeBlockSelector", "pre code, pre"),
                            stripSelectors = item.optJSONArray("stripSelectors").toStringList(),
                            inputSelectors = inputSelectors,
                            fileInputSelector = fileInputSelector,
                            quotaTriggers = quotaTriggers,
                            versions = versions,
                            captureVersions = captureVersions,
                            exclusionSelectors = exclusionSelectors,
                            selectorsVerified = if (item.has("selectorsVerified")) {
                                item.optBoolean("selectorsVerified", true)
                            } else {
                                true
                            },
                            selectorSource = item.optString("selectorSource")
                        )
                    )
                }
            }
            if (profiles.isEmpty()) {
                throw IllegalArgumentException("No valid scraper profiles found in JSON")
            }
            return ScraperConfig(version = version, profiles = profiles, captureDefaults = captureDefaults)
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return buildList {
                for (i in 0 until length()) {
                    val value = optString(i)
                    if (value.isNotBlank()) add(value)
                }
            }
        }
        private val SHARED_OAUTH_HOSTS = setOf(
            "accounts.google.com",
            "myaccount.google.com",
            "oauth.googleusercontent.com",
            "apis.google.com",
            "appleid.apple.com",
            "auth0.com",
            "login.microsoftonline.com"
        )

        fun extractHostFromUrl(url: String?): String? {
            if (url.isNullOrBlank()) return null
            return try {
                URI(url.trim()).host?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
        }

        /**
         * r322: a host pattern may name a path as well as a host.
         *
         * r299 recorded the reason this exists and left it unfixed: copilot-gh's tool lives at
         * `github.com/copilot`, a host-only pattern for it claims every GitHub page - a repository, an issue,
         * a profile - and the app could then try to read one of those as a chat and save an empty or wrong
         * transcript. That round wrote "`hostPatterns` match hosts, not paths, so there is no narrower pattern
         * to write without inventing one; flagged, not worked around".
         *
         * The rule now has a form for it. `host/path` means: the host half matches exactly as it always has
         * (the host itself or one of its subdomains), and the path half must then be the URL's whole path or a
         * prefix ending on a segment boundary. So `github.com/copilot` matches `/copilot` and `/copilot/c/123`
         * and not `/copilotx` or `/torvalds/copilot`. A pattern with no `/` keeps its old meaning exactly, so
         * every other profile is unaffected.
         *
         * The evidence for copilot-gh's narrower value is the entry that produced the profile
         * (`app/src/main/assets/provider_catalog.json:2863-2873`, url and freshUrl both
         * `https://github.com/copilot`) and the source that URL was read from (Multi-Web-Chat, commit
         * a4d482f, `src-tauri/src/registry.rs:26-28`, `start_url: "https://github.com/copilot"`).
         */
        fun matchesHostPattern(url: String?, pattern: String): Boolean {
            val host = extractHostFromUrl(url) ?: return false
            if (SHARED_OAUTH_HOSTS.contains(host)) return false
            val cleanPattern = pattern.trim().lowercase().removePrefix("www.")
            if (cleanPattern.isBlank()) return false
            val slash = cleanPattern.indexOf('/')
            if (slash < 0) return host == cleanPattern || host.endsWith(".$cleanPattern")
            val patternHost = cleanPattern.substring(0, slash)
            if (patternHost.isBlank()) return false
            // A path belongs to one host. A subdomain is a different site with its own paths, so it does not
            // inherit this row's path rule; if a provider ever moves its chat to a subdomain it gets its own row.
            if (host != patternHost) return false
            // A trailing slash names the host and nothing more, so it keeps the whole-host meaning.
            val patternPath = cleanPattern.substring(slash).trimEnd('/')
            if (patternPath.isBlank()) return true
            val path = extractPathFromUrl(url)
            return path == patternPath || path.startsWith("$patternPath/")
        }

        /**
         * r322: the path half of a URL, lowercased, with no query and no fragment. A URL that cannot be
         * parsed gives an empty path, which matches no path pattern rather than every one.
         */
        fun extractPathFromUrl(url: String?): String {
            if (url.isNullOrBlank()) return ""
            return try {
                URI(url.trim()).path.orEmpty().ifBlank { "/" }
            } catch (_: Exception) {
                ""
            }
        }

        /**
         * r310: parse the file in use, and fall back to the bundled table when that file cannot be used.
         *
         * The editable copy is a text field in Settings, so a half-finished edit is a real state and a bad
         * row must not stop the app from capturing. What it must not do is pass silently: the reason comes
         * back with the config, the caller records it, and the table in use is the bundled one.
         *
         * Both sides are tried as values so this can be tested without a Context, which is the only way the
         * "a bad row fails loudly" rule gets a test rather than a sentence.
         */
        /**
         * r352: the same question as [parseWithFallback], with a remote catalogue in the middle.
         *
         * The order is the whole rule, and it is the order ophel uses between a local patch and a registry one
         * (`remote-config-cache.ts:83-100`: the local patch wins over the cached registry entry):
         *
         * 1. the person's own edited file, when it differs from the shipped one and reads - their edit wins;
         * 2. the remote catalogue, when one was accepted;
         * 3. the shipped table.
         *
         * A remote file that cannot be read never removes anything: it is skipped, the warning names it, and the
         * table in use is whatever the first two steps would have given without it. That is what makes "a
         * malformed file never costs a provider that worked before" a property of this function.
         */
        fun parseWithRemote(
            editableJson: String,
            bundledJson: () -> String,
            remoteJson: String?
        ): ConfigLoadOutcome {
            val bundled = bundledJson()
            val edited = runCatching { parseConfigJson(editableJson) }
            val editedIsOwnWork = editableJson != bundled
            if (editedIsOwnWork) {
                edited.getOrNull()?.let {
                    return ConfigLoadOutcome(it, null, CatalogueOrigin.EDITED)
                }
            }
            var remoteReason: String? = null
            if (remoteJson != null) {
                val remote = runCatching { parseConfigJson(remoteJson) }
                remote.getOrNull()?.let {
                    return ConfigLoadOutcome(it, null, CatalogueOrigin.REMOTE)
                }
                remoteReason = "the remote catalogue was rejected: " +
                    (remote.exceptionOrNull()?.localizedMessage ?: "it could not be read")
            }
            edited.getOrNull()?.let {
                return ConfigLoadOutcome(it, remoteReason, CatalogueOrigin.SHIPPED)
            }
            val editedReason = edited.exceptionOrNull()?.localizedMessage ?: "the edited file could not be read"
            val bundledConfig = runCatching { parseConfigJson(bundled) }
            bundledConfig.getOrNull()?.let {
                val reason = listOfNotNull(editedReason, remoteReason).joinToString("; ")
                return ConfigLoadOutcome(it, reason, CatalogueOrigin.SHIPPED)
            }
            throw IllegalArgumentException(
                "neither the edited selector file nor the bundled one could be read: " + editedReason +
                    "; bundled: " + (bundledConfig.exceptionOrNull()?.localizedMessage ?: "unknown error")
            )
        }

        fun parseWithFallback(editableJson: String, bundledJson: () -> String): ConfigLoadOutcome {
            val edited = runCatching { parseConfigJson(editableJson) }
            edited.getOrNull()?.let { return ConfigLoadOutcome(it, null) }
            val reason = edited.exceptionOrNull()?.localizedMessage ?: "the edited file could not be read"
            val bundled = runCatching { parseConfigJson(bundledJson()) }
            bundled.getOrNull()?.let { return ConfigLoadOutcome(it, reason) }
            throw IllegalArgumentException(
                "neither the edited selector file nor the bundled one could be read: " + reason +
                    "; bundled: " + (bundled.exceptionOrNull()?.localizedMessage ?: "unknown error")
            )
        }
    }

    @Volatile
    private var cachedConfig: ScraperConfig? = null

    /**
     * r310: what was wrong with the editable file the last time it was read, when it could not be used.
     *
     * Set when the user's own copy of `scraper_profiles.json` failed to parse and something else took its
     * place, and - since r352 - also when an accepted remote catalogue could not be read and the shipped
     * table was used instead. Null means the table in use is the one that was asked for. It exists so a bad
     * row is reported where it is found instead of showing up as a capture that quietly read nothing.
     */
    @Volatile
    var lastLoadWarning: String? = null
        private set

    /**
     * r352: which table [loadConfig] last produced, so the settings screen can say "shipped" or "remote" instead
     * of implying that a refresh changed something when it did not.
     */
    @Volatile
    var lastOrigin: CatalogueOrigin = CatalogueOrigin.SHIPPED
        private set

    /**
     * r352: the accepted remote catalogue's text, or null. Set by the view model from the cache at startup and
     * after a refresh; changing it drops the parsed config so the next load reads the new table.
     */
    @Volatile
    private var remoteJson: String? = null

    fun setRemoteCatalogue(text: String?) {
        if (text == remoteJson) return
        remoteJson = text
        cachedConfig = null
    }

    private fun readBundledAssetJson(): String {
        return appContext.assets.open(ASSET_FILE_NAME).bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }
    }

    private fun ensureSeededEditableFile(): File {
        val localFile = File(appContext.filesDir, EDITABLE_FILE_NAME)
        if (!localFile.exists() || localFile.length() == 0L) {
            localFile.writeText(readBundledAssetJson(), Charsets.UTF_8)
        }
        return localFile
    }

    fun getEditableJsonText(): String {
        return ensureSeededEditableFile().readText(Charsets.UTF_8)
    }

    fun loadConfig(forceReload: Boolean = false): ScraperConfig {
        if (!forceReload) {
            cachedConfig?.let { return it }
        }

        val rawJson = try {
            getEditableJsonText()
        } catch (_: Exception) {
            readBundledAssetJson()
        }

        val outcome = parseWithRemote(rawJson, ::readBundledAssetJson, remoteJson)
        lastLoadWarning = outcome.warning
        lastOrigin = outcome.origin
        outcome.warning?.let { warning ->
            // Loud at load: the table actually in use is the bundled one, and the reason is on the record
            // before any capture runs, not discovered from a transcript that came out empty.
            DiagnosticRecorder.logSync("SCRAPER_CONFIG", "editable selectors rejected: $warning")
        }
        return outcome.config.also { cachedConfig = it }
    }

    /** r310: the capture baseline this config ships, for the script that watches the page. */
    fun captureDefaults(): CaptureSelectors = loadConfig().captureDefaults

    fun getProfile(providerId: String, currentUrl: String? = null): ScraperProfile {
        val config = loadConfig()
        if (!currentUrl.isNullOrBlank()) {
            val hostMatch = config.profiles.firstOrNull { profile ->
                profile.hostPatterns.any { hostPattern ->
                    matchesHostPattern(currentUrl, hostPattern)
                }
            }
            if (hostMatch != null) return hostMatch
        }

        // r222: a provider with no profile of its own used to fall through to config.profiles.first(),
        // which is ChatGPT — so every site without a profile was scraped with ChatGPT's selectors and
        // found nothing, which is exactly what a Meta AI capture reported. The generic profile is the
        // fallback now; profiles.first() stays only for a config that has no generic entry at all.
        return config.profiles.firstOrNull { it.providerId == providerId }
            ?: config.profiles.firstOrNull { it.providerId == ScraperProfile.GENERIC_PROFILE_ID }
            ?: config.profiles.first()
    }

    fun saveEditableJson(jsonText: String): ScraperConfig {
        val parsed = parseConfigJson(jsonText)
        File(appContext.filesDir, EDITABLE_FILE_NAME).writeText(jsonText, Charsets.UTF_8)
        cachedConfig = parsed
        // r325: the file that was just saved is the one in use, so the reason the previous one was rejected is
        // no longer true. Without this the Settings row kept reporting a file the user had already fixed, and
        // the value would only clear at the next load.
        lastLoadWarning = null
        return parsed
    }

    fun resetToBundledDefaults(): String {
        val bundled = readBundledAssetJson()
        val parsed = parseConfigJson(bundled)
        File(appContext.filesDir, EDITABLE_FILE_NAME).writeText(bundled, Charsets.UTF_8)
        cachedConfig = parsed
        // r325: same reason as saveEditableJson - a reset cannot leave a warning about the file it replaced.
        lastLoadWarning = null
        return bundled
    }
}
