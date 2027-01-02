package com.multiai.browser

import com.multiai.browser.data.settings.UrlPrivacyCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r414: URLPrivacyCleaner no longer depends on java.net.URI, so spaces and non-ASCII paths no longer
 * disable tracker stripping, and ClearURLs-style host rules protect functional parameters on other sites.
 */
class R414UrlPrivacyCleanerTest {

    @Test
    fun stripsTrackersFromUrlsWithSpacesAndNonAsciiPaths() {
        val arabic = "https://chatgpt.com/c/مرحبا بالعالم?model=gpt-4o&utm_source=twitter&fbclid=abc#قسم"
        assertEquals(
            "https://chatgpt.com/c/مرحبا بالعالم?model=gpt-4o#قسم",
            UrlPrivacyCleaner.stripTrackers(arabic)
        )
        val spaces = "https://example.com/my page?utm_medium=email&q=hello world#top"
        assertEquals("https://example.com/my page?q=hello world#top", UrlPrivacyCleaner.stripTrackers(spaces))
    }

    @Test
    fun preservesEncodingAndQueryValuesWhileDecodingKeysForMatching() {
        val malformed = "https://example.com/a?q=100%&utm_campaign=z&name=A B#frag?x=1"
        assertEquals(
            "https://example.com/a?q=100%&name=A B#frag?x=1",
            UrlPrivacyCleaner.stripTrackers(malformed)
        )
        val encodedKey = "https://example.com/?utm%5Fsource=news&x=1"
        assertEquals("https://example.com/?x=1", UrlPrivacyCleaner.stripTrackers(encodedKey))
        val encodedValue = "https://example.com/?q=a%2Fb&utm_source=news"
        assertEquals("https://example.com/?q=a%2Fb", UrlPrivacyCleaner.stripTrackers(encodedValue))
    }

    @Test
    fun removesOnlyTheTrackingKeysAndKeepsOtherPairsInOrder() {
        val dirty = "https://example.com/search?utm_source=x&a=1&fbclid=y&b=2&gclid=z"
        assertEquals("https://example.com/search?a=1&b=2", UrlPrivacyCleaner.stripTrackers(dirty))
        assertEquals(
            "https://example.com/search",
            UrlPrivacyCleaner.stripTrackers("https://example.com/search?utm_source=x&gclid=z")
        )
    }

    @Test
    fun hostScopedRulesRemoveTrackingWithoutBreakingFunctionalParamsElsewhere() {
        val amazon = "https://www.amazon.com/dp/B000?tag=aff-20&ref=abc&th=1"
        assertEquals("https://www.amazon.com/dp/B000?th=1", UrlPrivacyCleaner.stripTrackers(amazon))

        val article = "https://example.com/article?ref=sidebar&s=search&t=5"
        assertEquals(article, UrlPrivacyCleaner.stripTrackers(article))

        val xUrl = "https://x.com/user/status/1?s=20&t=abc&lang=en"
        assertEquals("https://x.com/user/status/1?lang=en", UrlPrivacyCleaner.stripTrackers(xUrl))

        val youtube = "https://www.youtube.com/watch?v=abc&feature=share&pp=xyz&si=99"
        assertEquals("https://www.youtube.com/watch?v=abc", UrlPrivacyCleaner.stripTrackers(youtube))

        val linkedin = "https://www.linkedin.com/in/someone?trk=public&lipi=abc&lang=en"
        assertEquals("https://www.linkedin.com/in/someone?lang=en", UrlPrivacyCleaner.stripTrackers(linkedin))
    }

    @Test
    fun hostExtractionHandlesPortsUserInfoSubdomainsAndDoesNotOvermatchLookalikes() {
        assertEquals(
            "https://user:pass@www.amazon.co.uk/dp/1?th=1",
            UrlPrivacyCleaner.stripTrackers("https://user:pass@www.amazon.co.uk/dp/1?tag=x&th=1")
        )
        assertEquals(
            "https://notamazon.com/page?tag=x",
            UrlPrivacyCleaner.stripTrackers("https://notamazon.com/page?tag=x")
        )
        assertEquals(
            "https://amazon.com.evil.test/page?tag=x",
            UrlPrivacyCleaner.stripTrackers("https://amazon.com.evil.test/page?tag=x")
        )
        assertTrue(UrlPrivacyCleaner.isTrackingParam("ref", "www.amazon.com"))
        assertTrue(UrlPrivacyCleaner.isTrackingParam("REF", "amazon.co.uk"))
        assertFalse(UrlPrivacyCleaner.isTrackingParam("ref", "example.com"))
        assertFalse(UrlPrivacyCleaner.isTrackingParam("ref"))
    }

    @Test
    fun preservesFragmentsContainingQuestionMarksAndLeavesCleanUrlsUntouched() {
        assertEquals(
            "https://example.com/a#frag?utm_source=z",
            UrlPrivacyCleaner.stripTrackers("https://example.com/a?utm_source=x#frag?utm_source=z")
        )
        val fragmentOnly = "https://example.com/a#frag?utm_source=z"
        assertEquals(fragmentOnly, UrlPrivacyCleaner.stripTrackers(fragmentOnly))
        val cleanWithSpaces = "https://example.com/a b?q=hello%20world#top"
        assertEquals(cleanWithSpaces, UrlPrivacyCleaner.stripTrackers(cleanWithSpaces))
    }

    @Test
    fun recognisesTrackerPrefixesBroadly() {
        assertTrue(UrlPrivacyCleaner.isTrackingParam("utm_campaign"))
        assertTrue(UrlPrivacyCleaner.isTrackingParam("pk_kwd"))
        assertTrue(UrlPrivacyCleaner.isTrackingParam("mtm_source"))
        assertTrue(UrlPrivacyCleaner.isTrackingParam("hsa_cam"))
        assertFalse(UrlPrivacyCleaner.isTrackingParam("model"))
    }
}
