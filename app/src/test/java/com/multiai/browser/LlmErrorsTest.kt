package com.multiai.browser

import com.multiai.browser.scraper.ConnectionTestResult
import com.multiai.browser.scraper.LlmErrorMap
import com.multiai.browser.scraper.LlmFailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R14: the typed error mapping.
 *
 * The point of the round is that nothing the user reads changes while callers gain something to branch on,
 * so the first test pins the two sentences that already existed, character for character, and the rest pin
 * the table against the reference's own codes and sentences.
 *
 * Every test would have failed before this round: `LlmErrorMap`, `LlmFailure` and `LlmFailureKind` did not
 * exist, and `ConnectionTestResult` had no kind.
 */
class LlmErrorsTest {

    @Test
    fun theTwoSentencesTheAppAlreadyShowedAreUnchanged() {
        assertEquals("This provider is out of quota. ", LlmErrorMap.headline(LlmFailureKind.QUOTA_EXHAUSTED))
        assertEquals("This provider is rate limiting. ", LlmErrorMap.headline(LlmFailureKind.RATE_LIMITED))
        assertEquals("", LlmErrorMap.headline(LlmFailureKind.AUTH_ERROR))
        assertEquals("", LlmErrorMap.headline(LlmFailureKind.SERVER_ERROR))
        assertEquals("", LlmErrorMap.headline(LlmFailureKind.UNKNOWN))
    }

    @Test
    fun statusesMapToTheKindsACallerBranchesOn() {
        assertEquals(LlmFailureKind.AUTH_ERROR, LlmErrorMap.kindForStatus(401))
        assertEquals(LlmFailureKind.QUOTA_EXHAUSTED, LlmErrorMap.kindForStatus(402))
        assertEquals(LlmFailureKind.QUOTA_EXHAUSTED, LlmErrorMap.kindForStatus(403))
        assertEquals(LlmFailureKind.NOT_FOUND, LlmErrorMap.kindForStatus(404))
        assertEquals(LlmFailureKind.TIMEOUT, LlmErrorMap.kindForStatus(408))
        assertEquals(LlmFailureKind.CONTEXT_OVERFLOW, LlmErrorMap.kindForStatus(413))
        assertEquals(LlmFailureKind.RATE_LIMITED, LlmErrorMap.kindForStatus(429))
        assertEquals(LlmFailureKind.SERVER_ERROR, LlmErrorMap.kindForStatus(500))
        assertEquals(LlmFailureKind.SERVER_ERROR, LlmErrorMap.kindForStatus(503))
        assertEquals(LlmFailureKind.BAD_REQUEST, LlmErrorMap.kindForStatus(400))
        // 418 is inside the 400..499 catch-all, so BAD_REQUEST is the map's answer for it; a status
        // outside every mapped range is the one that must come back UNKNOWN.
        assertEquals(LlmFailureKind.BAD_REQUEST, LlmErrorMap.kindForStatus(418))
        assertEquals(LlmFailureKind.UNKNOWN, LlmErrorMap.kindForStatus(302))
    }

    @Test
    fun theCodesAndSentencesAreTheOnesTheReferenceLists() {
        assertEquals("invalid_api_key", LlmErrorMap.codeForStatus(401))
        assertEquals("payment_required", LlmErrorMap.codeForStatus(402))
        assertEquals("model_not_found", LlmErrorMap.codeForStatus(404))
        assertEquals("rate_limit_exceeded", LlmErrorMap.codeForStatus(429))
        assertEquals("service_unavailable", LlmErrorMap.codeForStatus(503))
        assertEquals("unknown", LlmErrorMap.codeForStatus(418))

        assertEquals("Invalid API key provided", LlmErrorMap.defaultMessageForStatus(401))
        assertEquals("Model not found", LlmErrorMap.defaultMessageForStatus(404))
        assertEquals("Bad gateway - upstream provider error", LlmErrorMap.defaultMessageForStatus(502))
        assertEquals("Rate limit exceeded", LlmErrorMap.defaultMessageForStatus(429))
    }

    @Test
    fun aFailureCarriesItsKindItsStatusAndTheProvidersSchedule() {
        val failure = LlmErrorMap.forStatus(429, retryAfterMs = 90_000L)

        assertEquals(LlmFailureKind.RATE_LIMITED, failure.kind)
        assertEquals(429, failure.status)
        assertEquals("rate_limit_exceeded", failure.code)
        assertEquals(90_000L, failure.retryAfterMs)
        assertTrue(failure.userSentence.startsWith("This provider is rate limiting. "))
    }

    @Test
    fun aFailureWithoutAStatusSaysSoRatherThanInventingOne() {
        val failure = LlmErrorMap.withoutStatus("The socket closed before an answer.")

        assertNull(failure.status)
        assertEquals("unknown", failure.code)
        assertEquals("The socket closed before an answer.", failure.userSentence)
    }

    @Test
    fun aConnectionTestResultDefaultsToNoKindSoNothingElseChanged() {
        assertNull(ConnectionTestResult(ok = true, message = "Connected").kind)
        assertNull(ConnectionTestResult(ok = false, message = "Something else").kind)
    }
}
