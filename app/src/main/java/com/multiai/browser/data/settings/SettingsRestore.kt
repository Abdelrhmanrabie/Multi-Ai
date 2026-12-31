package com.multiai.browser.data.settings

/**
 * r349: applying a backup, or not applying any of it.
 *
 * The codec already decides whether a document is one this build can read. What it cannot decide is the other
 * half of the promise: a restore that refuses must leave the settings exactly as they were. That is not a
 * property of a reader, it is a property of the order of the writes, so it lives here where a test can watch it
 * with a [Target] that records what it was asked to do.
 *
 * The rule is one sentence: on a refusal, nothing is called at all. The refusal's own sentence is returned, so
 * the screen shows the reason the codec gave rather than a second, vaguer one.
 *
 * The shape of the report follows ophel's backup restore (`src/core/backup-codec.ts`, commit cc7decd3,
 * GPL-3.0), which returns `restoredKeys` and `ignoredKeys` beside the document rather than a bare "done" - a
 * restore that cannot say what it left alone is the partial lie this whole file exists to prevent.
 */
object SettingsRestore {

    /**
     * Everything a restore writes. The app implements it over its stores; a test implements it over a list of
     * calls, which is how "a refused restore writes nothing" becomes checkable without a device.
     */
    interface Target {
        fun putCompression(settings: CompressionSettings)
        fun putProviders(favourites: List<String>, enabled: List<String>, order: List<String>)
        fun putDisplay(textZoomPercent: Int, maxActiveWebViews: Int)
        fun putGroups(expanded: List<String>)
        fun putDarkSites(hosts: List<String>)
        fun putUserAgentExceptions(json: String)
        fun putCaptureAutoScroll(enabled: Boolean)
        fun putHealedSelectors(selectors: List<BackupSelector>)
        fun putCooldowns(cooldowns: List<BackupCooldown>)
        fun putSiteScripts(entries: List<SiteScript>)
        fun putPrompts(prompts: List<SavedPrompt>)
    }

    /** How many settings groups a full document carries, for the sentence. */
    private const val GROUP_COUNT = 11

    /**
     * Apply [result] to [target], or write nothing at all. Returns the sentence the screen shows.
     */
    fun apply(result: SettingsBackupResult, target: Target): String {
        return when (result) {
            is SettingsBackupResult.Refused -> result.reason
            is SettingsBackupResult.Ok -> {
                val backup = result.backup
                target.putCompression(backup.compression)
                target.putProviders(
                    favourites = backup.favouriteProviders,
                    enabled = backup.enabledProviders,
                    order = backup.serviceOrder
                )
                target.putDisplay(
                    textZoomPercent = backup.textZoomPercent,
                    maxActiveWebViews = backup.maxActiveWebViews
                )
                target.putGroups(backup.openSettingsGroups)
                target.putDarkSites(backup.darkSiteHosts)
                target.putUserAgentExceptions(backup.userAgentExceptionsJson)
                // A store the file does not carry is not written at all: decoding a v1 file fills those three
                // with defaults, and writing a default over a setting the person chose is exactly the silent
                // change this round is against.
                val missing = result.leftAlone.toSet()
                if (SettingsBackupCodec.LABEL_CAPTURE_SCROLL !in missing) {
                    target.putCaptureAutoScroll(backup.captureAutoScrollEnabled)
                }
                if (SettingsBackupCodec.LABEL_SELECTORS !in missing) {
                    target.putHealedSelectors(backup.healedSelectors)
                }
                if (SettingsBackupCodec.LABEL_COOLDOWNS !in missing) {
                    target.putCooldowns(backup.providerCooldowns)
                }
                if (SettingsBackupCodec.LABEL_SITE_SCRIPTS !in missing) {
                    target.putSiteScripts(backup.siteScripts)
                }
                if (SettingsBackupCodec.LABEL_PROMPTS !in missing) {
                    target.putPrompts(backup.savedPrompts)
                }
                sentence(result.leftAlone)
            }
        }
    }

    /**
     * What the person reads. A file from an older build restores what it has and names what it could not carry,
     * because "restored" over a document that was missing three stores is the same lie as a silent default.
     */
    fun sentence(leftAlone: List<String>): String {
        if (leftAlone.isEmpty()) {
            return "Settings restored from the backup: all " + GROUP_COUNT + " groups."
        }
        val tail = if (leftAlone.size == 1) {
            "this file was written by an older version of the app and does not carry it, so it was left as it is."
        } else {
            "this file was written by an older version of the app and does not carry them, so they were left " +
                "as they are."
        }
        return "Settings restored from the backup, except " + leftAlone.joinToString(", ") + ": " + tail
    }
}
