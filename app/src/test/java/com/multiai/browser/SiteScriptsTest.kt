package com.multiai.browser

import com.multiai.browser.data.settings.SiteScript
import com.multiai.browser.data.settings.SiteScriptCodec
import com.multiai.browser.data.settings.SiteScriptMatch
import com.multiai.browser.webview.SiteScriptInjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r350: which pages a site script runs on, and what it does when it runs.
 *
 * The match rule follows ophel's path rule (`src/utils/hidden-paths.ts`, commit cc7decd3, GPL-3.0): `*` stands
 * for any run of characters, everything else must match, and the pattern is anchored at both ends. It differs in
 * two stated ways - it matches a host rather than a path, and it is case-insensitive because hosts are - and
 * each difference is a test below rather than a sentence in a comment.
 */
class SiteScriptsTest {

    @Test
    fun anExactHostMatchesThatHostAndNothingElse() {
        assertTrue(SiteScriptMatch.matches("example.com", "https://example.com/chat/1"))
        assertFalse(
            "a subdomain is a different host, and an exact rule does not cover it",
            SiteScriptMatch.matches("example.com", "https://www.example.com/chat/1")
        )
        assertFalse(SiteScriptMatch.matches("example.com", "https://notexample.com/"))
    }

    @Test
    fun aStarDotRuleCoversTheDomainAndItsSubdomains() {
        assertTrue(SiteScriptMatch.matches("*.example.com", "https://example.com/"))
        assertTrue(SiteScriptMatch.matches("*.example.com", "https://a.example.com/"))
        assertTrue(SiteScriptMatch.matches("*.example.com", "https://a.b.example.com/x"))
        assertFalse(SiteScriptMatch.matches("*.example.com", "https://notexample.com/"))
    }

    @Test
    fun aStarInsideTheRuleMatchesAnyRunOfCharacters() {
        assertTrue(SiteScriptMatch.matches("ex*mple.com", "https://example.com/"))
        assertTrue(SiteScriptMatch.matches("chat.*.example.com", "https://chat.eu.example.com/"))
        assertFalse(SiteScriptMatch.matches("ex*mple.com", "https://example.org/"))
    }

    @Test
    fun theHostIsComparedWithoutItsPortOrPathAndWithoutCase() {
        // The rule is a host rule: a port and a path in the URL are not part of what it compares, and a host is
        // case-insensitive by DNS, so EXAMPLE.com and example.com are one site.
        assertTrue(SiteScriptMatch.matches("example.com", "https://example.com:8443/deep/path?q=1#frag"))
        assertTrue(SiteScriptMatch.matches("EXAMPLE.com", "https://Example.COM/"))
        assertFalse(
            "a pattern with a path in it matches no host, because nothing compares a path",
            SiteScriptMatch.matches("example.com/chat", "https://example.com/chat")
        )
    }

    @Test
    fun anEmptyPatternOrAnUnreadableUrlMatchesNothing() {
        assertFalse(SiteScriptMatch.matches("", "https://example.com/"))
        assertFalse(SiteScriptMatch.matches("   ", "https://example.com/"))
        assertFalse(SiteScriptMatch.matches("example.com", "not a url"))
        assertFalse(SiteScriptMatch.matches("example.com", ""))
        assertNull(SiteScriptMatch.hostOf("not a url"))
    }

    @Test
    fun anEntryWithNeitherFieldIsNothingAndIsNeverChosen() {
        val empty = SiteScript(host = "example.com")
        assertFalse("an entry with no css and no js would only touch the page for nothing", empty.hasAnything)
        assertNull(SiteScriptMatch.entryFor(listOf(empty), "https://example.com/"))
    }

    @Test
    fun eitherFieldAloneIsEnoughAndATurnedOffEntryIsNeverChosen() {
        val cssOnly = SiteScript(host = "example.com", css = "body { color: red; }")
        val jsOnly = SiteScript(host = "example.com", js = "window.multiai = 1;")
        assertTrue(cssOnly.hasAnything)
        assertTrue(jsOnly.hasAnything)
        assertEquals(cssOnly, SiteScriptMatch.entryFor(listOf(cssOnly), "https://example.com/"))
        assertEquals(jsOnly, SiteScriptMatch.entryFor(listOf(jsOnly), "https://example.com/"))
        val off = cssOnly.copy(enabled = false)
        assertNull("a switched-off entry is not injected", SiteScriptMatch.entryFor(listOf(off), "https://example.com/"))
    }

    @Test
    fun aHostWithNoEntryIsNeverChosen() {
        val entry = SiteScript(host = "example.com", css = "body { color: red; }")
        assertNull(SiteScriptMatch.entryFor(listOf(entry), "https://other.example.org/"))
        assertNull(SiteScriptMatch.entryFor(emptyList(), "https://example.com/"))
    }

    @Test
    fun theStoreCodecKeepsBothFieldsAndDropsWhatCouldNotRun() {
        val entries = listOf(
            SiteScript(host = "example.com", css = "body { color: red; }", js = "window.a = 1;", enabled = true),
            SiteScript(host = "*.example.org", css = "", js = "window.b = 2;", enabled = false),
            // Neither field: dropped, because it could never change a page.
            SiteScript(host = "example.net", css = " ", js = "", enabled = true)
        )
        val decoded = SiteScriptCodec.decode(SiteScriptCodec.encode(entries))
        assertEquals(
            listOf(
                SiteScript(host = "example.com", css = "body { color: red; }", js = "window.a = 1;", enabled = true),
                SiteScript(host = "*.example.org", css = "", js = "window.b = 2;", enabled = false)
            ),
            decoded
        )
        assertEquals(emptyList<SiteScript>(), SiteScriptCodec.decode(null))
        assertEquals(emptyList<SiteScript>(), SiteScriptCodec.decode("not json"))
    }

    @Test
    fun theInjectedScriptKeepsTheStyleByIdAndRunsTheScriptOncePerUrl() {
        val script = SiteScriptInjection.buildScript(
            SiteScript(host = "example.com", css = "body { color: red; }", js = "window.a = 1;")
        )
        assertTrue("the style is found by id, so a re-render can be repaired", script.contains("multiai-site-css"))
        assertTrue("the css is a JS string literal", script.contains("\"body { color: red; }\""))
        assertTrue("the js is a JS string literal", script.contains("\"window.a = 1;\""))
        assertTrue("a re-render that drops the style is repaired", script.contains("MutationObserver"))
        assertTrue("the script is guarded per document", script.contains("__multiaiSiteJs"))
        assertTrue("and re-armed when the URL changes inside the page", script.contains("state.url !== location.href"))
    }

    @Test
    fun aQuoteInTheCssCannotEndTheStringItIsEmbeddedIn() {
        val script = SiteScriptInjection.buildScript(
            SiteScript(host = "example.com", css = "a[title=\"x\"] { color: red; }")
        )
        assertTrue(
            "the quote is escaped, so the value stays inside its string",
            script.contains("a[title=\\\"x\\\"] { color: red; }")
        )
    }

    @Test
    fun anEntryWithNoScriptStillCarriesAnEmptyJsLiteral() {
        val script = SiteScriptInjection.buildScript(SiteScript(host = "example.com", css = "body { color: red; }"))
        assertTrue("the js slot is empty and never runs", script.contains("var js = \"\";"))
        assertTrue(SiteScriptInjection.hasAnything(SiteScript(host = "example.com", css = "body{}")))
        assertFalse(SiteScriptInjection.hasAnything(SiteScript(host = "example.com")))
    }
}
