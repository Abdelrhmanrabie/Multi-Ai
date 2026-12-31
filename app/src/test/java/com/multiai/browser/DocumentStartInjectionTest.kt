package com.multiai.browser

import com.multiai.browser.webview.DocumentStartInjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r257: the seam the document-start mechanism hangs on.
 *
 * The Android half (`WebViewCompat.addDocumentStartJavaScript`, `WebViewFeature.isFeatureSupported`,
 * `ScriptHandler.remove`) cannot run in a JVM test, so the mechanism is split: [DocumentStartInjection.decide]
 * answers "is the switch on, does this WebView support it, and for which origins" as a pure function of its
 * arguments, and the Android half only executes that answer. These tests cover the decision, the origin
 * rules and the two scripts.
 *
 * The device half is a row in the report, not a claim here.
 */
class DocumentStartInjectionTest {

    private val chatgptHosts = listOf("chatgpt.com")

    @Test
    fun theSwitchOffWinsOverEverything() {
        // Off means off: no install, and no "your WebView is too old" line either, because the feature is not
        // in use. A build he installs must never run this on every page load unconditionally.
        assertEquals(
            DocumentStartInjection.Decision.SwitchOff,
            DocumentStartInjection.decide(switchOn = false, featureSupported = true, hosts = chatgptHosts)
        )
        assertEquals(
            DocumentStartInjection.Decision.SwitchOff,
            DocumentStartInjection.decide(switchOn = false, featureSupported = false, hosts = chatgptHosts)
        )
    }

    @Test
    fun aSupportedWebViewInstallsForTheTabsOwnOrigins() {
        val decision = DocumentStartInjection.decide(
            switchOn = true,
            featureSupported = true,
            hosts = listOf("chatgpt.com", "chat.openai.com")
        )
        assertTrue(decision is DocumentStartInjection.Decision.Install)
        assertEquals(
            setOf("https://chatgpt.com", "https://chat.openai.com"),
            (decision as DocumentStartInjection.Decision.Install).origins
        )
    }

    @Test
    fun anOldWebViewIsReportedNotCrashed() {
        val decision = DocumentStartInjection.decide(
            switchOn = true,
            featureSupported = false,
            hosts = chatgptHosts
        )
        assertTrue(decision is DocumentStartInjection.Decision.Unsupported)
        val reason = (decision as DocumentStartInjection.Decision.Unsupported).reason
        assertTrue("the line must name the cause: $reason", reason.contains("WebView"))
        assertTrue("the line must say what happens instead: $reason", reason.contains("waiting for the page"))
    }

    @Test
    fun aTabWithNoUsableHostInstallsNothing() {
        val decision = DocumentStartInjection.decide(
            switchOn = true,
            featureSupported = true,
            hosts = emptyList()
        )
        assertTrue(decision is DocumentStartInjection.Decision.NoOrigins)
    }

    @Test
    fun originsAreHostOnlyLowercasedAndDeduplicated() {
        val origins = DocumentStartInjection.originsFor(
            listOf("ChatGPT.com", "chatgpt.com", "https://chatgpt.com/c/123", "", "  ", "not a host")
        )
        assertEquals(setOf("https://chatgpt.com"), origins)
    }

    @Test
    fun hostsComeOutOfThePresetUrls() {
        val hosts = DocumentStartInjection.hostsOf(
            listOf("https://chatgpt.com", "https://chatgpt.com/", null, "", "not a url")
        )
        assertEquals(listOf("chatgpt.com", "chatgpt.com"), hosts)
        // Duplicates are harmless: originsFor collapses them, and a Set is what the platform takes.
        assertEquals(setOf("https://chatgpt.com"), DocumentStartInjection.originsFor(hosts))
    }

    @Test
    fun theScriptLeavesOneMarkerAndDoesNotOverwriteIt() {
        val script = DocumentStartInjection.script()
        assertTrue(script.contains(DocumentStartInjection.MARKER))
        assertTrue("the script must record how early it ran", script.contains("readyState"))
        assertTrue("a second run on the same document must not reset the record", script.contains("return;"))
        assertFalse("the script must not touch the page's own DOM", script.contains("document.body"))
    }

    @Test
    fun theProbeReadsTheMarkerTheScriptWrites() {
        val probe = DocumentStartInjection.probeScript()
        assertTrue("the probe must read the same global the script writes", probe.contains(DocumentStartInjection.MARKER))
        assertTrue(probe.contains("present"))
        assertTrue(probe.contains("readyState"))
    }

    @Test
    fun theUnsupportedLineIsSaidOnlyOncePerProcess() {
        // The first call claims the line; every later call is silent, so a device with an old WebView gets one
        // sentence rather than one per tab.
        assertTrue(DocumentStartInjection.shouldSayUnsupportedOnce())
        assertFalse(DocumentStartInjection.shouldSayUnsupportedOnce())
        assertFalse(DocumentStartInjection.shouldSayUnsupportedOnce())
    }
}
