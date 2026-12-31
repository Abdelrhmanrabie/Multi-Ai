package com.multiai.browser.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.multiai.browser.model.NavigationLayoutMode
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "browser_session_state"
)

data class PersistedTabSlot(
    val tabId: String,
    val presetId: String,
    val customLabel: String,
    val lastVisitedUrl: String,
    val isDesktopMode: Boolean = false,
    val activeChainId: String? = null,
    val nextHopNumber: Int = 1,
    val previousHandoffBrief: String? = null,
    val activeChainSourceKey: String? = null,
    val pendingChainContinuation: Boolean = false,
    val cooldownUntilEpochMs: Long? = null
)

data class PersistedSessionState(
    val activeTabId: String,
    val activeTopicId: String = "topic-a",
    val layoutMode: NavigationLayoutMode,
    val darkModeForWebsites: Boolean = true,
    /** Hides the WebView from the user agent so Google sign-in sometimes gets through. */
    val googleUaSpoof: Boolean = true,
    val tabs: List<PersistedTabSlot>
)

/**
 * Persists open multi-account tabs, active topic workspace ID, custom slot labels,
 * last visited chat URLs, per-tab Desktop/Mobile UA state, WebView dark mode toggle,
 * cooldown timers, and active multi-hop relay chain metadata in Jetpack DataStore Preferences.
 *
 * r261: `presetId` holds the provider's catalog id (the same string `scraper_profiles.json` and the provider
 * catalog use), written from `TabUiState.provider.id`. Nothing here resolves it to a provider any more; see
 * `ProviderSessionRestore`.
 */
class SessionStateRepository(private val appContext: Context) {

    suspend fun loadSession(): PersistedSessionState? {
        val prefs = appContext.sessionDataStore.data.first()
        prefs[KEY_SESSION_JSON]?.let { raw ->
            val parsed = parseSessionJson(raw)
            if (parsed != null && parsed.tabs.isNotEmpty()) return parsed
        }
        // A snapshot that will not parse, or one with no tabs, would come back as "the user has no
        // tabs at all". The previous good snapshot is one write behind, so use it.
        val backup = prefs[KEY_SESSION_BACKUP_JSON] ?: return null
        return parseSessionJson(backup)?.takeIf { it.tabs.isNotEmpty() }
    }

    suspend fun saveSession(state: PersistedSessionState) {
        val payload = serializeSessionJson(state)
        // Validate before writing: a snapshot that does not round-trip, or that has no tabs, must
        // never replace one that does.
        val roundTripped = parseSessionJson(payload)
        if (roundTripped == null || roundTripped.tabs.isEmpty()) return

        appContext.sessionDataStore.edit { prefs ->
            prefs[KEY_SESSION_JSON]?.let { previous -> prefs[KEY_SESSION_BACKUP_JSON] = previous }
            prefs[KEY_SESSION_JSON] = payload
        }
    }

    suspend fun clearSession() {
        appContext.sessionDataStore.edit { prefs ->
            prefs.remove(KEY_SESSION_JSON)
        }
    }

