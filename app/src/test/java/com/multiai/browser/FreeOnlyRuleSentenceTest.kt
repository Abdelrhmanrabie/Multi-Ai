package com.multiai.browser

import com.multiai.browser.data.settings.CompressionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r334: the free-only switch says the rule the code applies.
 *
 * The switch's description used to name one of the three rules `freeOnlyRefusal` applies, and not the surprising
 * one - an endpoint matching no preset is refused because its price is unknown. These tests pin the sentence and
 * the rule together, so the two cannot drift apart.
 */
class FreeOnlyRuleSentenceTest {

    @Test
    fun theSentenceNamesAllThreeRules() {
        val sentence = CompressionSettings.freeOnlyRuleSentence()
        assertTrue("on-device hosts are allowed: $sentence", sentence.contains("this device"))
        assertTrue("localhost is named", sentence.contains("localhost"))
        assertTrue("127.x is named", sentence.contains("127.x"))
        assertTrue("the emulator host is named", sentence.contains("10.0.2.2"))
        assertTrue("a free-tier preset is allowed", sentence.contains("preset marked free tier"))
        assertTrue("an unmatched endpoint is refused", sentence.contains("matches no preset is refused"))
        assertTrue("and the reason is stated", sentence.contains("price is unknown"))
    }

    @Test
    fun theRuleTheSentenceDescribesIsTheRuleTheCodeApplies() {
        assertNull("loopback is allowed", CompressionSettings.freeOnlyRefusal("http://127.0.0.1:11434/v1", true))
        assertNull("the emulator host is allowed", CompressionSettings.freeOnlyRefusal("http://10.0.2.2:1234/v1", true))
        assertNotNull(
            "a LAN address matches no preset, so it is refused - the rule the sentence now names",
            CompressionSettings.freeOnlyRefusal("http://192.168.1.5:11434/v1", true)
        )
        assertNull("the mode off refuses nothing", CompressionSettings.freeOnlyRefusal("http://192.168.1.5:1/v1", false))
    }

    @Test
    fun theRefusalSentenceStillNamesTheProvider() {
        val refusal = CompressionSettings.freeOnlyRefusal("https://api.example.invalid/v1", true)
        assertNotNull(refusal)
        assertTrue("the refusal names what it refused: $refusal", refusal!!.contains("api.example.invalid"))
        assertTrue(refusal.contains("Free-only mode is on"))
    }

    @Test
    fun theSwitchUsesThatSentenceRatherThanItsOwnCopy() {
        // A copy is the defect this round fixes: the screen's text must come from the rule's own sentence.
        var dir: java.io.File? = java.io.File(System.getProperty("user.dir")).absoluteFile
        var source: java.io.File? = null
        while (dir != null && source == null) {
            val candidate = java.io.File(dir, "app/src/main/java/com/multiai/browser/ui/SettingsScreen.kt")
            if (candidate.isFile) source = candidate
            dir = dir.parentFile
        }
        assertTrue("SettingsScreen.kt must be found from the working directory", source != null)
        val text = source!!.readText().replace(Regex("\\s+"), " ")
        assertTrue(
            "the switch's description must call freeOnlyRuleSentence()",
            text.contains("CompressionSettings.freeOnlyRuleSentence()")
        )
        assertTrue(
            "and must no longer carry its own copy of the old sentence",
            !text.contains("Refuses to send a request to a provider that is not free. Local models on this device")
        )
    }
}
