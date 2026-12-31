package com.multiai.browser

import com.multiai.browser.scraper.ProviderExhaustion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The message a user reads when nothing works. On a free tier the useful part is when it will work again, and the
 * useless part is a time the app invented.
 */
class ProviderExhaustionTest {

    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    @Test
    fun theMessageNamesTheProvidersAndTheSoonestRecovery() {
        val message = ProviderExhaustion.message(
            tried = listOf("Groq Free API", "Cerebras (free tier)"),
            soonestLabel = "Groq Free API",
            soonestRecoveryEpochMs = now + 12 * minute,
            nowEpochMs = now
        )
        assertTrue(message.contains("Groq Free API, Cerebras (free tier)"))
        assertTrue(message.contains("Groq Free API is free again in 12 minutes."))
        assertTrue(message.contains("add another provider", ignoreCase = true))
    }

    @Test
    fun whenNobodySaidWhenItSaysThatInsteadOfInventingATime() {
        val message = ProviderExhaustion.message(
            tried = listOf("Groq Free API"),
            soonestLabel = null,
            soonestRecoveryEpochMs = null,
            nowEpochMs = now
        )
        assertTrue(message.contains("None of them said when"))
        assertFalse("a made-up duration is worse than none", message.contains("in 0 minutes"))
    }

    @Test
    fun durationsAreSaidTheWayAPersonSaysThem() {
        assertEquals("in under a minute", ProviderExhaustion.inWords(20_000L))
        assertEquals("in 1 minute", ProviderExhaustion.inWords(minute))
        assertEquals("in 45 minutes", ProviderExhaustion.inWords(45 * minute))
        assertEquals("in about 3 hours", ProviderExhaustion.inWords(150 * minute))
        assertEquals("already", ProviderExhaustion.inWords(-5_000L))
    }

    /**
     * r366: the largest unit a person would say is the unit to say.
     *
     * The rule stopped at hours, so a free tier whose allowance resets tomorrow read "in about 24 hours" and one
     * that resets on the first of next month read "in about 720 hours". The boundaries are asserted either side of
     * the change: 1,439 minutes is still hours, 1,440 is a day, and the rounding of 2,159 to one day is deliberate.
     */
    @Test
    fun aDayAndBeyondCountsInDays() {
        assertEquals("in about 24 hours", ProviderExhaustion.inWords(1_439L * minute))
        assertEquals("in about 1 day", ProviderExhaustion.inWords(1_440L * minute))
        assertEquals("in about 1 day", ProviderExhaustion.inWords(2_159L * minute))
        assertEquals("in about 2 days", ProviderExhaustion.inWords(2_160L * minute))
        assertEquals("in about 7 days", ProviderExhaustion.inWords(10_080L * minute))
        assertEquals("in about 30 days", ProviderExhaustion.inWords(43_200L * minute))
    }
    @Test
    fun anOutageIsNotReportedAsASpentQuota() {
        val message = ProviderExhaustion.message(
            tried = listOf("Groq Free API", "Cerebras (free tier)"),
            soonestLabel = null,
            soonestRecoveryEpochMs = null,
            nowEpochMs = now,
            downLabels = listOf("Cerebras (free tier)")
        )
        assertTrue(message.contains("Cerebras (free tier) was unreachable rather than out of quota"))
        assertTrue(message.contains("one more try now"))
        assertFalse("an outage must not be sold as a quota reset", message.contains("None of them said when"))
    }

    @Test
    fun twoOutagesReadAsPluralAndKeepTheRecoveryLine() {
        val message = ProviderExhaustion.message(
            tried = listOf("Groq Free API", "Cerebras (free tier)", "Mistral"),
            soonestLabel = "Mistral",
            soonestRecoveryEpochMs = now + 5 * minute,
            nowEpochMs = now,
            downLabels = listOf("Groq Free API", "Cerebras (free tier)")
        )
        assertTrue(message.contains("were unreachable rather than out of quota"))
        assertTrue(message.contains("Mistral is free again in 5 minutes."))
    }

    @Test
    fun theRecoveryMatchSurvivesATrailingSlashAndCase() {
        val found = ProviderExhaustion.soonestRecovery(
            chain = listOf("Groq Free API" to "https://api.groq.com/openai/v1/"),
            cooldowns = listOf("https://API.GROQ.COM/openai/v1" to now + 3 * minute)
        )
        assertEquals("Groq Free API", found?.first)
        assertEquals(now + 3 * minute, found?.second)
    }

    @Test
    fun theEarliestRecoveryWinsAndAProviderOutsideTheChainIsIgnored() {
        val found = ProviderExhaustion.soonestRecovery(
            chain = listOf(
                "Groq Free API" to "https://api.groq.com/openai/v1",
                "Cerebras (free tier)" to "https://api.cerebras.ai/v1"
            ),
            cooldowns = listOf(
                "https://api.groq.com/openai/v1" to now + 9 * minute,
                "https://api.cerebras.ai/v1" to now + 2 * minute,
                "https://not-in-this-chain.example/v1" to now + minute
            )
        )
        assertEquals("Cerebras (free tier)", found?.first)
        assertEquals(now + 2 * minute, found?.second)
    }

    @Test
    fun aCooldownWithNoKnownEndIsNotARecovery() {
        val found = ProviderExhaustion.soonestRecovery(
            chain = listOf("Groq Free API" to "https://api.groq.com/openai/v1"),
            cooldowns = listOf("https://api.groq.com/openai/v1" to null)
        )
        assertEquals(null, found)
    }

    @Test
    fun freeOnlyModeSaysWhatItSkipped() {
        val message = ProviderExhaustion.message(
            tried = listOf("Groq Free API"),
            soonestLabel = null,
            soonestRecoveryEpochMs = null,
            nowEpochMs = now,
            freeOnlySkipped = 2
        )
        assertTrue(message.contains("skipped 2 paid providers"))
        assertTrue(message.contains("turn it off in Settings"))
    }

    @Test
    fun oneSkippedProviderReadsAsOne() {
        val message = ProviderExhaustion.message(
            tried = listOf("Groq Free API"),
            soonestLabel = null,
            soonestRecoveryEpochMs = null,
            nowEpochMs = now,
            freeOnlySkipped = 1
        )
        assertTrue(message.contains("skipped 1 paid provider;"))
    }

    @Test
    fun withoutFreeOnlyModeNothingIsClaimedAboutIt() {
        val message = ProviderExhaustion.message(
            tried = listOf("Groq Free API"),
            soonestLabel = null,
            soonestRecoveryEpochMs = null,
            nowEpochMs = now
        )
        assertFalse(message.contains("Free-only"))
    }

}
