package com.multiai.browser.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The context pill used to print `liveContextCharCount / 1000`, so a conversation of 840
 * characters showed "0k" and read as nothing being measured at all.
 */
class CharCountLabelTest {

    @Test
    fun smallCountsAreNotRoundedAwayToZero() {
        assertEquals("0", formatCharCount(0))
        assertEquals("1", formatCharCount(1))
        assertEquals("840", formatCharCount(840))
        assertEquals("999", formatCharCount(999))
    }

    @Test
    fun thousandsKeepOneDecimalAndDropATrailingZero() {
        assertEquals("1k", formatCharCount(1_000))
        assertEquals("12.3k", formatCharCount(12_345))
        assertEquals("25k", formatCharCount(25_000))
        assertEquals("123.5k", formatCharCount(123_456))
    }
}