    companion object {
        private val KEY_SESSION_JSON = stringPreferencesKey("persisted_session_json_v1")

        /** The snapshot before the last write. Only read when the current one is unusable. */
        private val KEY_SESSION_BACKUP_JSON = stringPreferencesKey("persisted_session_json_v1_backup")

        fun serializeSessionJson(state: PersistedSessionState): String {
            val tabsArray = JSONArray()
            state.tabs.forEach { slot ->
                tabsArray.put(
                    JSONObject().apply {
                        put("tabId", slot.tabId)
                        put("presetId", slot.presetId)
                        put("customLabel", slot.customLabel)
                        put("lastVisitedUrl", slot.lastVisitedUrl)
                        put("isDesktopMode", slot.isDesktopMode)
                        put("activeChainId", slot.activeChainId ?: JSONObject.NULL)
                        put("nextHopNumber", slot.nextHopNumber)
                        put("previousHandoffBrief", slot.previousHandoffBrief ?: JSONObject.NULL)
                        put("activeChainSourceKey", slot.activeChainSourceKey ?: JSONObject.NULL)
                        put("pendingChainContinuation", slot.pendingChainContinuation)
                        put("cooldownUntilEpochMs", slot.cooldownUntilEpochMs ?: JSONObject.NULL)
                    }
                )
            }

            return JSONObject().apply {
                put("activeTabId", state.activeTabId)
                put("activeTopicId", state.activeTopicId)
                put("layoutMode", state.layoutMode.name)
                put("darkModeForWebsites", state.darkModeForWebsites)
                put("googleUaSpoof", state.googleUaSpoof)
                put("tabs", tabsArray)
            }.toString()
        }

        fun parseSessionJson(rawJson: String): PersistedSessionState? {
            return try {
                val root = JSONObject(rawJson)
                val tabsArray = root.optJSONArray("tabs") ?: return null
                val tabs = mutableListOf<PersistedTabSlot>()

                for (i in 0 until tabsArray.length()) {
                    val obj = tabsArray.optJSONObject(i) ?: continue
                    val tabId = obj.optString("tabId").trim()
                    val presetId = obj.optString("presetId").trim()
                    // r261: the id is stored, not an enum constant, and it is the catalog's id - so this file no
                    // longer has an opinion about which providers exist. A tab for a provider this build has
                    // never heard of parses here and is dropped by the view model, which owns the catalog; a tab
                    // for a provider the catalog gained since the session was written now survives.
                    if (tabId.isEmpty() || presetId.isEmpty()) continue
                    val rawCooldown = obj.optLong("cooldownUntilEpochMs", 0L)

                    tabs += PersistedTabSlot(
                        tabId = tabId,
                        presetId = presetId,
                        // Both fall back to the provider's own data in the view model, which has the catalog.
                        customLabel = obj.optString("customLabel"),
                        lastVisitedUrl = obj.optString("lastVisitedUrl"),
                        isDesktopMode = obj.optBoolean("isDesktopMode", false),
                        activeChainId = obj.optString("activeChainId").takeIf {
                            it.isNotBlank() && it != "null"
                        },
                        nextHopNumber = obj.optInt("nextHopNumber", 1).coerceAtLeast(1),
                        previousHandoffBrief = obj.optString("previousHandoffBrief").takeIf {
                            it.isNotBlank() && it != "null"
                        },
                        activeChainSourceKey = obj.optString("activeChainSourceKey").takeIf {
                            it.isNotBlank() && it != "null"
                        },
                        pendingChainContinuation = obj.optBoolean("pendingChainContinuation", false),
                        cooldownUntilEpochMs = rawCooldown.takeIf { it > 0L }
                    )
                }

                if (tabs.isEmpty()) return null

                val layoutModeName = root.optString("layoutMode", NavigationLayoutMode.BOTTOM_BAR.name)
                val layoutMode = NavigationLayoutMode.entries.firstOrNull { it.name == layoutModeName }
                    ?: NavigationLayoutMode.BOTTOM_BAR
                val requestedActive = root.optString("activeTabId")
                val activeTabId = if (tabs.any { it.tabId == requestedActive }) {
                    requestedActive
                } else {
                    tabs.first().tabId
                }
                val activeTopicId = root.optString("activeTopicId").ifBlank { "topic-a" }
                val darkModeForWebsites = root.optBoolean("darkModeForWebsites", true)
                val googleUaSpoof = root.optBoolean("googleUaSpoof", true)

                PersistedSessionState(
                    activeTabId = activeTabId,
                    activeTopicId = activeTopicId,
                    layoutMode = layoutMode,
                    darkModeForWebsites = darkModeForWebsites,
                    googleUaSpoof = googleUaSpoof,
                    tabs = tabs
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
