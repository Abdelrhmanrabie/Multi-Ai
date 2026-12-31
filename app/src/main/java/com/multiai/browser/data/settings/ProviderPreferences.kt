package com.multiai.browser.data.settings

import android.content.Context

/**
 * r260: the lists the drawer's user owns. r269: theirs, not ours.
 *
 * SharedPreferences rather than the DataStore that holds the session snapshot, because these are short id lists
 * read once when the drawer opens, and the session store is written on every tab change and carries a backup
 * copy so a bad write cannot lose the tabs.
 *
 * Ids, not labels or entries: the catalog owns everything about a provider, and a stored copy of a label would
 * be a second source of truth that goes stale the first time the catalog is edited.
 *
 * **Enabled is empty by default and empty means every entry.** That is how "all 171 on" is expressed without
 * writing 171 ids into a file on first run, and it is the rule the parent chose: the drawer opens on their whole
 * catalogue, and the manage screen's job is to let him trim rather than to let him reveal. The moment he turns
 * one off, the full set is written and the file becomes explicit.
 *
 * **Order is empty by default and empty means catalog order.** Their `serviceOrder` is the user's order, not a
 * copy of the catalog: a provider they add in a later release must appear without being appended to a stored
 * list, so an id that is not in the order comes after the ordered ones, in catalog order.
 *
 * The recent shelf is gone in r269 with the rest of our drawer chrome: their drawer has no recent shelf, and a
 * stored list nothing draws is the dead switch this project keeps refusing to ship.
 */
class ProviderPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun favourites(): Set<String> =
        ProviderPreferenceCodec.decodeIds(prefs.getString(KEY_FAVOURITES, null)).toSet()

    fun setFavourite(providerId: String, isFavourite: Boolean) {
        val id = providerId.trim()
        if (id.isEmpty()) return
        val current = favourites()
        val next = if (isFavourite) current + id else current - id
        if (next == current) return
        prefs.edit().putString(KEY_FAVOURITES, ProviderPreferenceCodec.encodeIds(next)).apply()
    }

    /** r275: the restore path. One write, normalised through the same codec as the rest. */
    fun setFavourites(ids: Set<String>) {
        prefs.edit().putString(KEY_FAVOURITES, ProviderPreferenceCodec.encodeIds(ids)).apply()
    }

    /** Empty means "every entry the catalog has". See the class note. */
    fun enabledIds(): Set<String> =
        ProviderPreferenceCodec.decodeIds(prefs.getString(KEY_ENABLED, null)).toSet()

    fun setEnabledIds(ids: Set<String>) {
        prefs.edit().putString(KEY_ENABLED, ProviderPreferenceCodec.encodeIds(ids)).apply()
    }

    /** Empty means "catalog order". See the class note. */
    fun serviceOrder(): List<String> =
        ProviderPreferenceCodec.decodeIds(prefs.getString(KEY_ORDER, null))

    fun setServiceOrder(ids: List<String>) {
        prefs.edit().putString(KEY_ORDER, ProviderPreferenceCodec.encodeIds(ids)).apply()
    }

    companion object {
        const val FILE_NAME = "provider_prefs"
        const val KEY_FAVOURITES = "favourite_providers"
        const val KEY_ENABLED = "enabled_providers"
        const val KEY_ORDER = "provider_service_order"
    }
}

/** The stored form of every list here: ids in a comma-separated string. Pure, so the rules can be tested. */
object ProviderPreferenceCodec {

    fun decodeIds(raw: String?): List<String> =
        raw.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun encodeIds(ids: Collection<String>): String =
        ids.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",")
}
