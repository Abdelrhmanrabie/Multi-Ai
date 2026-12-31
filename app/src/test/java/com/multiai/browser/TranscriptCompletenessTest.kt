package com.multiai.browser

import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.TranscriptCompleteness
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r312: the guard that was supposed to stop an empty capture from being saved, as a rule that can fail.
 *
 * The bug he reported: a save on Claude or Mistral showed turns, and the file it wrote held no conversation.
 * The guard in front of that save asked the page for its visible prompts using the profile's
 * `userMessageSelector`; when that selector matched nothing - which is what a redesigned provider looks
 * like - the probe came back empty and the old code answered "complete". So the one capture that could not
 * possibly be complete was the one the check waved through.
 *
 * `anEmptyCaptureIsNeverComplete` is the test that fails on the old rule: it is the exact input the old code
 * answered `true` for.
 */
class TranscriptCompletenessTest {

    @Test
    fun anEmptyCaptureIsNeverComplete() {
        // The old rule: no visible prompts -> "complete". This is that input.
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = 0,
            capturedUserTexts = emptyList(),
            visibleUserTexts = emptyList()
        )
        assertFalse("a capture holding nothing cannot be complete", verdict.complete)
        assertTrue(verdict.reason.contains("no messages"))
        assertTrue("the verdict says the capture was empty, not merely short", verdict.emptyCapture)
    }

    @Test
    fun aRefusedEmptyCaptureIsToldItsTurnsCouldNotBeRead() {
        // What he actually saw: a save that reported turns and then a file with no conversation. The
        // refusal has to name that cause. Telling him to scroll to the top - the sentence the short
        // capture gets - sends him to do something that cannot help, because nothing on the page was
        // read at all.
        val empty = TranscriptCompleteness.judge(0, emptyList(), emptyList())
        val refusal = TranscriptCompleteness.refusalMessage(empty)
        assertTrue(refusal.contains("could be read"))
        assertTrue(refusal.contains("Nothing was saved"))
        assertFalse("an unreadable page is not a scroll problem", refusal.contains("Scroll"))

        val short = TranscriptCompleteness.judge(
            capturedMessageCount = 2,
            capturedUserTexts = listOf("first"),
            visibleUserTexts = listOf("first", "second", "third")
        )
        val shortRefusal = TranscriptCompleteness.refusalMessage(short)
        assertTrue(shortRefusal.contains("Scroll the conversation to the top"))
        assertFalse(shortRefusal.contains("could be read"))
    }

    @Test
    fun anEmptyCaptureIsIncompleteEvenWhenThePageShowsPrompts() {
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = 0,
            capturedUserTexts = emptyList(),
            visibleUserTexts = listOf("which mix has less sodium?", "and the other one?")
        )
        assertFalse(verdict.complete)
        assertTrue(verdict.reason.contains("no messages"))
    }

    @Test
    fun aCaptureWithMessagesIsKeptWhenThePageOffersNothingToCompareAgainst() {
        // The other half of the old rule, which was right: a provider whose probe cannot run must not lose
        // a capture that has content. The verdict says the comparison was not made rather than that it passed.
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = 4,
            capturedUserTexts = listOf("hello"),
            visibleUserTexts = emptyList()
        )
        assertTrue(verdict.complete)
        assertTrue(verdict.reason.contains("no prompts to compare"))
    }

    @Test
    fun aCaptureMissingAVisiblePromptIsIncomplete() {
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = 2,
            capturedUserTexts = listOf("first question"),
            visibleUserTexts = listOf("first question", "second question")
        )
        assertFalse(verdict.complete)
        assertTrue(verdict.reason.contains("2 distinct prompt(s)"))
        assertTrue(verdict.reason.contains("holds 1"))
    }

    @Test
    fun aCaptureHoldingEveryVisiblePromptIsComplete() {
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = 6,
            capturedUserTexts = listOf("first question", "second question", "second question"),
            visibleUserTexts = listOf("second question", "first question")
        )
        assertTrue(verdict.complete)
        assertTrue(verdict.reason.contains("all 2 distinct prompt(s)"))
    }

    @Test
    fun everyShippedProfileCanBeProbedSoNoProviderSkipsTheCheck() {
        // The probe asks the page with the profile's user selector. A profile with no selector could not be
        // asked at all, which is the state the old rule treated as "complete". Every shipped profile has one,
        // and this test is what keeps it that way.
        val file = repoFile("src/main/assets/scraper_profiles.json")
        val config = ScraperConfigRepository.parseConfigJson(file.readText())
        val unprobeable = config.profiles.filter {
            it.userMessageSelector.isBlank() && it.messageTurnSelector.isBlank()
        }.map { it.providerId }
        assertTrue("profiles with nothing to probe: $unprobeable", unprobeable.isEmpty())
    }

    private fun repoFile(relative: String): File {
        val root = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(relative),
            File(root, relative),
            File(root, "app/$relative"),
            File(root.parentFile ?: root, "app/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("could not find $relative from ${root.absolutePath}")
    }

    @Test
    fun aBlankPromptIsNotAPrompt() {
        // A sticky header repeats a prompt and a page can render an empty bubble; neither is evidence that a
        // prompt was missed.
        val verdict = TranscriptCompleteness.judge(
            capturedMessageCount = 3,
            capturedUserTexts = listOf("hello", "  "),
            visibleUserTexts = listOf("hello", "", "   ")
        )
        assertTrue(verdict.complete)
    }
}
