package com.multiai.browser

import com.multiai.browser.data.settings.DisplaySettings
import com.multiai.browser.webview.WebViewPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r274: the two display settings.
 *
 * They are two integers written to a file and applied to a WebView, which is the kind of thing that is wrong
 * silently: a size outside the range draws a page nobody can read, and a keep-alive of zero is a pool that cannot
 * hold a page. The clamping and the chip mapping are pure, so both are asserted here.
 */
class DisplaySettingsTest {

    @Test
    fun theDefaultsAreInsideBothRanges() {
        val defaults = DisplaySettings()
        assertEquals(100, defaults.textZoomPercent)
        assertEquals(WebViewPool.MAX_ACTIVE_WEBVIEWS, defaults.maxActiveWebViews)
        assertEquals(defaults.textZoomPercent, DisplaySettings.clampTextZoom(defaults.textZoomPercent))
        assertEquals(
            defaults.maxActiveWebViews,
            DisplaySettings.clampKeepAlive(defaults.maxActiveWebViews)
        )
    }

    @Test
    fun aSizeOutsideTheRangeIsClampedNotStored() {
        assertEquals(WebViewPool.MIN_TEXT_ZOOM_PERCENT, DisplaySettings.clampTextZoom(1))
        assertEquals(WebViewPool.MAX_TEXT_ZOOM_PERCENT, DisplaySettings.clampTextZoom(9_000))
        assertEquals(100, DisplaySettings.clampTextZoom(100))
    }

    @Test
    fun thePoolCanNeverBeCappedAtZero() {
        assertEquals(WebViewPool.MIN_ACTIVE_WEBVIEWS, DisplaySettings.clampKeepAlive(0))
        assertEquals(WebViewPool.MIN_ACTIVE_WEBVIEWS, DisplaySettings.clampKeepAlive(-3))
        assertEquals(WebViewPool.MAX_ACTIVE_WEBVIEWS_LIMIT, DisplaySettings.clampKeepAlive(99))
    }

    @Test
    fun everyChoiceTheScreenOffersIsInRange() {
        for (choice in DisplaySettings.TEXT_ZOOM_CHOICES) {
            assertEquals(choice, DisplaySettings.clampTextZoom(choice))
        }
        for (choice in DisplaySettings.KEEP_ALIVE_CHOICES) {
            assertEquals(choice, DisplaySettings.clampKeepAlive(choice))
        }
        assertTrue(
            "the default size must be one of the chips, or the row opens on the wrong one",
            DisplaySettings.TEXT_ZOOM_CHOICES.contains(DisplaySettings().textZoomPercent)
        )
        assertTrue(
            "the default cap must be one of the chips",
            DisplaySettings.KEEP_ALIVE_CHOICES.contains(DisplaySettings().maxActiveWebViews)
        )
    }

    @Test
    fun aStoredValueThatIsNotAChoiceMarksTheNearestOne() {
        assertEquals(
            DisplaySettings.TEXT_ZOOM_CHOICES.indexOf(115),
            DisplaySettings.textZoomIndex(113)
        )
        assertEquals("a value below the first choice marks the first", 0, DisplaySettings.textZoomIndex(10))
        assertEquals(
            "a value above the last choice marks the last",
            DisplaySettings.TEXT_ZOOM_CHOICES.lastIndex,
            DisplaySettings.textZoomIndex(500)
        )
        assertEquals(
            DisplaySettings.KEEP_ALIVE_CHOICES.indexOf(4),
            DisplaySettings.keepAliveIndex(4)
        )
    }
}
