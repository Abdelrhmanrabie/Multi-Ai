package com.multiai.browser

import com.multiai.browser.data.settings.ProviderCooldowns
import com.multiai.browser.data.settings.ProviderEndpoint
import com.multiai.browser.data.settings.LlmProviderFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * What the app remembers about a provider that refused.
 *
 * r158: the failover chain learned "this one is out of quota" and threw it away. Remembering it is only useful if
 * the record is honest — it must expire when the provider said it would, and it must not outlive the process.
 */
class ProviderCooldownsTest {

    private fun tempFile(): File =
        File(Files.createTempDirectory("cooldowns").toFile(), "provider-cooldowns.tsv")

    @Test
    fun aRefusalIsRememberedAndDescribed() {
        val store = ProviderCooldowns()
        store.record("https://api.groq.com/openai/v1", 402, retryAfterMs = 600_000L, atEpochMs = 1_000_000L)
        val state = store.stateOf("https://api.groq.com/openai/v1", nowEpochMs = 1_000_000L)
        assertEquals(402, state!!.status)
        assertEquals("out of quota · again in about 10 min", store.describe(state, 1_000_000L))
    }

    @Test
    fun aTrailingSlashIsTheSameProvider() {
        val store = ProviderCooldowns()
        store.record("https://api.groq.com/openai/v1/", 429, 60_000L, atEpochMs = 1_000L)
        val state = store.stateOf("https://api.groq.com/openai/v1", nowEpochMs = 1_000L)
        assertEquals(429, state!!.status)
        assertEquals("rate limited · again in about 1 min", store.describe(state, 1_000L))
    }

    @Test
    fun aCooldownExpiresWhenTheProviderSaidItWould() {
        val store = ProviderCooldowns()
        store.record("https://x.example/v1", 429, 60_000L, atEpochMs = 1_000L)
        assertEquals("still resting", 1, store.snapshot(nowEpochMs = 30_000L).size)
        assertEquals("past the retry-after it is due back", 0, store.snapshot(nowEpochMs = 61_000L).size)
        assertNull(store.stateOf("https://x.example/v1", nowEpochMs = 61_000L))
    }

    @Test
    fun aRefusalWithNoRetryAfterDoesNotExpireOnItsOwn() {
        // A 402 with no Retry-After says "finished", not "wait a bit". Guessing a duration would be inventing a
        // number the provider never gave.
        val store = ProviderCooldowns()
        store.record("https://x.example/v1", 402, null, atEpochMs = 1_000L)
        assertEquals(1, store.snapshot(nowEpochMs = 999_999_999L).size)
        assertEquals("out of quota", store.describe(store.stateOf("https://x.example/v1", 999_999_999L), 999_999_999L))
    }

    @Test
    fun theRecordSurvivesTheProcess() {
        val file = tempFile()
        ProviderCooldowns(file).record("https://a.example/v1", 403, 120_000L, atEpochMs = 5_000L)
        // A new instance over the same file is what the app looks like after a restart.
        val reopened = ProviderCooldowns(file)
        val state = reopened.stateOf("https://a.example/v1", nowEpochMs = 6_000L)
        assertEquals(403, state!!.status)
        assertEquals(5_000L, state.atEpochMs)
        assertEquals(120_000L, state.retryAfterMs)
    }

    @Test
    fun recordingTheSameProviderAgainReplacesTheOldEntry() {
        val store = ProviderCooldowns()
        store.record("https://x.example/v1", 429, 60_000L, atEpochMs = 1_000L)
        store.record("https://x.example/v1", 402, 600_000L, atEpochMs = 2_000L)
        val all = store.snapshot(nowEpochMs = 2_000L)
        assertEquals("one line per provider", 1, all.size)
        assertEquals(402, all.single().status)
    }

    @Test
    fun aReadyProviderDescribesAsNothing() {
        val store = ProviderCooldowns()
        assertNull("nothing to say about a provider that has not refused", store.describe(null))
        assertTrue(store.snapshot().isEmpty())
    }

