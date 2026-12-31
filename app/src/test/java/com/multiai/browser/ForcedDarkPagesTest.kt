package com.multiai.browser

import com.multiai.browser.webview.ForcedDarkPages
import com.multiai.browser.webview.WebViewPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The forced-dark layer is a stylesheet injected into someone else's page, so the ways it goes wrong are
 * specific: it double-darkens a site that was already dark, it turns every photo into a negative, it loses to
 * the page's own CSS, or it half-applies and leaves a broken script behind.
 */
class ForcedDarkPagesTest {

    @Test
    fun thePicturesAreInvertedBackOrEveryPhotoIsANegative() {
        val css = ForcedDarkPages.stylesheet()
        for (tag in listOf("img", "video", "canvas", "svg", "iframe", "picture")) {
            assertTrue("$tag is not re-inverted: $css", css.contains("html.${ForcedDarkPages.CLASS} $tag"))
        }
        // The page itself is inverted once…
        assertTrue(css.contains("html.${ForcedDarkPages.CLASS} { background-color: #121212 !important; filter: invert(1) hue-rotate(180deg) !important; }"))
        // …and every rule has to beat the site's own stylesheet, which is more specific than anything a
        // bookmarklet can be without !important.
        val rules = css.lines().filter { it.contains("{") && it.contains("}") }
        assertTrue(rules.isNotEmpty())
        assertTrue(rules.all { it.contains("!important") })
    }

    @Test
    fun aPageThatIsAlreadyDarkIsLeftAlone() {
        val script = ForcedDarkPages.applyScript()
        // The decision is made from the measured background, not from the site's markup.
        assertTrue(script.contains("getComputedStyle"))
        assertTrue(script.contains("luminance < ${ForcedDarkPages.DARK_LUMINANCE_THRESHOLD}"))
        // …and when it is dark, ours comes off: a dark page inverted is a white page.
        assertTrue(script.contains("classList.remove('${ForcedDarkPages.CLASS}')"))
        // White is 1.0 and #121212 is about 0.07, so the threshold has to sit between a real dark theme and a
        // light one, not at either end.
        assertTrue(ForcedDarkPages.DARK_LUMINANCE_THRESHOLD in 0.2..0.6)
    }

    /**
     * r390: the white screen.
     *
     * The script used to start its luminance at 1.0, so a page whose html and body are both transparent - which is
     * what every single-page app looks like from the outside - was judged white and inverted. Inverting a page
     * that is actually dark is a white screen, which is the Duck.ai report. The rule now: no measurement, no
     * inversion.
     */
    @Test
    fun aPageWhoseBackgroundCannotBeReadIsNotInverted() {
        val script = ForcedDarkPages.applyScript()
        assertFalse(
            "the old script assumed white when it could not read a background",
            script.contains("var luminance = 1.0")
        )
        assertTrue(
            "an unmeasurable page is reported as unproven rather than inverted",
            script.contains(ForcedDarkPages.VERDICT_UNPROVEN)
        )
        assertTrue(
            "and the verdict reaches Kotlin, which is where the second mechanism is switched on",
            script.contains(ForcedDarkPages.BRIDGE_NAME)
        )
    }

    @Test
    fun theBackgroundIsLookedForBeyondHtmlAndBody() {
        val script = ForcedDarkPages.applyScript()
        // A wrapper-painted page is the case that produced the white screen: the sample has to walk the page.
        assertTrue(script.contains("body *"))
        assertTrue(script.contains(ForcedDarkPages.SAMPLE_LIMIT.toString()))
        // A page that declares a background image is still left alone, and now says why.
        assertTrue(script.contains("the background is an image"))
    }

    @Test
    fun runningItTwiceDoesNotStackTwoFilters() {
        val script = ForcedDarkPages.applyScript()
        assertTrue(script.contains("if (!root.classList.contains('${ForcedDarkPages.CLASS}'))"))
        // The stylesheet is created once, by id — three injection paths end here (page finish, history
        // change, tab restore) and a second <style> would double every rule.
        assertTrue(script.contains("!document.getElementById('${ForcedDarkPages.STYLE_ID}')"))
    }

    @Test
    fun theClassTheScriptAddsIsTheOneTheStylesheetStyles() {
        // The two halves are written as separate strings, so the name is the only thing tying them together.
        assertTrue(ForcedDarkPages.stylesheet().contains(".${ForcedDarkPages.CLASS}"))
        assertTrue(ForcedDarkPages.applyScript().contains("'${ForcedDarkPages.CLASS}'"))
        assertTrue(ForcedDarkPages.teardownScript().contains("'${ForcedDarkPages.CLASS}'"))
        assertTrue(ForcedDarkPages.teardownScript().contains("'${ForcedDarkPages.STYLE_ID}'"))
    }

    @Test
    fun turningDarkModeOffTakesBothHalvesAway() {
        val off = WebViewPool.buildDarkModeInjectionScript(false)
        assertTrue(off.contains(ForcedDarkPages.CLASS))
        assertTrue(off.contains(ForcedDarkPages.STYLE_ID))
        // Nothing in the off script may add the class back.
        assertFalse(off.contains("classList.add('${ForcedDarkPages.CLASS}')"))
        assertFalse(off.contains("appendChild"))
    }

    @Test
    fun turningDarkModeOnKeepsWhatAlreadyWorkedAndAddsTheFilter() {
        val on = WebViewPool.buildDarkModeInjectionScript(true)
        // r-previous behaviour: the sites that read these still get them.
        assertTrue(on.contains("root.classList.add('dark')"))
        assertTrue(on.contains("color-scheme: dark !important"))
        // and the new layer is there too.
        assertTrue(on.contains(ForcedDarkPages.CLASS))
        assertTrue(on.contains(ForcedDarkPages.STYLE_ID))
    }

    @Test
    fun theStylesheetSurvivesBeingTurnedIntoAJavaScriptString() {
        // The CSS is embedded in JS. A raw newline or an unescaped quote would break the whole script, and the
        // page would simply stay light with a syntax error in the console.
        val literal = ForcedDarkPages.jsString(ForcedDarkPages.stylesheet())
        assertTrue(literal.startsWith("\"") && literal.endsWith("\""))
        assertFalse(literal.drop(1).dropLast(1).contains("\n"))
        assertEquals("\"a\\\"b\"", ForcedDarkPages.jsString("a\"b"))
        assertEquals("\"a\\nb\"", ForcedDarkPages.jsString("a\nb"))
        assertEquals("\"a\\\\b\"", ForcedDarkPages.jsString("a\\b"))
    }
}
