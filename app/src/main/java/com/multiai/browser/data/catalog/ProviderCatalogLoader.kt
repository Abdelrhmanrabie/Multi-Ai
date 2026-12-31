package com.multiai.browser.data.catalog

import org.json.JSONArray
import org.json.JSONObject

/**
 * Parsing and ordering for the provider catalog (r259).
 *
 * Kept apart from [ProviderCatalog] so the rules are pure: a JSON string in, shelves out. The repository that
 * reads the bundled asset is three lines of file I/O and does not need to be in a test.
 */
object ProviderCatalogLoader {

    /** How many entries the recent shelf holds. Five is what a thumb can reach without scrolling a shelf. */
    const val RECENT_CAP = 5

    fun parse(json: String): ProviderCatalog {
        val root = JSONObject(json)
        val version = root.optInt("version", 1)

        val declaredOrder = mutableListOf<String>()
        root.optJSONArray("groupOrder")?.let { array ->
            for (i in 0 until array.length()) {
                val name = array.optString(i).trim()
                if (name.isNotEmpty()) declaredOrder.add(name)
            }
        }

        val entriesArray = root.optJSONArray("entries")
            ?: throw IllegalArgumentException("provider_catalog.json must define an 'entries' array")
        val entries = buildList {
            for (i in 0 until entriesArray.length()) {
                val item = entriesArray.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                val label = item.optString("label").trim()
                val url = item.optString("url").trim()
                if (id.isEmpty() || label.isEmpty() || url.isEmpty()) continue
                add(
                    ProviderEntry(
                        id = id,
                        label = label,
                        url = url,
                        freshUrl = item.optString("freshUrl").trim().ifEmpty { url },
                        group = item.optString("group").trim().ifEmpty { DEFAULT_GROUP },
                        strictQuota = item.optBoolean("strictQuota", false),
                        profileId = item.optString("profileId").trim().ifEmpty { ProviderCatalog.GENERIC_PROFILE_ID },
                        accent = item.optString("accent").trim().takeIf { it.startsWith("#") && it.length == 7 },
                        iconKey = item.optString("iconKey").trim()
                            .ifEmpty { ProviderEntry.ICON_DEFAULT },
                        pricing = item.optString("pricing").trim()
                            .ifEmpty { ProviderEntry.UNKNOWN },
                        privacy = item.optString("privacy").trim()
                            .ifEmpty { ProviderEntry.UNKNOWN },
                        loginRequired = item.optBoolean("loginRequired", false),
                        bestFor = item.optJSONArray("bestFor").toStringList()
                    )
                )
            }
        }
        if (entries.isEmpty()) throw IllegalArgumentException("provider_catalog.json has no usable entries")

        val used = entries.map { it.group }.distinct()
        // Declared order first, then any group the file added but did not declare, alphabetically, so a later
        // edit that forgets the groupOrder line still shows its providers instead of dropping them.
        val ordered = declaredOrder.filter { it in used } + used.filter { it !in declaredOrder }.sorted()
        return ProviderCatalog(version = version, groupOrder = ordered, entries = entries)
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val value = optString(i).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }

    /**
     * The drawer's content.
     *
     * [favourites] and [recent] are shelves, never sorts of the body. When [manualOrder] is non-empty the user
     * has said what order they want, so the body becomes one flat list in that order and the group headers go
     * away: a manual order inside group headers would be a third rule nobody asked for.
     */
    fun arrange(
        catalog: ProviderCatalog,
        favourites: Set<String> = emptySet(),
        recent: List<String> = emptyList(),
        manualOrder: List<String> = emptyList(),
        query: String = ""
    ): ProviderShelves {
        val needle = query.trim().lowercase()
        val visible = if (needle.isEmpty()) {
            catalog.entries
        } else {
            catalog.entries.filter {
                it.label.lowercase().contains(needle) || it.id.lowercase().contains(needle)
            }
        }

        val favouriteEntries = visible.filter { it.id in favourites }
        val favouriteIds = favouriteEntries.map { it.id }.toSet()

        val recentEntries = recent
            .distinct()
            .filter { it !in favouriteIds }
            .mapNotNull { id -> visible.firstOrNull { it.id == id } }
            .take(RECENT_CAP)
        val recentIds = recentEntries.map { it.id }.toSet()

        val body = visible.filter { it.id !in favouriteIds && it.id !in recentIds }

        val groups = if (manualOrder.isNotEmpty()) {
            val index = manualOrder.withIndex().associate { it.value to it.index }
            listOf(
                ProviderGroup(
                    title = "",
                    entries = body.sortedWith(
                        compareBy<ProviderEntry> { index[it.id] ?: Int.MAX_VALUE }
                            .thenBy { it.label.lowercase() }
                    )
                )
            )
        } else {
            catalog.groupOrder.mapNotNull { group ->
                val inGroup = body.filter { it.group == group }.sortedBy { it.label.lowercase() }
                if (inGroup.isEmpty()) null else ProviderGroup(group, inGroup)
            }
        }

        return ProviderShelves(favourites = favouriteEntries, recent = recentEntries, groups = groups)
    }

    private const val DEFAULT_GROUP = "Other"
}