    @Test
    fun aProviderThatAnswersStopsBeingShownAsResting() {
        // r159: a 402 with no Retry-After is kept until replaced, which is right — but nothing replaced it when
        // the same provider came back, so the status screen said "out of quota" for ever.
        val store = ProviderCooldowns()
        store.record("https://api.groq.com/openai/v1", 402, null, atEpochMs = 1_000L)
        assertEquals("resting after the refusal", 1, store.snapshot(nowEpochMs = 2_000L).size)
        store.recordSuccess("https://api.groq.com/openai/v1/")
        assertNull("an answer clears it, trailing slash or not", store.stateOf("https://api.groq.com/openai/v1", 2_000L))
        assertTrue(store.snapshot(nowEpochMs = 2_000L).isEmpty())
    }

    @Test
    fun aSuccessForAProviderWithNoRecordChangesNothing() {
        val store = ProviderCooldowns()
        store.record("https://a.example/v1", 429, 60_000L, atEpochMs = 1_000L)
        store.recordSuccess("https://b.example/v1")
        assertEquals("the other provider's record is untouched", 1, store.snapshot(nowEpochMs = 2_000L).size)
    }

    @Test
    fun theClearSurvivesTheProcess() {
        val file = tempFile()
        ProviderCooldowns(file).record("https://a.example/v1", 402, null, atEpochMs = 1_000L)
        ProviderCooldowns(file).recordSuccess("https://a.example/v1")
        assertNull(ProviderCooldowns(file).stateOf("https://a.example/v1", nowEpochMs = 2_000L))
    }

    private fun endpoint(label: String, baseUrl: String) =
        ProviderEndpoint(label, baseUrl, "k", "m", LlmProviderFormat.OPENAI_COMPATIBLE)

    @Test
    fun aProviderThatIsRestingIsTriedAfterTheOnesThatAreNot() {
        // r160: the record existed and nothing read it, so a provider known to be out of quota was still the
        // first one tried on every request.
        val store = ProviderCooldowns()
        val chain = listOf(
            endpoint("groq", "https://groq.example/v1"),
            endpoint("cerebras", "https://cerebras.example/v1"),
            endpoint("mistral", "https://mistral.example/v1")
        )
        store.record("https://groq.example/v1", 402, null, atEpochMs = 1_000L)
        val ordered = store.order(chain, nowEpochMs = 2_000L)
        assertEquals(listOf("cerebras", "mistral", "groq"), ordered.map { it.label })
    }

    @Test
    fun theRestingProviderIsMovedRatherThanDropped() {
        // A record is evidence about the last attempt, not a promise about the next one: if everything is
        // resting, everything is still tried.
        val store = ProviderCooldowns()
        val chain = listOf(endpoint("a", "https://a.example/v1"), endpoint("b", "https://b.example/v1"))
        store.record("https://a.example/v1", 402, null, atEpochMs = 1_000L)
        store.record("https://b.example/v1", 429, 600_000L, atEpochMs = 1_000L)
        val ordered = store.order(chain, nowEpochMs = 2_000L)
        assertEquals(2, ordered.size)
        assertEquals("nothing to promote, so the order is kept", listOf("a", "b"), ordered.map { it.label })
    }

    @Test
    fun anExpiredRecordDoesNotMoveAnything() {
        val store = ProviderCooldowns()
        val chain = listOf(endpoint("a", "https://a.example/v1"), endpoint("b", "https://b.example/v1"))
        store.record("https://a.example/v1", 429, 60_000L, atEpochMs = 1_000L)
        val ordered = store.order(chain, nowEpochMs = 200_000L)
        assertEquals(listOf("a", "b"), ordered.map { it.label })
    }

    @Test
    fun aSingleProviderChainIsReturnedUntouched() {
        val store = ProviderCooldowns()
        val only = listOf(endpoint("a", "https://a.example/v1"))
        store.record("https://a.example/v1", 402, null, atEpochMs = 1_000L)
        assertEquals(only, store.order(only, nowEpochMs = 2_000L))
    }

    @Test
    fun theProvidersOwnRetryAfterReachesTheSentence() {
        // r162: the record keeps what the provider said (120 s), not the retry loop's clamped pause, so the
        // sentence a user reads is about two minutes rather than "under a minute".
        val store = ProviderCooldowns()
        store.record("https://api.groq.com/openai/v1", 429, retryAfterMs = 120_000L, atEpochMs = 1_000_000L)
        val state = store.stateOf("https://api.groq.com/openai/v1", nowEpochMs = 1_000_000L)
        assertEquals("rate limited · again in about 2 min", store.describe(state, 1_000_000L))
    }

