package com.multiai.browser

import com.multiai.browser.scraper.DataLayerMechanism
import com.multiai.browser.scraper.PageDataLayer
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r339: every reader is reached by its own guard, not by falling through the one above it.
 *
 * The Perplexity branch was the only reader in `buildReadScript` with no `if (P === 'perplexity')` around it -
 * it sat at the end of the chain and was reached because every other provider returns earlier. That works until
 * a provider is added to the supported list without a branch of its own: it would then read its page as if it
 * were Perplexity, with Perplexity's host, id pattern and endpoint.
 *
 * The invariant is stated over [DataLayerMechanism] rather than over a hand-written list, so a provider added to
 * the enum without a branch fails this test on the next build.
 */
class DataLayerProviderGuardTest {

    @Test
    fun everyReaderIsBehindItsOwnProviderGuard() {
        for (mechanism in DataLayerMechanism.entries) {
            val script = PageDataLayer.buildReadScript(mechanism.providerId)
            assertTrue(
                "${mechanism.providerId}: no 'if (P === '${mechanism.providerId}')' guard in the read script, " +
                    "so its reader can only be reached by falling through another provider's branch",
                script.contains("if (P === '${mechanism.providerId}')")
            )
        }
    }

    @Test
    fun aProviderWithNoReaderSaysSoInsteadOfReadingSomeoneElsesPage() {
        val script = PageDataLayer.buildReadScript("perplexity")
        assertTrue(
            "the chain ends with a refusal, not with whatever branch happens to be last",
            script.contains("return unsupported('no_reader');")
        )
        // The fallback has to come after the last reader, or it would shadow it.
        val perplexity = script.indexOf("if (P === 'perplexity') {")
        val fallback = script.indexOf("return unsupported('no_reader');")
        assertTrue("the Perplexity branch is present", perplexity >= 0)
        assertTrue("the fallback follows it", fallback > perplexity)
    }

    @Test
    fun thePerplexityBranchKeepsItsOwnRequestInsideTheGuard() {
        val script = PageDataLayer.buildReadScript("perplexity")
        val guard = script.indexOf("if (P === 'perplexity') {")
        // r344 wrapped every reader request in trackedFetch so the budget can see a request still open; the
        // assertion is about the REQUEST being inside the guard, not about which helper issues it.
        val request = script.indexOf("'/rest/thread/'")
        val fallback = script.indexOf("return unsupported('no_reader');")
        assertTrue("the thread request is inside the guard", guard in 0 until request)
        assertTrue("and the guard closes before the fallback", request < fallback)
    }
}
