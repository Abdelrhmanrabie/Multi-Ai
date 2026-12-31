package com.multiai.browser

import com.multiai.browser.scraper.CaptureControl
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * r365: the stop control's word, as values.
 *
 * r364 chose it inline in the Compose tree, where no test could see it. It is a function now, and the two states are
 * the two strings the person actually reads.
 */
class CaptureControlTest {

    @Test
    fun anEndpointReadShowsCancel() {
        // The read has no deadline, so this control is the only thing that ends it: the word has to say so.
        assertEquals("Cancel", CaptureControl.stopButtonLabel(isExtracting = true, isManualCaptureActive = false))
        assertEquals("Cancel", CaptureControl.CANCEL_LABEL)
    }

    @Test
    fun everythingElseShowsStop() {
        // The hand-driven scroll capture has its own X on the pill; compressing and injecting a handoff capture
        // nothing, so the control just stops them.
        assertEquals("Stop", CaptureControl.stopButtonLabel(isExtracting = true, isManualCaptureActive = true))
        assertEquals("Stop", CaptureControl.stopButtonLabel(isExtracting = false, isManualCaptureActive = false))
        assertEquals("Stop", CaptureControl.stopButtonLabel(isExtracting = false, isManualCaptureActive = true))
        assertEquals("Stop", CaptureControl.STOP_LABEL)
    }
}