    @Test
    fun theStatusListIsNumberedInTheOrderTheRequestWillWalkIt() {
        // r163: the screen used to list providers in configuration order with no numbers, so a user could not see
        // which one a request would try first — the question the screen exists to answer.
        val store = ProviderCooldowns()
        val chain = listOf(
            endpoint("groq", "https://groq.example/v1"),
            endpoint("cerebras", "https://cerebras.example/v1"),
            endpoint("mistral", "https://mistral.example/v1")
        )
        store.record("https://groq.example/v1", 429, retryAfterMs = 600_000L, atEpochMs = 1_000_000L)
        val rows = store.statusRows(chain, nowEpochMs = 1_000_000L)
        assertEquals(listOf(1, 2, 3), rows.map { it.position })
        assertEquals(listOf("cerebras", "mistral", "groq"), rows.map { it.label })
        assertTrue("the ready ones say ready", rows[0].ready && rows[1].ready)
        assertEquals("rate limited · again in about 10 min", rows[2].state)
    }

    @Test
    fun aListWithNothingRestingIsNumberedAsConfigured() {
        val store = ProviderCooldowns()
        val chain = listOf(endpoint("a", "https://a.example/v1"), endpoint("b", "https://b.example/v1"))
        val rows = store.statusRows(chain, nowEpochMs = 1_000L)
        assertEquals(listOf("a", "b"), rows.map { it.label })
        assertTrue(rows.all { it.ready })
    }
    @Test
    fun theProviderThatAnsweredLastIsTriedFirst() {
        val store = ProviderCooldowns()
        val chain = listOf(
            endpoint("A", "https://a.example/v1"),
            endpoint("B", "https://b.example/v1"),
            endpoint("C", "https://c.example/v1")
        )
        assertEquals(listOf("A", "B", "C"), store.order(chain).map { it.label })

        store.recordSuccess("https://b.example/v1")
        assertEquals("B", store.order(chain).first().label)
    }

    @Test
    fun aRestingProviderIsNeverPromotedHoweverRecentlyItWorked() {
        val store = ProviderCooldowns()
        val chain = listOf(
            endpoint("A", "https://a.example/v1"),
            endpoint("B", "https://b.example/v1")
        )
        store.recordSuccess("https://b.example/v1")
        store.record("https://b.example/v1", 429, 60_000L)
        val ordered = store.order(chain, nowEpochMs = System.currentTimeMillis()).map { it.label }
        assertEquals(listOf("A", "B"), ordered)
    }

    @Test
    fun theLastGoodProviderSurvivesTheProcessWhenThereIsAFile() {
        val dir = java.nio.file.Files.createTempDirectory("cooldowns").toFile()
        try {
            val file = java.io.File(dir, "provider-cooldowns.tsv")
            ProviderCooldowns(file).recordSuccess("https://b.example/v1")

            val fresh = ProviderCooldowns(file)
            assertEquals("https://b.example/v1", fresh.lastGoodKey())
        } finally {
            dir.deleteRecursively()
        }
    }


    @Test
    fun theRowThatAnsweredLastSaysSo() {
        // r183: r182 made the last good provider first in the walk, and the list showed it first with no reason.
        val store = ProviderCooldowns()
        val chain = listOf(
            endpoint("A", "https://a.example/v1"),
            endpoint("B", "https://b.example/v1")
        )
        assertTrue("nothing has succeeded yet", store.statusRows(chain).none { it.lastGood })

        store.recordSuccess("https://b.example/v1")
        val rows = store.statusRows(chain)
        assertEquals(listOf("B", "A"), rows.map { it.label })
        assertEquals(listOf(true, false), rows.map { it.lastGood })
    }

