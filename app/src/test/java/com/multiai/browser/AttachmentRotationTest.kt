package com.multiai.browser

import com.multiai.browser.scraper.AttachMethod
import com.multiai.browser.scraper.AttachmentRotation
import com.multiai.browser.scraper.AttachmentRotationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r276: the attachment rotation.
 *
 * Two failures matter here and neither is visible on a phone until a chat has two copies of the brief or a handoff
 * silently goes without the file. Both are decided by this rule, so both are asserted: a method is dispatched at
 * most once, and nothing else is tried once the file's name has been seen.
 */
class AttachmentRotationTest {

    private val grace = AttachmentRotation.UPLOAD_GRACE_MS

    @Test
    fun theOrderIsThePickerThenPasteThenDrop() {
        assertEquals(
            listOf(AttachMethod.CHOOSER, AttachMethod.PASTE, AttachMethod.DROP),
            AttachmentRotation.ORDER
        )
        assertEquals(AttachMethod.CHOOSER, AttachmentRotation.nextMethod(AttachmentRotationState(), 0L))
    }

    @Test
    fun theNextMethodWaitsForTheUploadToShowItself() {
        val state = AttachmentRotation.recordAttempt(AttachmentRotationState(), AttachMethod.CHOOSER, 1_000L)
        assertNull(
            "a second method before the grace elapsed is how a file gets attached twice",
            AttachmentRotation.nextMethod(state, 1_000L + grace - 1)
        )
        assertEquals(
            AttachMethod.PASTE,
            AttachmentRotation.nextMethod(state, 1_000L + grace)
        )
    }

    @Test
    fun eachMethodIsTriedAtMostOnceAndTheRotationEnds() {
        var state = AttachmentRotationState()
        val tried = mutableListOf<AttachMethod>()
        var now = 0L
        while (true) {
            val method = AttachmentRotation.nextMethod(state, now) ?: break
            tried += method
            state = AttachmentRotation.recordAttempt(state, method, now)
            now += grace
            if (tried.size > 10) break
        }
        assertEquals(AttachmentRotation.ORDER, tried)
        assertTrue("the rotation must end", state.finished)
        assertNull("nothing is tried after the third", AttachmentRotation.nextMethod(state, now + 60_000L))
    }

    @Test
    fun recordingTheSameAttemptTwiceChangesNothing() {
        val once = AttachmentRotation.recordAttempt(AttachmentRotationState(), AttachMethod.PASTE, 500L)
        val twice = AttachmentRotation.recordAttempt(once, AttachMethod.PASTE, 900L)
        assertEquals(once, twice)
        assertEquals(listOf(AttachMethod.PASTE), twice.attempted)
    }

    @Test
    fun aVerifiedFileStopsTheRotationForEver() {
        var state = AttachmentRotation.recordAttempt(AttachmentRotationState(), AttachMethod.CHOOSER, 0L)
        state = AttachmentRotation.recordVerified(state, AttachMethod.CHOOSER)
        assertNull(AttachmentRotation.nextMethod(state, grace))
        assertNull("a verified attach must never fall through to the drop", AttachmentRotation.nextMethod(state, grace * 10))
        assertTrue(state.finished)
    }

    @Test
    fun theSentencesNameTheProviderAndTheWayItLanded() {
        val picker = AttachmentRotation.successSentence("Claude #2", AttachMethod.CHOOSER)
        val paste = AttachmentRotation.successSentence("Claude #2", AttachMethod.PASTE)
        val drop = AttachmentRotation.successSentence("Claude #2", AttachMethod.DROP)
        for (sentence in listOf(picker, paste, drop)) {
            assertTrue("the sentence must name the provider: $sentence", sentence.contains("Claude #2"))
        }
        assertTrue(picker != paste && paste != drop && picker != drop)
        val failure = AttachmentRotation.failureSentence("Claude #2", "brief.md")
        assertTrue(failure.contains("Claude #2"))
        assertTrue("the failure must name the file", failure.contains("brief.md"))
    }
}
