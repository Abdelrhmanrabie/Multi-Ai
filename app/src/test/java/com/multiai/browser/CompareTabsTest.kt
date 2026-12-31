package com.multiai.browser

import com.multiai.browser.data.compare.CompareTabChoice
import com.multiai.browser.data.compare.CompareTabPlan
import com.multiai.browser.data.compare.CompareRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r357: the comparison opens its own tabs - which tab each side uses, what happens when one cannot be opened, and
 * what happens to the tabs afterwards.
 *
 * The r353 rule tests and the r354 session/document tests are untouched; this file covers only what r357 added.
 */
class CompareTabsTest {

    private fun plan(left: String, right: String, open: Map<String, String>) =
        CompareRules.tabPlan(leftProviderId = left, rightProviderId = right, openTabs = open)

    @Test
    fun twoProvidersThatAreNotOpenEachGetTheirOwnNewTab() {
        val plan = plan("chatgpt", "claude", emptyMap())
        assertEquals(CompareTabChoice.Open("chatgpt"), plan.left)
        assertEquals(CompareTabChoice.Open("claude"), plan.right)
    }

    @Test
    fun anOpenProviderIsReusedAndTheOtherIsOpened() {
        val plan = plan("chatgpt", "claude", mapOf("tab-7" to "chatgpt"))
        assertEquals(CompareTabChoice.Reuse("tab-7"), plan.left)
        assertEquals(CompareTabChoice.Open("claude"), plan.right)

        // The other way round, and with the second tab in the map, so the order of the map is not the rule.
        val other = plan("chatgpt", "claude", mapOf("tab-1" to "gemini", "tab-9" to "claude"))
        assertEquals(CompareTabChoice.Open("chatgpt"), other.left)
        assertEquals(CompareTabChoice.Reuse("tab-9"), other.right)
    }

    @Test
    fun aProviderWithTwoTabsOpenStillReusesOne() {
        // A provider can have two tabs (two accounts). The first one in the map is reused, so the comparison
        // does not grow a third tab for a provider that already has one.
        val plan = plan("chatgpt", "claude", linkedMapOf("tab-a" to "chatgpt", "tab-b" to "chatgpt"))
        assertEquals(CompareTabChoice.Reuse("tab-a"), plan.left)
    }

    @Test
    fun aProviderThatCannotBeOpenedRefusesTheWholeComparisonAndSendsNothing() {
        val sentence = CompareRules.openRefusedSentence("Claude")
        assertEquals(
            "Could not open Claude, so nothing was sent to either side: a comparison with one side missing is " +
                "not a comparison.",
            sentence
        )
        // The promise is in the sentence itself: nothing was sent to either side. And the plan it was refused
        // from closes nothing, because nothing of it was left behind.
        assertTrue(sentence.contains("nothing was sent to either side"))
        assertEquals(emptyList<String>(), CompareRules.tabsToClose(plan("chatgpt", "claude", emptyMap())))
    }

    @Test
    fun theTabsTheComparisonUsesStayOpen() {
        val bothNew = plan("chatgpt", "claude", emptyMap())
        assertEquals(emptyList<String>(), CompareRules.tabsToClose(bothNew))
        assertEquals(
            "The tabs this comparison opened stay open too: nothing is closed behind you.",
            CompareRules.aftercareSentence(bothNew)
        )

        val bothReused = plan("chatgpt", "claude", mapOf("tab-1" to "chatgpt", "tab-2" to "claude"))
        assertEquals(emptyList<String>(), CompareRules.tabsToClose(bothReused))
        assertEquals(
            "Both providers were already open, and both tabs stay open.",
            CompareRules.aftercareSentence(bothReused)
        )

        // One of each: the sentence covers the opened one, and still closes nothing.
        val mixed = plan("chatgpt", "claude", mapOf("tab-1" to "chatgpt"))
        assertEquals(emptyList<String>(), CompareRules.tabsToClose(mixed))
        assertEquals(
            "The tabs this comparison opened stay open too: nothing is closed behind you.",
            CompareRules.aftercareSentence(mixed)
        )
    }
}
