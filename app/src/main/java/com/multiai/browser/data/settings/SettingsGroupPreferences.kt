package com.multiai.browser.data.settings

import android.content.Context

/**
 * r265: which settings groups are open, in their own preferences file.
 *
 * The same shape as [ProviderPreferences]: a short list of ids in a file of its own, so a group's open
 * state cannot ride on the settings snapshot (which is written on every tab change and carries a backup
 * copy) and cannot be lost with it either.
 *
 * Ids, never indices and never titles: an index would open the wrong group the first time the order
 * changes, and a title would stop matching the first time a word is edited.
 *
 * Nothing here writes a default. An empty file means every group is collapsed, which is the list of
 * headings the round was asked for.
 */
class SettingsGroupPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** The stored ids, already filtered to groups this build still has. */
    fun expanded(): Set<String> =
        SettingsGroupCodec.decode(prefs.getString(KEY_EXPANDED, null))
            .mapNotNull { SettingsGroupId.fromStorageId(it)?.storageId }
            .toSet()

    /** r275: the restore path. Ids this build does not know are dropped, the same rule [expanded] applies. */
    fun restore(ids: Set<String>) {
        val known = ids.mapNotNull { SettingsGroupId.fromStorageId(it)?.storageId }.toSet()
        prefs.edit().putString(KEY_EXPANDED, SettingsGroupCodec.encode(known)).apply()
    }

    fun setExpanded(group: SettingsGroupId, isExpanded: Boolean) {
        val current = expanded()
        val next = if (isExpanded) current + group.storageId else current - group.storageId
        if (next == current) return
        prefs.edit().putString(KEY_EXPANDED, SettingsGroupCodec.encode(next)).apply()
    }

    companion object {
        const val FILE_NAME = "settings_groups"
        const val KEY_EXPANDED = "expanded_groups"
    }
}

/** The stored form: ids in a comma-separated string. Pure, so the rules are unit-tested. */
object SettingsGroupCodec {

    fun decode(raw: String?): List<String> =
        raw.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun encode(ids: Collection<String>): String =
        ids.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",")
}
