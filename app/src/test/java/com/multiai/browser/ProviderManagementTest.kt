package com.multiai.browser

import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.data.catalog.ProviderManageModel
import com.multiai.browser.data.catalog.ProviderManagement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r273: the manage screen's rules.
 *
 * Two things here can hurt a phone and neither is visible in a screenshot: switching off the last service, and a
 * reorder that quietly drops the rows a filter was hiding. Both are pure functions, so both are asserted.
 *
 * The other property is the one he asked for by name: a switched-off service keeps its row. That is asserted on
 * the model itself, because "the list still has it" is a fact about [ProviderManageModel], not about a card.
 */
class ProviderManagementTest {

    private fun entry(id: String, group: String = "Chat") = ProviderEntry(
        id = id,
        label = id.replaceFirstChar { it.uppercase() },
        url = "https://$id.example",
        freshUrl = "https://$id.example",
        group = group,
        strictQuota = false,
        profileId = "generic",
        accent = null
    )

    private val catalog = listOf(entry("a"), entry("b"), entry("c"), entry("d"))
    private val ids = catalog.map { it.id }

    @Test
    fun anEmptyOrderIsTheCatalogueOrder() {
        assertEquals(ids, ProviderManagement.ordered(catalog, emptyList()).map { it.id })
        assertEquals(ids, ProviderManagement.orderedIds(emptyList(), ids))
    }

    @Test
    fun aStoredOrderMovesItsIdsFirstAndNeverDropsOne() {
        val ordered = ProviderManagement.ordered(catalog, listOf("c", "gone", "a")).map { it.id }
        assertEquals(listOf("c", "a", "b", "d"), ordered)
        assertEquals("every id survives an order with an id this build does not have", ids.toSet(), ordered.toSet())
    }

    @Test
    fun anEmptyEnabledSetMeansEveryEntry() {
        for (id in ids) assertTrue(ProviderManagement.isEnabled(emptySet(), id))
        assertFalse(ProviderManagement.isEnabled(setOf("a", "b"), "c"))
    }

    @Test
    fun theLastEnabledServiceCannotBeSwitchedOff() {
        assertEquals(1, ProviderManagement.enabledIdsFor(setOf("a"), ids).size)
        assertFalse(ProviderManagement.canDisable(setOf("a"), ids, "a"))
        assertTrue(ProviderManagement.canDisable(setOf("a", "b"), ids, "a"))
        assertNull(
            "switching off the only enabled service must be refused",
            ProviderManagement.withEnabled(setOf("a"), ids, "a", on = false)
        )
    }

    @Test
    fun switchingOffWritesTheRestAndSwitchingEverythingOnGoesBackToEmpty() {
        val twoOff = ProviderManagement.withEnabled(emptySet(), ids, "b", on = false)
        assertEquals(setOf("a", "c", "d"), twoOff)
        assertEquals(setOf("a", "d"), ProviderManagement.withEnabled(twoOff!!, ids, "c", on = false))
        assertEquals(
            "a set that covers the catalogue is stored as empty",
            emptySet<String>(),
            ProviderManagement.withEnabled(setOf("a", "c", "d"), ids, "b", on = true)
        )
        assertNull(
            "an id this build does not have is not written into the file",
            ProviderManagement.withEnabled(emptySet(), ids, "gone", on = false)
        )
    }

    @Test
    fun aMoveNeverDropsTheIdsAFilterHid() {
        val moved = ProviderManagement.withMove(emptyList(), ids, "d", delta = -1)
        assertEquals(listOf("a", "b", "d", "c"), moved)
        assertEquals("a move stores the full order", ids.toSet(), moved.toSet())

        val movedTwice = ProviderManagement.withMove(moved, ids, "d", delta = -1)
        assertEquals(listOf("a", "d", "b", "c"), movedTwice)
    }

    @Test
    fun aMoveOffEitherEndChangesNothing() {
        assertEquals(emptyList<String>(), ProviderManagement.withMove(emptyList(), ids, "a", delta = -1))
        assertEquals(emptyList<String>(), ProviderManagement.withMove(emptyList(), ids, "d", delta = 1))
        assertEquals(emptyList<String>(), ProviderManagement.withMove(emptyList(), ids, "gone", delta = 1))
    }

    @Test
    fun aSwitchedOffServiceKeepsItsRow() {
        val model = ProviderManageModel(
            providers = catalog,
            enabledIds = setOf("a", "c"),
            serviceOrder = emptyList(),
            favourites = emptySet()
        )
        assertEquals("the manage screen lists everything", 4, model.totalCount)
        assertEquals(2, model.enabledCount)
        assertEquals(2, model.disabledCount)
        assertTrue("a switched-off service is still in the list", model.providers.any { it.id == "b" })
        assertEquals(
            "the drawer lists only what is on",
            listOf("a", "c"),
            model.drawerProviders().map { it.id }
        )
    }

    @Test
    fun anEnabledSetWithIdsThisBuildLostStillCountsWhatIsHere() {
        val model = ProviderManageModel(
            providers = catalog,
            enabledIds = setOf("a", "gone"),
            serviceOrder = emptyList(),
            favourites = emptySet()
        )
        assertEquals(1, model.enabledCount)
        assertEquals(3, model.disabledCount)
    }
}
