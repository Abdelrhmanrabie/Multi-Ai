package com.multiai.browser

import com.multiai.browser.data.share.IncomingIntentRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r419: external prompt hand-offs (Process Text, Share sheet) and the stale re-hand-off guard.
 *
 * A recreated Activity gets its original launch Intent again. Without the saved-state guard, every
 * recreation overwrote the Quick Send draft with old shared text and reopened the bar.
 */
class R419IncomingIntentTest {

    @Test
    fun processTextIsTrimmedAndBlankTextIsIgnored() {
        assertEquals(
            "Explain this",
            IncomingIntentRules.promptText(
                action = IncomingIntentRules.ACTION_PROCESS_TEXT,
                subject = null,
                text = null,
                processText = "  Explain this \n"
            )
        )
        assertNull(
            IncomingIntentRules.promptText(
                action = IncomingIntentRules.ACTION_PROCESS_TEXT,
                subject = null,
                text = null,
                processText = "   \n"
            )
        )
        assertNull(
            IncomingIntentRules.promptText(
                action = IncomingIntentRules.ACTION_PROCESS_TEXT,
                subject = "ignored subject",
                text = "ignored text",
                processText = null
            )
        )
    }

    @Test
    fun shareKeepsSubjectThenTextWithABlankLineAndWorksWithCharSequences() {
        assertEquals(
            "Title\n\nBody text",
            IncomingIntentRules.promptText(
                action = IncomingIntentRules.ACTION_SEND,
                subject = " Title ",
                text = " Body text ",
                processText = null
            )
        )
        assertEquals(
            "Body only",
            IncomingIntentRules.promptText(
                action = IncomingIntentRules.ACTION_SEND,
                subject = "   ",
                text = StringBuilder("Body only"),
                processText = null
            )
        )
        assertEquals(
            "Subject only",
            IncomingIntentRules.promptText(
                action = IncomingIntentRules.ACTION_SEND,
                subject = "Subject only",
                text = null,
                processText = null
            )
        )
        assertNull(
            IncomingIntentRules.promptText(
                action = IncomingIntentRules.ACTION_SEND,
                subject = " ",
                text = "\n",
                processText = "process text is not used for SEND"
            )
        )
    }

    @Test
    fun otherActionsCarryNoPrompt() {
        assertNull(
            IncomingIntentRules.promptText(
                action = IncomingIntentRules.ACTION_SHORTCUT_QUICK_SEND,
                subject = "s",
                text = "t",
                processText = "p"
            )
        )
        assertNull(
            IncomingIntentRules.promptText(
                action = null,
                subject = "s",
                text = "t",
                processText = "p"
            )
        )
    }

    @Test
    fun onlyAFreshCreateConsumesTheLaunchIntent() {
        assertTrue(IncomingIntentRules.shouldHandleOnCreate(hasSavedInstanceState = false))
        assertFalse(IncomingIntentRules.shouldHandleOnCreate(hasSavedInstanceState = true))
    }

    @Test
    fun activityUsesTheGuardAndTheSharedExtractionRule() {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        var source = ""
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/multiai/browser/MainActivity.kt")
            if (candidate.isFile) {
                source = candidate.readText().replace("\r\n", "\n")
                break
            }
            dir = dir.parentFile
        }
        assertTrue("MainActivity.kt must be readable", source.isNotEmpty())
        assertTrue(source.contains("if (IncomingIntentRules.shouldHandleOnCreate(savedInstanceState != null))"))
        assertTrue(source.contains("IncomingIntentRules.promptText("))
        assertFalse(source.contains("intent.getStringExtra(Intent.EXTRA_TEXT)"))
        assertTrue(source.contains("intent.getCharSequenceExtra(Intent.EXTRA_TEXT)"))
        assertTrue(source.contains("IncomingIntentRules.ACTION_PROCESS_TEXT ->"))
        assertTrue(source.contains("IncomingIntentRules.ACTION_SEND ->"))
        assertTrue(source.contains("onNewIntent(intent: Intent)"))
        assertTrue(source.contains("handleIncomingIntent(intent)"))
    }
}
