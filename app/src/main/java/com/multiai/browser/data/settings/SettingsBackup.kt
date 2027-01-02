package com.multiai.browser.data.settings

/**
 * r275: the settings backup, as a document and as a strict reader.
 *
 * The bar for this file is the r237 bug class: a restore that carries only some of the stored state is a partial
 * lie, because the fields it does not carry silently come back as defaults. So the reader is strict in both
 * directions - a field it does not know and a field it expects but does not find are both a refusal, not a skip -
 * and the round-trip test compares a fully populated object with what comes back out, which fails the moment a
 * field is added to [CompressionSettings] and not to this file.
 *
 * r349: strictness has one exception, and the file's own version makes it. A field this build expects that a file
 * of the current version does not carry is still a refusal. A field the file's version never had is not: it is
 * named in [SettingsBackupResult.Ok.leftAlone] and [SettingsRestore] does not write it, so an older backup
 * restores what it actually holds instead of a version of the settings it never saw.
 *
 * The format is a versioned `key=value` list rather than JSON on purpose: no parser dependency, every value on one
 * line, and "is this key one I know" is a set membership test instead of a schema. It is plain text, which is also
 * the honest thing to say about it: it carries the API keys in clear, so it is a secret and the app says so where
 * the backup is taken.
 */
/** r349: one learned selector, carried by the backup so a restore does not have to relearn it. */
data class BackupSelector(
    val providerId: String,
    val selector: String,
    val savedAtEpochMs: Long,
    val turnsSeen: Int
)

/** r349: one provider cooldown, carried so the restore does not show a provider as ready when it is not. */
data class BackupCooldown(
    val baseUrl: String,
    val status: Int,
    val atEpochMs: Long,
    val retryAfterMs: Long?
)

data class SettingsBackup(
    val compression: CompressionSettings,
    val favouriteProviders: List<String>,
    val enabledProviders: List<String>,
    val serviceOrder: List<String>,
    val textZoomPercent: Int,
    val maxActiveWebViews: Int,
    val openSettingsGroups: List<String>,
    val darkSiteHosts: List<String>,
    val userAgentExceptionsJson: String,
    /**
     * r349: the three stores v1 did not carry. They are last and defaulted so a caller that builds a document by
     * hand still compiles, and so a v1 file decodes into a document whose only missing fields are these.
     */
    val captureAutoScrollEnabled: Boolean = true,
    val healedSelectors: List<BackupSelector> = emptyList(),
    val providerCooldowns: List<BackupCooldown> = emptyList(),
    /** r350: the stylesheet and script attached to each host. Empty is the shipped state. */
    val siteScripts: List<SiteScript> = emptyList(),
    /** r351: the saved prompt library. Empty is the shipped state. */
    val savedPrompts: List<SavedPrompt> = emptyList()
)

sealed interface SettingsBackupResult {
    /**
     * [leftAlone] names the settings this file does not carry because it was written by an older build; the
     * restore leaves them as they are and says so, rather than filling them with defaults and calling that a
     * restore. It is empty for a file of the current version.
     */
    data class Ok(val backup: SettingsBackup, val leftAlone: List<String> = emptyList()) : SettingsBackupResult

    /** [reason] is the sentence the screen shows; it names the field, so a refusal is actionable. */
    data class Refused(val reason: String) : SettingsBackupResult
}

object SettingsBackupCodec {

    /**
     * r349: version 2 added the capture preference, the learned selectors and the provider cooldowns. A v1 file is
     * still read - its fields restore, and the three it cannot know are named as left alone - because refusing an
     * older backup outright would make every backup a person already has worthless on the day the app grows.
     *
     * r415: version 5 adds prompt category and pinned state to each saved prompt. A v4 file still restores its
     * prompts; the two fields that version never had fall back to their defaults instead of skipping the library.
     */
    const val VERSION = 5

