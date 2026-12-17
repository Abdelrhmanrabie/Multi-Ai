package com.multiai.browser.data.settings

import android.content.Context
import com.multiai.browser.webview.DarkSiteOverrides

/**
 * Where the "leave this site light" list lives: one string set in the app's preferences.
 *
 * A set, not a table: the list is small, it is read on every page finish, and a preference read is cheaper than
 * a database query for something the user changes once in a while. The file name and key are constants so a
 * future migration has one place to look.
 */
class DarkSitePreferences(context: Context) : DarkSiteOverrides.Storage {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override fun read(): Set<String> = prefs.getStringSet(KEY_HOSTS, emptySet()).orEmpty().toSet()

    override fun write(hosts: Set<String>) {
        // A copy: the set returned by getStringSet must not be mutated, and SharedPreferences keeps the
        // reference it was given.
        prefs.edit().putStringSet(KEY_HOSTS, hosts.toSet()).apply()
    }

    companion object {
        const val FILE_NAME = "dark_site_overrides"
        const val KEY_HOSTS = "hosts"
    }
}