    @Test
    fun aRestingProviderIsNeverMarkedAsTheOneThatAnsweredLast() {
        // The cooldown is the newer fact: B answered, then B was refused, so B is resting and out of the walk's
        // front — the marker must not claim it is the first choice.
        val store = ProviderCooldowns()
        val chain = listOf(
            endpoint("A", "https://a.example/v1"),
            endpoint("B", "https://b.example/v1")
        )
        store.recordSuccess("https://b.example/v1")
        store.record("https://b.example/v1", 429, retryAfterMs = 600_000L, atEpochMs = 1_000_000L)
        val rows = store.statusRows(chain, nowEpochMs = 1_000_000L)
        assertEquals(listOf("A", "B"), rows.map { it.label })
        assertTrue("B is still the last one that answered", rows[1].lastGood)
        assertTrue("but it is resting", !rows[1].ready)
    }

    @Test
    fun theSuccessIsRememberedWithItsTime() {
        // r184: "answered last" with no time reads as "working now", which a success from last week is not.
        val store = ProviderCooldowns()
        store.recordSuccess("https://b.example/v1", atEpochMs = 1_000_000L)
        assertEquals(1_000_000L, store.lastGoodAtEpochMs())
        val row = store.statusRows(
            listOf(endpoint("B", "https://b.example/v1")),
            nowEpochMs = 1_000_000L + 4 * 60_000L
        ).single()
        assertEquals("answered last · 4 min ago", row.lastGoodLabel(1_000_000L + 4 * 60_000L))
    }

    @Test
    fun aSidecarFromBeforeThisRoundStillSaysWhoAnswered() {
        // A file written by r182 holds the key and nothing else. It must read as "answered last" without a time,
        // not as "nothing has succeeded".
        val dir = Files.createTempDirectory("cooldowns").toFile()
        val file = File(dir, "cooldowns.tsv")
        File(dir, "cooldowns.tsv.lastgood").writeText("https://b.example/v1")
        val store = ProviderCooldowns(file)
        assertEquals("https://b.example/v1", store.lastGoodKey())
        assertNull("an old file has no time to give", store.lastGoodAtEpochMs())
        val row = store.statusRows(listOf(endpoint("B", "https://b.example/v1")), nowEpochMs = 1_000L).single()
        assertEquals("answered last", row.lastGoodLabel(1_000L))
    }

    @Test
    fun theLabelSaysJustNowAndThenHours() {
        val now = 10_000_000L
        val fresh = ProviderCooldowns.StatusRow(1, "A", "https://a.example/v1", null, lastGood = true, lastGoodAtEpochMs = now - 20_000L)
        assertEquals("answered last · just now", fresh.lastGoodLabel(now))
        val hours = ProviderCooldowns.StatusRow(1, "A", "https://a.example/v1", null, lastGood = true, lastGoodAtEpochMs = now - 3 * 60 * 60_000L)
        assertEquals("answered last · 3 h ago", hours.lastGoodLabel(now))
        val notIt = ProviderCooldowns.StatusRow(2, "B", "https://b.example/v1", null)
        assertNull("a provider that did not answer last has no label", notIt.lastGoodLabel(now))
    }

    @Test
    fun oneProviderCanBeClearedWithoutForgettingTheRest() {
        // r186: the only way out of a stale "out of quota" used to be clearing every record, which throws away
        // what the app learned about the others to fix one row.
        val store = ProviderCooldowns()
        val chain = listOf(
            endpoint("A", "https://a.example/v1"),
            endpoint("B", "https://b.example/v1")
        )
        store.record("https://a.example/v1", 429, retryAfterMs = 600_000L, atEpochMs = 1_000_000L)
        store.record("https://b.example/v1", 402, retryAfterMs = null, atEpochMs = 1_000_000L)

        assertTrue(store.clearFor("https://a.example/v1/"))
        assertNull("A is ready again", store.stateOf("https://a.example/v1", nowEpochMs = 1_000_000L))
        assertEquals("B keeps its record", 402, store.stateOf("https://b.example/v1", nowEpochMs = 1_000_000L)?.status)

        val rows = store.statusRows(chain, nowEpochMs = 1_000_000L)
        assertTrue(rows.first { it.label == "A" }.ready)
        assertTrue(!rows.first { it.label == "B" }.ready)
    }

    @Test
    fun clearingSomethingThatWasNotRestingChangesNothing() {
        val store = ProviderCooldowns()
        assertTrue("nothing to clear is not an error", !store.clearFor("https://nobody.example/v1"))
        assertTrue(!store.clearFor("   "))
    }
}