    /** The version that first carried each key group, so a file's own version says what it may lack. */
    private const val V2 = 2
    private const val V3 = 3
    private const val V4 = 4
    private const val V5 = 5
    const val MAGIC = "multiai-settings-backup"

    /** What the file is called in the picker. `.txt` because that is what it is. */
    const val FILE_NAME = "multiai-settings-backup.txt"

    private const val K_SUMMARIZATION_MODE = "compression.summarizationMode"
    private const val K_SUMMARIZER_TAB = "compression.summarizerTabId"
    private const val K_EXTRACTION_MODE = "compression.extractionMode"
    private const val K_PROVIDER_FORMAT = "compression.providerFormat"
    private const val K_BASE_URL = "compression.baseUrl"
    private const val K_API_KEY = "compression.apiKey"
    private const val K_MODEL_NAME = "compression.modelName"
    private const val K_CHUNK_SIZE = "compression.chunkSizeChars"
    private const val K_TARGET_BUDGET = "compression.targetBudgetChars"
    private const val K_AUTO_CONTINUE = "compression.autoContinueSameProvider"
    private const val K_FREE_ONLY = "compression.freeOnlyMode"
    private const val K_TOOL_CALLING = "compression.toolCallingEnabled"
    private const val K_IN_PAGE_TOOLS = "compression.inPageToolsEnabled"
    private const val K_IN_PAGE_FULL_URL = "compression.inPageToolFullUrlEnabled"
    private const val K_MCP_URL = "compression.mcpServerUrl"
    private const val K_MCP_TRANSPORT = "compression.mcpTransport"
    private const val K_TAIL_TURNS = "compression.verbatimTailTurns"
    private const val K_PROFILE_COUNT = "compression.apiProfiles.count"
    private const val P_PROFILE = "compression.apiProfiles."

    private const val K_FAVOURITES = "providers.favourites"
    private const val K_ENABLED = "providers.enabled"
    private const val K_ORDER = "providers.serviceOrder"

    private const val K_TEXT_ZOOM = "display.textZoomPercent"
    private const val K_MAX_ACTIVE = "display.maxActiveWebViews"

    private const val K_GROUPS = "settingsGroups.expanded"
    private const val K_DARK_SITES = "darkSites.hosts"
    private const val K_UA_JSON = "userAgentExceptions.json"

    private const val K_AUTO_SCROLL = "capture.autoScrollEnabled"
    private const val K_SELECTOR_COUNT = "selectors.healed.count"
    private const val P_SELECTOR = "selectors.healed."
    private const val K_COOLDOWN_COUNT = "cooldowns.count"
    private const val P_COOLDOWN = "cooldowns."

    private const val K_SITE_SCRIPT_COUNT = "siteScripts.count"
    private const val P_SITE_SCRIPT = "siteScripts."

    private const val K_PROMPT_COUNT = "prompts.count"
    private const val P_PROMPT = "prompts."

    private val PROFILE_FIELDS = listOf(
        "id", "name", "enabled", "providerId", "providerFormat", "baseUrl", "apiKey", "modelName"
    )

    private val LIST_KEYS = listOf(K_FAVOURITES, K_ENABLED, K_ORDER, K_GROUPS, K_DARK_SITES)

    private val SELECTOR_FIELDS = listOf("providerId", "selector", "savedAt", "turns")
    private val COOLDOWN_FIELDS = listOf("baseUrl", "status", "at", "retryAfter")
    private val SITE_SCRIPT_FIELDS = listOf("host", "css", "js", "enabled")
    private val PROMPT_FIELDS = listOf("id", "title", "text", "category", "pinned")

    /** True for every key version 2 introduced: a v1 file has none of them, and a restore says so. */
    private fun isV2Key(key: String): Boolean =
        key == K_AUTO_SCROLL || key == K_SELECTOR_COUNT || key == K_COOLDOWN_COUNT ||
            key.startsWith(P_SELECTOR) || key.startsWith(P_COOLDOWN)

