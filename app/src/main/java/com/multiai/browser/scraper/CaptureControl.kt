package com.multiai.browser.scraper

/**
 * r365: which word the progress banner's stop control wears.
 *
 * r364 gave the endpoint read a Cancel button, because it has no deadline and the button is the only thing that ends
 * it. The label was chosen inline in the Compose tree (`Text(if (cancellingEndpointRead) "Cancel" else "Stop")`),
 * which is a decision no test could see. It is a function here, so the two states are two values a test asserts, and
 * the screen keeps only the wiring.
 */
object CaptureControl {

    /** While an endpoint read runs, the control cancels the read. */
    const val CANCEL_LABEL = "Cancel"

    /** For compressing and for injecting a handoff, nothing is being captured, so the control just stops it. */
    const val STOP_LABEL = "Stop"

    /**
     * "Cancel" only while a capture is running and it is not the hand-driven scroll capture - that one has its own
     * X on the pill, and the banner's control there would be a second stop button for the same thing.
     */
    fun stopButtonLabel(isExtracting: Boolean, isManualCaptureActive: Boolean): String =
        if (isExtracting && !isManualCaptureActive) CANCEL_LABEL else STOP_LABEL
}
