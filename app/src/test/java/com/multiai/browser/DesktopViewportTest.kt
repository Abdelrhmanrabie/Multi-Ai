package com.multiai.browser

import com.multiai.browser.webview.DesktopViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r394: desktop mode has to force the layout, not only the agent string.
 *
 * The parts that can be tested without a device: the script the WebView will run, the probe that reads the page's
 * own layout width back, and the rule that turns that answer into a sentence. What a real page does with the
 * override is a device question and is not claimed here.
 */
class DesktopViewportTest {

    @Test
    fun theOverrideSetsAViewportBeforeThePageMeasures() {
        val script = DesktopViewport.script()
        assertTrue(script.contains("meta[name=\"viewport\"]"))
        assertTrue(script.contains("'width=' + W"))
        assertTrue("the width is the constant, not a number typed into the script", script.contains("var W = 1280;"))
        assertTrue("it keeps the viewport set across a route change", script.contains("MutationObserver"))
        assertTrue("and it cannot install itself twice", script.contains("if (window.__multiaiDesktopViewport) { return; }"))
    }

    @Test
    fun theProbeAsksThePageItsOwnWidth() {
        val probe = DesktopViewport.probeScript()
        assertTrue(probe.contains("window.innerWidth"))
        assertTrue("the probe reports whether the override ran", probe.contains("forced:"))
    }

    @Test
    fun aDesktopWidthIsReportedAsDesktop() {
        val verdict = DesktopViewport.verdictFrom("{\"forced\":true,\"width\":1280,\"meta\":\"width=1280\"}")
        assertEquals(DesktopViewport.Verdict.Desktop(1280), verdict)
        assertNull("a desktop page needs no caveat", DesktopViewport.honestNote(verdict))
    }

    @Test
    fun aPhoneWidthIsNotCalledDesktopEvenWhenTheOverrideRan() {
        val verdict = DesktopViewport.verdictFrom("{\"forced\":true,\"width\":412,\"meta\":\"width=1280\"}")
        assertEquals(DesktopViewport.Verdict.StillMobile(412, overrideRan = true), verdict)
        val note = DesktopViewport.honestNote(verdict)
        assertNotNull(note)
        assertTrue("the sentence has to say it still looks mobile", note!!.contains("still looks mobile"))
    }

    @Test
    fun aPageThatNeverGotTheOverrideSaysSoDifferently() {
        val verdict = DesktopViewport.verdictFrom("{\"forced\":false,\"width\":360,\"meta\":\"width=device-width\"}")
        assertEquals(DesktopViewport.Verdict.StillMobile(360, overrideRan = false), verdict)
        val note = DesktopViewport.honestNote(verdict)
        assertNotNull(note)
        assertTrue(note!!.contains("could not be given a desktop layout"))
    }

    @Test
    fun anAnswerThatCannotBeReadIsNotAGuess() {
        assertEquals(DesktopViewport.Verdict.Unknown("the page gave no answer"), DesktopViewport.verdictFrom(null))
        assertEquals(DesktopViewport.Verdict.Unknown("the page gave no answer"), DesktopViewport.verdictFrom("  "))
        assertTrue(DesktopViewport.verdictFrom("{\"forced\":true}") is DesktopViewport.Verdict.Unknown)
        assertTrue(DesktopViewport.verdictFrom("not json") is DesktopViewport.Verdict.Unknown)
        assertNotNull(DesktopViewport.honestNote(DesktopViewport.Verdict.Unknown("x")))
    }

    @Test
    fun theThresholdSitsBetweenAPhoneAndADesktopWindow() {
        assertTrue("a desktop layout is wider than the threshold", DesktopViewport.WIDTH > DesktopViewport.DESKTOP_MIN_WIDTH)
        assertTrue("a phone layout is narrower than it", DesktopViewport.DESKTOP_MIN_WIDTH > 500)
    }
}