    /** The fields added to each saved prompt in version 5; a v4 prompt restores without them. */
    private fun isPromptV5Key(key: String): Boolean =
        key.startsWith(P_PROMPT) && (key.endsWith(".category") || key.endsWith(".pinned"))

    /** The version that first carried [key]; a file older than that may not have it, and may not need it. */
    private fun introducedIn(key: String): Int = when {
        isPromptV5Key(key) -> V5
        key == K_PROMPT_COUNT || key.startsWith(P_PROMPT) -> V4
        key == K_SITE_SCRIPT_COUNT || key.startsWith(P_SITE_SCRIPT) -> V3
        isV2Key(key) -> V2
        else -> 1
    }

    /**
     * The names a v1 file's missing stores are reported under. They are public because [SettingsRestore] has to
     * skip exactly these writes: a v1 restore must leave the current capture preference, selectors and cooldowns
     * untouched, not overwrite them with the defaults a document without them would decode to.
     */
    const val LABEL_CAPTURE_SCROLL = "capture.autoScrollEnabled"
    const val LABEL_SELECTORS = "selectors.healed"
    const val LABEL_COOLDOWNS = "cooldowns"
    const val LABEL_SITE_SCRIPTS = "siteScripts"
    const val LABEL_PROMPTS = "prompts"

    /** What a v1 file cannot carry, in the order the restore sentence lists them. */
    private val V2_LABELS = listOf(LABEL_CAPTURE_SCROLL, LABEL_SELECTORS, LABEL_COOLDOWNS)

