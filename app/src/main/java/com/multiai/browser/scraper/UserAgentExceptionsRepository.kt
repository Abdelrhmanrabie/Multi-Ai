package com.multiai.browser.scraper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class UserAgentException(val domain: String, val reason: String = "")

data class UserAgentExceptionConfig(
    val version: Int = 1,
    val enabled: Boolean = true,
    val exceptions: List<UserAgentException> = emptyList()
)

/**
 * Per-domain fallbacks for the custom user agent.
 *
 * A browser-shaped user agent breaks some sites. Rather than one global switch, this keeps a small
 * editable list: any host listed here gets the WebView's own user agent, everything else gets the
 * reduced Chrome one. `enabled` is the kill switch.
 *
 * Follows the same shape as [ScraperConfigRepository]: a bundled asset, seeded into filesDir on
 * first run, editable from Settings, no rebuild needed.
 */
class UserAgentExceptionsRepository(private val appContext: Context) {

    companion object {
        private const val ASSET_FILE_NAME = "user_agent_exceptions.json"
        private const val EDITABLE_FILE_NAME = "user_agent_exceptions.json"

        fun parseConfigJson(jsonText: String): UserAgentExceptionConfig {
            val root = JSONObject(jsonText)
            val exceptions = buildList {
                val array = root.optJSONArray("exceptions") ?: JSONArray()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val domain = item.optString("domain").trim().lowercase()
                        .removePrefix("http://").removePrefix("https://").substringBefore('/')
                        .removePrefix("www.")
                    if (domain.isNotBlank()) {
                        add(UserAgentException(domain = domain, reason = item.optString("reason")))
                    }
                }
            }
            return UserAgentExceptionConfig(
                version = root.optInt("version", 1),
                enabled = root.optBoolean("enabled", true),
                exceptions = exceptions
            )
        }
    }

    @Volatile
    private var cached: UserAgentExceptionConfig? = null

    private fun readBundledAssetJson(): String =
        appContext.assets.open(ASSET_FILE_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun ensureSeededEditableFile(): File {
        val localFile = File(appContext.filesDir, EDITABLE_FILE_NAME)
        if (!localFile.exists() || localFile.length() == 0L) {
            localFile.writeText(readBundledAssetJson(), Charsets.UTF_8)
        }
        return localFile
    }

    fun getEditableJsonText(): String = ensureSeededEditableFile().readText(Charsets.UTF_8)

    fun loadConfig(forceReload: Boolean = false): UserAgentExceptionConfig {
        if (!forceReload) cached?.let { return it }
        val raw = try {
            getEditableJsonText()
        } catch (_: Exception) {
            readBundledAssetJson()
        }
        return parseConfigJson(raw).also { cached = it }
    }

    fun saveEditableJson(jsonText: String): UserAgentExceptionConfig {
        val parsed = parseConfigJson(jsonText)
        File(appContext.filesDir, EDITABLE_FILE_NAME).writeText(jsonText, Charsets.UTF_8)
        cached = parsed
        return parsed
    }

    fun resetToBundledDefaults(): String {
        val bundled = readBundledAssetJson()
        File(appContext.filesDir, EDITABLE_FILE_NAME).writeText(bundled, Charsets.UTF_8)
        cached = parseConfigJson(bundled)
        return bundled
    }

    fun isCustomUserAgentEnabled(): Boolean = loadConfig().enabled

    fun isException(host: String?): Boolean {
        val clean = host?.trim()?.lowercase()?.removePrefix("www.") ?: return false
        if (clean.isBlank()) return false
        return loadConfig().exceptions.any { exception ->
            clean == exception.domain || clean.endsWith("." + exception.domain)
        }
    }
}
