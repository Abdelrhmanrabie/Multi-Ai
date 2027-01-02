package com.multiai.browser.data.share

/**
 * r419: rules for a prompt arriving from another app (Process Text, Share sheet) or an app shortcut.
 *
 * The rules are pure so the handling is testable without an Activity, and they carry one guard that matters:
 * a recreated Activity receives the same launch Intent again. Re-running the hand-off would overwrite the
 * Quick Send draft the person was editing with old shared text, so onCreate only handles an Intent on a fresh
 * launch; `onNewIntent` still handles every genuinely new share.
 */
object IncomingIntentRules {

    const val ACTION_PROCESS_TEXT = "android.intent.action.PROCESS_TEXT"
    const val ACTION_SEND = "android.intent.action.SEND"

    const val ACTION_SHORTCUT_QUICK_SEND = "com.multiai.browser.SHORTCUT_QUICK_SEND"
    const val ACTION_SHORTCUT_COMPARE = "com.multiai.browser.SHORTCUT_COMPARE"
    const val ACTION_SHORTCUT_QUEUE = "com.multiai.browser.SHORTCUT_QUEUE"
    const val ACTION_SHORTCUT_BOOKMARKS = "com.multiai.browser.SHORTCUT_BOOKMARKS"

    /** Only a freshly created Activity should consume its launch Intent; a restored one already did. */
    fun shouldHandleOnCreate(hasSavedInstanceState: Boolean): Boolean = !hasSavedInstanceState

    /**
     * The prompt text a hand-off action carries, or null when it carries nothing usable.
     *
     * Subject and text are kept in that order with a blank line between them, matching what the first version
     * of the Share sheet handler did, and both accept CharSequence so a sender using a Spanned string is read
     * instead of being dropped.
     */
    fun promptText(
        action: String?,
        subject: CharSequence?,
        text: CharSequence?,
        processText: CharSequence?
    ): String? {
        return when (action) {
            ACTION_PROCESS_TEXT -> processText?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ACTION_SEND -> {
                val cleanSubject = subject?.toString()?.trim().orEmpty()
                val cleanText = text?.toString()?.trim().orEmpty()
                listOf(cleanSubject, cleanText)
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
                    .takeIf { it.isNotBlank() }
            }
            else -> null
        }
    }
}
