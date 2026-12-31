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
        // r390: the r176 guard is no longer a branch inside the luminance check. A page whose background is an
        // image is now one of the ways a page is unproven, and the outcome it has to produce is the same one: ours
        // comes off the page, and the WebView's own darkening takes it instead of the filter.
        val script = ForcedDarkPages.applyScript()
        val guardIndex = script.indexOf("if (measured.image)")
        assertTrue("the image guard is missing", guardIndex > 0)
        val guardBody = script.substring(guardIndex, script.indexOf("var luminance", guardIndex))
        assertTrue(
            "a page with an image background must have the class removed, not merely skipped",
            guardBody.contains("classList.remove")
        )
        assertFalse(guardBody.contains("classList.add"))
        assertTrue(
            "and it must be reported unproven, which is what switches the second mechanism on",
            guardBody.contains(ForcedDarkPages.VERDICT_UNPROVEN)
        )
    }

    @Test
    fun theStylesheetAndTeardownAreUnchangedByTheGuard() {
        assertTrue(ForcedDarkPages.stylesheet().contains("invert(1) hue-rotate(180deg)"))
        assertTrue(ForcedDarkPages.teardownScript().contains("classList.remove"))
    }

    @Test
    fun thePageIsMeasuredAgainWhenItChanges() {
        // r190: the first measurement happens on page finish. A page that paints its content after that — every SPA,
        // every lazily loaded article — was judged on an empty body and never looked at again.
        val script = ForcedDarkPages.applyScript()
        assertTrue(script.contains("MutationObserver"))
        assertTrue("the observer must be debounced", script.contains("setTimeout"))
        assertTrue("one observer per document", script.contains("__multiAiDarkObserver"))
    }

    @Test
    fun turningDarkModeOffStopsTheObserver() {
        // An observer left running after the filter is gone keeps measuring a page nobody asked it to measure.
        val teardown = ForcedDarkPages.teardownScript()
        assertTrue(teardown.contains("disconnect()"))
        assertTrue(teardown.contains("__multiAiDarkObserver"))
    }

    @Test
    fun theImageGuardStillRunsBeforeTheLuminanceCheck() {
        // r176's rule has to survive the restructure: a page with a background image is left alone whatever its
        // colour, and the check has to come first because the colour of such a page says nothing about its look.
        val script = ForcedDarkPages.applyScript()
        val image = script.indexOf("if (measured.image)")
        val luminance = script.indexOf("var luminance")
        assertTrue(image > 0 && luminance > 0)
        assertTrue("the image guard comes first", image < luminance)
    }
}
