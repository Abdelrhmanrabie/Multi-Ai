package com.multiai.browser.data.settings

import android.content.Context

/**
 * r218: whether the app is allowed to scroll a conversation by itself while capturing it.
 *
 * A preference rather than a per-run choice: it is a way of treating the page, so it belongs next to dark mode
 * and the user-agent settings rather than in the menu that starts one capture. Default on — the feature is what
 * makes a chat that needs scrolling collectable at all, and it does nothing unless the user asks for a capture.
 */
class CapturePreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun isAutoScrollEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_SCROLL, true)

    fun setAutoScrollEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SCROLL, enabled).apply()
    }

    companion object {
        const val FILE_NAME = "capture_prefs"
        const val KEY_AUTO_SCROLL = "auto_scroll_enabled"
    }
}
