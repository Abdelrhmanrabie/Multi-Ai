package com.multiai.browser.data.settings

import android.content.Context
import com.multiai.browser.webview.WebViewPool

/**
 * r274: the two display settings, in their own small file.
 *
 * They are not part of [CompressionSettings] on purpose. That object is the summariser's contract: every field in
 * it is sent, read by a provider or exported, and adding a font size to it would put a display preference inside
 * the thing a backup of the summariser carries. These two are read at startup, applied to the pool, and never
 * leave the phone.
 *
 * Stored in SharedPreferences for the same reason [ProviderPreferences] is: two integers read once at start, not
 * a document that needs a schema.
 */
data class DisplaySettings(
    val textZoomPercent: Int = WebViewPool.DEFAULT_TEXT_ZOOM_PERCENT,
    val maxActiveWebViews: Int = WebViewPool.MAX_ACTIVE_WEBVIEWS,
    val appLanguage: AppLanguage = AppLanguage.ENGLISH,
    val dynamicColorEnabled: Boolean = true,
    val privacyHideRecentsEnabled: Boolean = false,
    val privacyScreenLockEnabled: Boolean = false
) {
    companion object {
        /** What the settings row offers: the sizes a page is readable at on a phone, 100 being the page's own. */
        val TEXT_ZOOM_CHOICES: List<Int> = listOf(85, 100, 115, 130, 145)

        /** What the keep-alive row offers. The pool's own bounds, said once. */
        val KEEP_ALIVE_CHOICES: List<Int> =
            (WebViewPool.MIN_ACTIVE_WEBVIEWS..WebViewPool.MAX_ACTIVE_WEBVIEWS_LIMIT).toList()

        fun clampTextZoom(percent: Int): Int =
            percent.coerceIn(WebViewPool.MIN_TEXT_ZOOM_PERCENT, WebViewPool.MAX_TEXT_ZOOM_PERCENT)

        fun clampKeepAlive(count: Int): Int =
            count.coerceIn(WebViewPool.MIN_ACTIVE_WEBVIEWS, WebViewPool.MAX_ACTIVE_WEBVIEWS_LIMIT)

        /**
         * Which chip to mark for a stored size. A value that is not one of the choices (a file written by a build
         * that offered different sizes) marks the nearest one instead of silently marking the first.
         */
        fun textZoomIndex(percent: Int): Int {
            val clamped = clampTextZoom(percent)
            var bestIndex = 0
            var bestDistance = Int.MAX_VALUE
            TEXT_ZOOM_CHOICES.forEachIndexed { index, choice ->
                val distance = kotlin.math.abs(choice - clamped)
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestIndex = index
                }
            }
            return bestIndex
        }

        fun keepAliveIndex(count: Int): Int =
            KEEP_ALIVE_CHOICES.indexOf(clampKeepAlive(count)).coerceAtLeast(0)
    }
}

class DisplayPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): DisplaySettings = DisplaySettings(
        textZoomPercent = DisplaySettings.clampTextZoom(
            prefs.getInt(KEY_TEXT_ZOOM, WebViewPool.DEFAULT_TEXT_ZOOM_PERCENT)
        ),
        maxActiveWebViews = DisplaySettings.clampKeepAlive(
            prefs.getInt(KEY_MAX_ACTIVE, WebViewPool.MAX_ACTIVE_WEBVIEWS)
        ),
        appLanguage = AppLanguage.fromCode(prefs.getString(KEY_LANGUAGE, AppLanguage.ENGLISH.code)),
        dynamicColorEnabled = prefs.getBoolean(KEY_DYNAMIC_COLOR, true),
        privacyHideRecentsEnabled = prefs.getBoolean(KEY_HIDE_RECENTS, false),
        privacyScreenLockEnabled = prefs.getBoolean(KEY_SCREEN_LOCK, false)
    )

    fun setTextZoomPercent(percent: Int) {
        prefs.edit().putInt(KEY_TEXT_ZOOM, DisplaySettings.clampTextZoom(percent)).apply()
    }

    fun setMaxActiveWebViews(count: Int) {
        prefs.edit().putInt(KEY_MAX_ACTIVE, DisplaySettings.clampKeepAlive(count)).apply()
    }

    fun setAppLanguage(language: AppLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.code).apply()
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
    }

    fun setPrivacyHideRecentsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_RECENTS, enabled).apply()
    }

    fun setPrivacyScreenLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SCREEN_LOCK, enabled).apply()
    }

    companion object {
        const val FILE_NAME = "display_prefs"
        const val KEY_TEXT_ZOOM = "web_text_zoom_percent"
        const val KEY_MAX_ACTIVE = "max_active_webviews"
        const val KEY_LANGUAGE = "app_language"
        const val KEY_DYNAMIC_COLOR = "dynamic_color_enabled"
        const val KEY_HIDE_RECENTS = "privacy_hide_recents"
        const val KEY_SCREEN_LOCK = "privacy_screen_lock"
    }
}
