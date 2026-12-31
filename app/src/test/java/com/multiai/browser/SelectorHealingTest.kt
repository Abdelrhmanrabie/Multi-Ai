package com.multiai.browser

import com.multiai.browser.data.settings.HealedSelectorCodec
import com.multiai.browser.scraper.HealedSelector
import com.multiai.browser.scraper.SelectorHealing
import com.multiai.browser.scraper.SelectorTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r277: tiered selector healing.
 *
 * The failure this guards against is a heal that is worse than the thing it replaced: a selector so general that it
 * matches half the page, or one tied to a child index that is different on the next render. Those are cheap to
 * reject and expensive to discover on a phone, so the rules are pure and asserted here.
 */
class SelectorHealingTest {

    @Test
    fun theHealedSelectorIsACandidateAboveTheProfileNotInsteadOfIt() {
        assertEquals(
            listOf(SelectorTier.PROFILE, SelectorTier.STRUCTURAL),
            SelectorHealing.tiers(hasHealedSelector = false)
        )
        assertEquals(
            listOf(SelectorTier.HEALED, SelectorTier.PROFILE, SelectorTier.STRUCTURAL),
            SelectorHealing.tiers(hasHealedSelector = true)
        )
    }

    @Test
    fun aSelectorThatMatchesEverythingIsNotAHeal() {
        for (candidate in listOf(
            null,
            "",
            "   ",
            "*",
            "div",
            "main",
            "body",
            "article",
            "div > span",
            "div.turn, article.turn",
            "div.turn:nth-child(2)",
            "li.turn:nth-of-type(3)",
            "a".repeat(200) + ".turn"
        )) {
            assertFalse("accepted a selector that is not a description: $candidate", SelectorHealing.acceptable(candidate))
        }
    }

    @Test
    fun aSelectorWithAHookIsAccepted() {
        for (candidate in listOf(
            "div.message-row",
            "article[data-testid^=\"conversation-turn-\"]",
            "[data-message-author-role=\"assistant\"]",
            "main div.turn"
        )) {
            assertTrue("refused a usable selector: $candidate", SelectorHealing.acceptable(candidate))
        }
    }

    @Test
    fun onlyTheStructuralTierHealsAndOnlyWithAConversation() {
        assertFalse(SelectorHealing.shouldHeal(SelectorTier.PROFILE, 12))
        assertFalse(SelectorHealing.shouldHeal(SelectorTier.HEALED, 12))
        assertFalse(
            "one stray node is not a conversation",
            SelectorHealing.shouldHeal(SelectorTier.STRUCTURAL, SelectorHealing.MIN_TURNS_TO_HEAL - 1)
        )
        assertTrue(SelectorHealing.shouldHeal(SelectorTier.STRUCTURAL, SelectorHealing.MIN_TURNS_TO_HEAL))
    }

    @Test
    fun theRecordCarriesWhatItWasLearnedFrom() {
        val record = SelectorHealing.record("claude", "  div.message-row  ", turns = 4, nowMs = 1_000L)
        assertEquals("claude", record?.providerId)
        assertEquals("div.message-row", record?.selector)
        assertEquals(4, record?.turnsSeen)
        assertEquals(1_000L, record?.savedAtEpochMs)
        assertNull("a blank provider is not a provider", SelectorHealing.record("", "div.turn", 4, 0L))
        assertNull("an unusable proposal is not stored", SelectorHealing.record("claude", "div", 4, 0L))
        assertNull("too few turns is not stored", SelectorHealing.record("claude", "div.turn", 1, 0L))
    }

    @Test
    fun theStoredFileSurvivesAnEditAndDropsWhatItCannotRead() {
        val records = mapOf(
            "claude" to HealedSelector("claude", "div.message-row", 1_000L, 4),
            "gemini" to HealedSelector("gemini", "article.turn", 2_000L, 6)
        )
        assertEquals(records, HealedSelectorCodec.decode(HealedSelectorCodec.encode(records)))
        assertEquals(emptyMap<String, HealedSelector>(), HealedSelectorCodec.decode(null))
        assertEquals(emptyMap<String, HealedSelector>(), HealedSelectorCodec.decode("not json"))
        // A hand-edited file: one good entry, one with no selector, one that is not an object.
        val edited = """{"claude":{"selector":"div.turn","savedAt":5,"turns":3},"empty":{"selector":" "},"bad":7}"""
        assertEquals(setOf("claude"), HealedSelectorCodec.decode(edited).keys)
    }
}
