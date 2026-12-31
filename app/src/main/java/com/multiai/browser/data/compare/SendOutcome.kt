package com.multiai.browser.data.compare

/**
 * r354: what one send did, with the reason when it did not.
 *
 * The fan-out send used to answer true or false, and a false had no text: the compare pane would have had to
 * print "failed" under one side and leave the person to guess. This is the same send with its own answer, and
 * every refusal it can produce is a sentence (`BrowserViewModel.sendPromptToTabOutcome`).
 */
sealed interface SendOutcome {

    /** The text was in the composer, it survived the read-back, and the site's own send button took it. */
    object Sent : SendOutcome

    /** The send did not happen, and [reason] is why - shown under that side instead of an empty pane. */
    data class Failed(val reason: String) : SendOutcome
}
