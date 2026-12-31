package com.multiai.browser.data.settings

/**
 * Why a manual capture was started, and therefore what its Save control does.
 *
 * Reference: androidx.activity `ActivityResultRegistry.register(key, contract, callback)` together with
 * `ActivityResultContract` (androidx/activity/result/ActivityResultRegistry.kt). That is the platform's
 * own mechanism for one result arriving on behalf of several different requests: the request records
 * its key when it starts, and the registry dispatches the result to the callback that asked for it
 * instead of guessing from the button that finished it.
 *
 * A manual capture has exactly that shape. It is passive, it outlives the press that started it, and
 * the Save control that finishes it is the same control whatever was asked for. r240 records the press
 * here and dispatches on it.
 *
 * Before r240 the app assumed. Both Save bindings in `BrowserScreen` called
 * `downloadActiveTabAsMarkdown`, so a summarize press finished as a raw .md in Documents with no
 * summary anywhere, which is what he reported.
 */
enum class CaptureIntent { SUMMARIZE, HANDOFF, DOWNLOAD }

/**
 * Where the capture's Save control sends a finished capture. Pure, so the dispatch can be tested
 * without a ViewModel, a WebView or a screen.
 */
data class CaptureSaveRoute(
    /** True when the capture finishes through the summarize-and-transfer path (the target picker). */
    val openTargetPicker: Boolean,
    /** True when the capture finishes by writing the raw transcript to Documents. */
    val downloadRawTranscript: Boolean
)

object CaptureIntentRules {

    /**
     * The intent of a press that is about to extract. A transfer press opens the target picker, an
     * automatic continue carries its target of its own, and everything else is summarize-only.
     */
    fun intentFor(openTargetPicker: Boolean, autoTargetTabId: String?): CaptureIntent =
        if (openTargetPicker || autoTargetTabId != null) {
            CaptureIntent.HANDOFF
        } else {
            CaptureIntent.SUMMARIZE
        }

    /**
     * What the capture's Save does next.
     *
     * Only an explicit Download press may write a raw file. That single line is the fix: every other
     * press continues the work it started.
     */
    fun saveRoute(intent: CaptureIntent): CaptureSaveRoute = when (intent) {
        CaptureIntent.SUMMARIZE ->
            CaptureSaveRoute(openTargetPicker = false, downloadRawTranscript = false)
        CaptureIntent.HANDOFF ->
            CaptureSaveRoute(openTargetPicker = true, downloadRawTranscript = false)
        CaptureIntent.DOWNLOAD ->
            CaptureSaveRoute(openTargetPicker = false, downloadRawTranscript = true)
    }

    /**
     * Whether this run publishes the raw transcript to Documents.
     *
     * This one is a decision, not parity (his, 2026-12-22): a file in Documents is indistinguishable
     * from "it worked", so a summarize press keeps the raw transcript in the app archive only, where
     * Saved Briefs still shows it. A transfer press publishes it, because the raw file is half of what
     * the other provider is handed.
     */
    fun publishesRawTranscript(openTargetPicker: Boolean, autoTargetTabId: String?): Boolean =
        openTargetPicker || autoTargetTabId != null

    /** The capture's own item in the top-bar menu. */
    fun menuLabel(intent: CaptureIntent?): String = when (intent) {
        CaptureIntent.SUMMARIZE -> "Summarize Captured Chat"
        CaptureIntent.HANDOFF -> "Summarize & Transfer Captured Chat"
        else -> "Save Captured Chat"
    }

    /** The verb on the hint pill. Lower case because it sits mid-sentence. */
    fun hintVerb(intent: CaptureIntent?): String = when (intent) {
        CaptureIntent.SUMMARIZE, CaptureIntent.HANDOFF -> "summarize"
        else -> "save"
    }

    /** The verb for the instruction that appears when a capture starts. Sentence case. */
    fun instructionVerb(intent: CaptureIntent): String = when (intent) {
        CaptureIntent.SUMMARIZE, CaptureIntent.HANDOFF -> "Summarize"
        CaptureIntent.DOWNLOAD -> "Save"
    }
}