    fun encode(backup: SettingsBackup): String {
        val lines = mutableListOf<String>()
        lines += MAGIC
        lines += "version=$VERSION"

        val c = backup.compression
        lines += "$K_SUMMARIZATION_MODE=${c.summarizationMode.name}"
        lines += "$K_SUMMARIZER_TAB=${escape(c.summarizerTabId)}"
        lines += "$K_EXTRACTION_MODE=${c.extractionMode.name}"
        lines += "$K_PROVIDER_FORMAT=${c.providerFormat.name}"
        lines += "$K_BASE_URL=${escape(c.baseUrl)}"
        lines += "$K_API_KEY=${escape(c.apiKey)}"
        lines += "$K_MODEL_NAME=${escape(c.modelName)}"
        lines += "$K_CHUNK_SIZE=${c.chunkSizeChars}"
        lines += "$K_TARGET_BUDGET=${c.targetBudgetChars}"
        lines += "$K_AUTO_CONTINUE=${c.autoContinueSameProvider}"
        lines += "$K_FREE_ONLY=${c.freeOnlyMode}"
        lines += "$K_TOOL_CALLING=${c.toolCallingEnabled}"
        lines += "$K_IN_PAGE_TOOLS=${c.inPageToolsEnabled}"
        lines += "$K_IN_PAGE_FULL_URL=${c.inPageToolFullUrlEnabled}"
        lines += "$K_MCP_URL=${escape(c.mcpServerUrl)}"
        lines += "$K_MCP_TRANSPORT=${escape(c.mcpTransport)}"
        lines += "$K_TAIL_TURNS=${c.verbatimTailTurns}"
        lines += "$K_PROFILE_COUNT=${c.apiProfiles.size}"
        c.apiProfiles.forEachIndexed { index, profile ->
            lines += "${P_PROFILE}$index.id=${escape(profile.id)}"
            lines += "${P_PROFILE}$index.name=${escape(profile.name)}"
            lines += "${P_PROFILE}$index.enabled=${profile.enabled}"
            lines += "${P_PROFILE}$index.providerId=${escape(profile.providerId)}"
            lines += "${P_PROFILE}$index.providerFormat=${profile.providerFormat.name}"
            lines += "${P_PROFILE}$index.baseUrl=${escape(profile.baseUrl)}"
            lines += "${P_PROFILE}$index.apiKey=${escape(profile.apiKey)}"
            lines += "${P_PROFILE}$index.modelName=${escape(profile.modelName)}"
        }

        lines += encodeList(K_FAVOURITES, backup.favouriteProviders)
        lines += encodeList(K_ENABLED, backup.enabledProviders)
        lines += encodeList(K_ORDER, backup.serviceOrder)

        lines += "$K_TEXT_ZOOM=${backup.textZoomPercent}"
        lines += "$K_MAX_ACTIVE=${backup.maxActiveWebViews}"
        lines += encodeList(K_GROUPS, backup.openSettingsGroups)
        lines += encodeList(K_DARK_SITES, backup.darkSiteHosts)
        lines += "$K_UA_JSON=${escape(backup.userAgentExceptionsJson)}"

        // r349: the stores version 1 could not carry.
        lines += "$K_AUTO_SCROLL=${backup.captureAutoScrollEnabled}"
        lines += "$K_SELECTOR_COUNT=${backup.healedSelectors.size}"
        backup.healedSelectors.forEachIndexed { index, record ->
            val prefix = "$P_SELECTOR$index."
            lines += "${prefix}providerId=${escape(record.providerId)}"
            lines += "${prefix}selector=${escape(record.selector)}"
            lines += "${prefix}savedAt=${record.savedAtEpochMs}"
            lines += "${prefix}turns=${record.turnsSeen}"
        }
        lines += "$K_PROMPT_COUNT=${backup.savedPrompts.size}"
        backup.savedPrompts.forEachIndexed { index, prompt ->
            val prefix = "$P_PROMPT$index."
            lines += "${prefix}id=${escape(prompt.id)}"
            lines += "${prefix}title=${escape(prompt.title)}"
            lines += "${prefix}text=${escape(prompt.text)}"
            lines += "${prefix}category=${escape(prompt.category)}"
            lines += "${prefix}pinned=${prompt.pinned}"
        }
        lines += "$K_SITE_SCRIPT_COUNT=${backup.siteScripts.size}"
        backup.siteScripts.forEachIndexed { index, entry ->
            val prefix = "$P_SITE_SCRIPT$index."
            lines += "${prefix}host=${escape(entry.host)}"
            lines += "${prefix}css=${escape(entry.css)}"
            lines += "${prefix}js=${escape(entry.js)}"
            lines += "${prefix}enabled=${entry.enabled}"
        }
        lines += "$K_COOLDOWN_COUNT=${backup.providerCooldowns.size}"
        backup.providerCooldowns.forEachIndexed { index, cooldown ->
            val prefix = "$P_COOLDOWN$index."
            lines += "${prefix}baseUrl=${escape(cooldown.baseUrl)}"
            lines += "${prefix}status=${cooldown.status}"
            lines += "${prefix}at=${cooldown.atEpochMs}"
            lines += "${prefix}retryAfter=${cooldown.retryAfterMs?.toString().orEmpty()}"
        }
        return lines.joinToString("\n", postfix = "\n")
    }

