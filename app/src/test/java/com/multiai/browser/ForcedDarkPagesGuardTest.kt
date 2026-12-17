package com.multiai.browser

import com.multiai.browser.webview.ForcedDarkPages
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r176: a page whose background is an image is left alone.
 *
 * The decision itself is JavaScript running in the page, so it cannot be executed here. What can be pinned is
 * that the generated script actually carries the guard, and that it removes the class rather than leaving a
 * previously darkened page stuck dark once its background image appears.
 */
class ForcedDarkPagesGuardTest {

    @Test
    fun theScriptMeasuresTheBackgroundImage() {
        val script = ForcedDarkPages.applyScript()
        assertTrue(script.contains("backgroundImage"))
    }

    @Test
    fun anImageBackgroundRemovesTheClassInsteadOfLeavingItOn() {
        val script = ForcedDarkPages.applyScript()
        val guardIndex = script.indexOf("bgImage !== 'none'")
        assertTrue("the guard is missing", guardIndex > 0)
        val after = script.substring(guardIndex)
        val guardBody = after.substring(0, after.indexOf("luminance <"))
        assertTrue(
            "a page with an image background must have the class removed, not merely skipped",
            guardBody.contains("classList.remove")
        )
        assertFalse(guardBody.contains("classList.add"))
    }

    @Test
    fun theStylesheetAndTeardownAreUnchangedByTheGuard() {
        assertTrue(ForcedDarkPages.stylesheet().contains("invert(1) hue-rotate(180deg)"))
        assertTrue(ForcedDarkPages.teardownScript().contains("classList.remove"))
    }
}
