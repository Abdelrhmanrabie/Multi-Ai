package com.multiai.browser

import com.multiai.browser.data.catalog.AccentColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r268: their accent rule, pinned. The eight hexes were computed independently (Java's `String.hashCode`,
 * their formula written out by hand) before the port existed, so this test fails if the port drifts, not if
 * the two agree with each other.
 */
class AccentColorsTest {

    @Test
    fun theKnownNamesComeOutTheColourTheirRuleSays() {
        val expected = mapOf(
            "ChatGPT" to "#B1F1D6",
            "Claude" to "#5A71E2",
            "Duck AI" to "#ADF0B5",
            "Suno" to "#93BEEC",
            "Pi" to "#D7E25A",
            "v0" to "#84E467",
            "Felo" to "#E56CA8",
            "ElevenLabs" to "#EB8ECE"
        )
        for ((name, hex) in expected) {
            assertEquals("accent for $name", hex, AccentColors.hexFromName(name))
        }
    }

    @Test
    fun itIsDeterministicAndAlwaysAFullSixDigitHex() {
        val names = listOf("ChatGPT", "ChatGPT Translate", "Google", "Google Ai Studio", "", "a", "\u0639\u0628\u062f\u0627\u0644\u0631\u062d\u0645\u0646")
        for (name in names) {
            val first = AccentColors.hexFromName(name)
            assertEquals("$name is not deterministic", first, AccentColors.hexFromName(name))
            assertTrue("$name gave $first, which is not #RRGGBB", Regex("^#[0-9A-F]{6}$").matches(first))
        }
    }
}