    fun decode(text: String): SettingsBackupResult {
        val rawLines = text.split("\n").map { it.trimEnd('\r') }.filter { it.isNotBlank() }
        if (rawLines.isEmpty() || rawLines.first() != MAGIC) {
            return SettingsBackupResult.Refused("This is not a MultiAI settings backup.")
        }

        val map = LinkedHashMap<String, String>()
        for (line in rawLines.drop(1)) {
            val split = line.indexOf('=')
            if (split <= 0) {
                return SettingsBackupResult.Refused(
                    "This file has a line without a value: ${line.take(40)}. Nothing was changed."
                )
            }
            val key = line.substring(0, split)
            if (map.containsKey(key)) {
                return SettingsBackupResult.Refused("This file has the same field twice: $key. Nothing was changed.")
            }
            map[key] = line.substring(split + 1)
        }

        val version = map["version"]
            ?: return SettingsBackupResult.Refused("This file has no version. Nothing was changed.")
        val fileVersion = version.toIntOrNull()
            ?: return SettingsBackupResult.Refused(
                "The version in this file is not a number: $version. Nothing was changed."
            )
        if (fileVersion < 1 || fileVersion > VERSION) {
            return SettingsBackupResult.Refused(
                "This backup was written by a different version of the app (file version $version, this build reads $VERSION). Nothing was changed."
            )
        }

        // Unknown keys first: a file from a newer build is refused rather than half-applied.
        val known = knownKeys(map)
        val unknown = map.keys.firstOrNull { it !in known }
        if (unknown != null) {
            return SettingsBackupResult.Refused(
                "This file has a field this build does not know: $unknown. Nothing was changed."
            )
        }
        // A field the file's own version should have had is a refusal; a field that version did not have yet is
        // named as left alone, which is the difference between a partial file and an older one.
        val missing = known.firstOrNull { key -> key !in map.keys && introducedIn(key) <= fileVersion }
        if (missing != null) {
            return SettingsBackupResult.Refused(
                "This file is missing $missing, so it would restore only part of your settings. Nothing was changed."
            )
        }
        val leftAlone = buildList {
            if (fileVersion < V2) addAll(V2_LABELS)
            if (fileVersion < V3) add(LABEL_SITE_SCRIPTS)
            if (fileVersion < V4) add(LABEL_PROMPTS)
        }

        fun str(key: String): String = unescape(map.getValue(key))

        var badNumber: String? = null
        fun int(key: String): Int {
            val parsed = map.getValue(key).toIntOrNull()
            if (parsed == null) badNumber = key
            return parsed ?: 0
        }

        var badLong: String? = null
        fun long(key: String): Long {
            val parsed = map.getValue(key).toLongOrNull()
            if (parsed == null) badLong = key
            return parsed ?: 0L
        }

        var badBoolean: String? = null
        fun bool(key: String): Boolean {
            val parsed = map.getValue(key).toBooleanStrictOrNull()
            if (parsed == null) badBoolean = key
            return parsed ?: false
        }

        val summarizationMode = enumOf<SummarizationMode>(map.getValue(K_SUMMARIZATION_MODE))
            ?: return SettingsBackupResult.Refused("Unknown summarization mode in this file. Nothing was changed.")
        val extractionMode = enumOf<ExtractionMode>(map.getValue(K_EXTRACTION_MODE))
            ?: return SettingsBackupResult.Refused("Unknown extraction mode in this file. Nothing was changed.")
        val providerFormat = enumOf<LlmProviderFormat>(map.getValue(K_PROVIDER_FORMAT))
            ?: return SettingsBackupResult.Refused("Unknown provider format in this file. Nothing was changed.")

        val profileCount = int(K_PROFILE_COUNT)
        val profiles = mutableListOf<ApiProfile>()
        for (index in 0 until profileCount) {
            val prefix = "$P_PROFILE$index."
            val profileFormat = enumOf<LlmProviderFormat>(map.getValue(prefix + "providerFormat"))
                ?: return SettingsBackupResult.Refused(
                    "Unknown provider format in API profile ${index + 1}. Nothing was changed."
                )
            profiles += ApiProfile(
                id = str(prefix + "id"),
                name = str(prefix + "name"),
                enabled = bool(prefix + "enabled"),
                providerId = str(prefix + "providerId"),
                providerFormat = profileFormat,
                baseUrl = str(prefix + "baseUrl"),
                apiKey = str(prefix + "apiKey"),
                modelName = str(prefix + "modelName")
            )
        }

        val backup = SettingsBackup(
            compression = CompressionSettings(
                summarizationMode = summarizationMode,
                summarizerTabId = str(K_SUMMARIZER_TAB),
                extractionMode = extractionMode,
                providerFormat = providerFormat,
                baseUrl = str(K_BASE_URL),
                apiKey = str(K_API_KEY),
                modelName = str(K_MODEL_NAME),
                chunkSizeChars = int(K_CHUNK_SIZE),
                targetBudgetChars = int(K_TARGET_BUDGET),
                autoContinueSameProvider = bool(K_AUTO_CONTINUE),
                freeOnlyMode = bool(K_FREE_ONLY),
                toolCallingEnabled = bool(K_TOOL_CALLING),
                inPageToolsEnabled = bool(K_IN_PAGE_TOOLS),
                inPageToolFullUrlEnabled = bool(K_IN_PAGE_FULL_URL),
                mcpServerUrl = str(K_MCP_URL),
                mcpTransport = str(K_MCP_TRANSPORT),
                verbatimTailTurns = int(K_TAIL_TURNS),
                apiProfiles = profiles
            ),
            favouriteProviders = decodeList(map, K_FAVOURITES),
            enabledProviders = decodeList(map, K_ENABLED),
            serviceOrder = decodeList(map, K_ORDER),
            textZoomPercent = int(K_TEXT_ZOOM),
            maxActiveWebViews = int(K_MAX_ACTIVE),
            openSettingsGroups = decodeList(map, K_GROUPS),
            darkSiteHosts = decodeList(map, K_DARK_SITES),
            userAgentExceptionsJson = str(K_UA_JSON),
            captureAutoScrollEnabled = if (map.containsKey(K_AUTO_SCROLL)) bool(K_AUTO_SCROLL) else true,
            healedSelectors = (0 until (map[K_SELECTOR_COUNT]?.toIntOrNull() ?: 0)).map { index ->
                val prefix = "$P_SELECTOR$index."
                BackupSelector(
                    providerId = str(prefix + "providerId"),
                    selector = str(prefix + "selector"),
                    savedAtEpochMs = long(prefix + "savedAt"),
                    turnsSeen = int(prefix + "turns")
                )
            },
            savedPrompts = (0 until (map[K_PROMPT_COUNT]?.toIntOrNull() ?: 0)).map { index ->
                val prefix = "$P_PROMPT$index."
                SavedPrompt(
                    id = str(prefix + "id"),
                    title = str(prefix + "title"),
                    text = str(prefix + "text"),
                    // v4 files predate these two prompt fields; default them rather than dropping the prompt.
                    category = if (map.containsKey(prefix + "category")) {
                        str(prefix + "category")
                    } else {
                        SavedPrompt.DEFAULT_CATEGORY
                    },
                    pinned = if (map.containsKey(prefix + "pinned")) bool(prefix + "pinned") else false
                )
            }.filter { it.id.isNotBlank() && it.text.isNotBlank() },
            siteScripts = (0 until (map[K_SITE_SCRIPT_COUNT]?.toIntOrNull() ?: 0)).map { index ->
                val prefix = "$P_SITE_SCRIPT$index."
                SiteScript(
                    host = str(prefix + "host"),
                    css = str(prefix + "css"),
                    js = str(prefix + "js"),
                    enabled = if (map.containsKey(prefix + "enabled")) bool(prefix + "enabled") else false
                )
            }.filter { it.host.isNotBlank() && it.hasAnything },
            providerCooldowns = (0 until (map[K_COOLDOWN_COUNT]?.toIntOrNull() ?: 0)).map { index ->
                val prefix = "$P_COOLDOWN$index."
                val retry = map[prefix + "retryAfter"].orEmpty()
                BackupCooldown(
                    baseUrl = str(prefix + "baseUrl"),
                    status = int(prefix + "status"),
                    atEpochMs = long(prefix + "at"),
                    retryAfterMs = if (retry.isBlank()) null else retry.toLongOrNull()
                )
            }
        )

        badNumber?.let {
            return SettingsBackupResult.Refused("$it is not a number in this file. Nothing was changed.")
        }
        badLong?.let {
            return SettingsBackupResult.Refused("$it is not a number in this file. Nothing was changed.")
        }
        badBoolean?.let {
            return SettingsBackupResult.Refused("$it is not true or false in this file. Nothing was changed.")
        }
        return SettingsBackupResult.Ok(backup, leftAlone)
    }

