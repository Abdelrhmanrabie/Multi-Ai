package com.multiai.browser

import com.multiai.browser.data.share.NoShareHost
import com.multiai.browser.data.share.ShareDestination
import com.multiai.browser.data.share.ShareDocument
import com.multiai.browser.data.share.ShareGateResult
import com.multiai.browser.data.share.ShareRules
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r355: the share confirm, the gate, and the upload that has no host.
 *
 * The rule the round is built on is in [ShareRules.gate]: off by default, no host, no confirm, no second copy -
 * and each of those is a sentence, so a refused share explains itself instead of doing nothing.
 */
class ShareRulesTest {

    private val document = ShareDocument.of(
        title = "Why is the sky blue",
        providerLabel = "ChatGPT",
        sourceUrl = "https://chatgpt.com/c/1",
        text = "User: why is the sky blue?\n\nAssistant: because of Rayleigh scattering."
    )

    private val host = ShareDestination(name = "example-host.test", linkTemplate = "https://example-host.test/s/{id}")

    @Test
    fun theConfirmNamesTheConversationTheAmountAndWhereItGoes() {
        val sentence = ShareRules.confirmSentence(document, host)
        assertTrue(sentence.contains("\"Why is the sky blue\""))
        assertTrue(sentence.contains("ChatGPT"))
        // The counts come from the text itself, so the sentence cannot drift from the payload.
        assertTrue(sentence.contains(document.characters.toString() + " characters"))
        assertTrue(sentence.contains(document.bytes.toString() + " bytes"))
        assertTrue(sentence.contains("example-host.test"))
        assertTrue("the word public must be there", sentence.contains("public"))
        assertEquals(document.text.length, document.characters)
        assertEquals(document.text.toByteArray(Charsets.UTF_8).size, document.bytes)
    }

    @Test
    fun withNoHostTheConfirmSaysNothingWillBeUploaded() {
        val sentence = ShareRules.confirmSentence(document, ShareDestination.NONE)
        assertTrue(sentence.contains(ShareRules.NO_HOST_SENTENCE))
        assertTrue(ShareRules.NO_HOST_SENTENCE.contains("nothing will be uploaded"))
        assertFalse(ShareDestination.NONE.configured)
        assertNull(ShareRules.linkFor(ShareDestination.NONE, "abc"))
    }

    @Test
    fun sharingOffIsRefusedBeforeAnythingElse() {
        // Off wins over every other condition, because it is the promise the setting makes.
        assertEquals(
            "Sharing is off. Turn it on in Settings before sharing a conversation.",
            (ShareRules.gate(false, true, document, host, null) as ShareGateResult.Refused).reason
        )
    }

    @Test
    fun noConfirmMeansNoUpload() {
        assertEquals(
            "Nothing is uploaded until you answer the confirm with yes.",
            (ShareRules.gate(true, false, document, host, null) as ShareGateResult.Refused).reason
        )
    }

    @Test
    fun noHostIsRefusedWithTheSameSentenceTheScreenShows() {
        val reason = (ShareRules.gate(true, true, document, ShareDestination.NONE, null) as ShareGateResult.Refused).reason
        assertEquals(ShareRules.NO_HOST_SENTENCE, reason)
    }

    @Test
    fun theSameConversationIsNeverSharedTwice() {
        val at = 1_700_000_000_000L
        val reason = (ShareRules.gate(true, true, document, host, at) as ShareGateResult.Refused).reason
        assertEquals(
            "This conversation was already shared on " + ShareRules.dateLabel(at) +
                ", and sharing it again would make a second public copy.",
            reason
        )
        // And the allowed case, with a host and no earlier copy.
        assertTrue(ShareRules.gate(true, true, document, host, null) is ShareGateResult.Allowed)
    }

    @Test
    fun theFingerprintIsTheTextsOwnIdentity() {
        val same = ShareDocument.of("another title", "Claude", "https://claude.ai/x", document.text)
        assertEquals(document.fingerprint, same.fingerprint)
        val different = ShareDocument.of("t", "Claude", "https://claude.ai/x", document.text + " ")
        assertTrue(document.fingerprint != different.fingerprint)
        assertEquals(64, document.fingerprint.length)
    }

    @Test
    fun theLinkComesFromTheHostsOwnTemplate() {
        assertEquals("https://example-host.test/s/abc123", ShareRules.linkFor(host, "abc123"))
    }

    @Test
    fun theUploadWithNoHostFailsWithAReason() = runBlocking {
        val result = NoShareHost.upload(document, ShareDestination.NONE)
        assertTrue(result.isFailure)
        assertEquals(ShareRules.NO_HOST_SENTENCE, result.exceptionOrNull()?.localizedMessage)
    }
}