    /** Every key this build can read, computed from the file itself so the two checks stay one rule. */
    private fun knownKeys(map: Map<String, String>): Set<String> {
        val keys = mutableSetOf(
            "version",
            K_SUMMARIZATION_MODE, K_SUMMARIZER_TAB, K_EXTRACTION_MODE, K_PROVIDER_FORMAT,
            K_BASE_URL, K_API_KEY, K_MODEL_NAME, K_CHUNK_SIZE, K_TARGET_BUDGET,
            K_AUTO_CONTINUE, K_FREE_ONLY, K_TOOL_CALLING, K_IN_PAGE_TOOLS, K_IN_PAGE_FULL_URL,
            K_MCP_URL, K_MCP_TRANSPORT, K_TAIL_TURNS, K_PROFILE_COUNT,
            K_TEXT_ZOOM, K_MAX_ACTIVE, K_UA_JSON
        )
        val profileCount = map[K_PROFILE_COUNT]?.toIntOrNull() ?: 0
        for (index in 0 until profileCount) {
            for (field in PROFILE_FIELDS) keys += "$P_PROFILE$index.$field"
        }
        for (listKey in LIST_KEYS) {
            val count = map["$listKey.count"]?.toIntOrNull() ?: 0
            keys += "$listKey.count"
            for (index in 0 until count) keys += "$listKey.$index"
        }
        keys += K_AUTO_SCROLL
        keys += K_SELECTOR_COUNT
        for (index in 0 until (map[K_SELECTOR_COUNT]?.toIntOrNull() ?: 0)) {
            for (field in SELECTOR_FIELDS) keys += "$P_SELECTOR$index.$field"
        }
        keys += K_PROMPT_COUNT
        for (index in 0 until (map[K_PROMPT_COUNT]?.toIntOrNull() ?: 0)) {
            for (field in PROMPT_FIELDS) keys += "$P_PROMPT$index.$field"
        }
        keys += K_SITE_SCRIPT_COUNT
        for (index in 0 until (map[K_SITE_SCRIPT_COUNT]?.toIntOrNull() ?: 0)) {
            for (field in SITE_SCRIPT_FIELDS) keys += "$P_SITE_SCRIPT$index.$field"
        }
        keys += K_COOLDOWN_COUNT
        for (index in 0 until (map[K_COOLDOWN_COUNT]?.toIntOrNull() ?: 0)) {
            for (field in COOLDOWN_FIELDS) keys += "$P_COOLDOWN$index.$field"
        }
        return keys
    }

    private fun encodeList(key: String, values: List<String>): List<String> {
        val out = mutableListOf("$key.count=${values.size}")
        values.forEachIndexed { index, value -> out += "$key.$index=${escape(value)}" }
        return out
    }

    private fun decodeList(map: Map<String, String>, key: String): List<String> {
        val count = map["$key.count"]?.toIntOrNull() ?: 0
        return (0 until count).map { index -> unescape(map.getValue("$key.$index")) }
    }

    private inline fun <reified T : Enum<T>> enumOf(name: String): T? =
        enumValues<T>().firstOrNull { it.name == name }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

    private fun unescape(value: String): String {
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch == '\\' && index + 1 < value.length) {
                when (value[index + 1]) {
                    'n' -> { out.append('\n'); index += 2; continue }
                    'r' -> { out.append('\r'); index += 2; continue }
                    '\\' -> { out.append('\\'); index += 2; continue }
                    else -> { out.append(ch); index += 1; continue }
                }
            }
            out.append(ch)
            index += 1
        }
        return out.toString()
    }
}
