package com.multiai.browser

import com.multiai.browser.data.settings.ArabicTextNormalizer
import com.multiai.browser.data.settings.PromptQueueCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch5UtilitiesTest {

    @Test
    fun arabicTextNormalizerMatchesHamzaTashkeelAndTehMarbutaVariants() {
        val text = "مُرَاجَعَةُ البَرمَجَةُ الإِلِكتْرُونِيَّةِ على الأندرويد"
        assertTrue(ArabicTextNormalizer.containsNormalized(text, "مراجعه البرمجه الالكترونيه"))
        assertTrue(ArabicTextNormalizer.containsNormalized("مقارنة شاملة للذكاء الاصطناعي", "ذكاء"))
        assertTrue(ArabicTextNormalizer.containsNormalized("إعدادات مستشفى", "اعدادات مستشفي"))
    }

    @Test
    fun promptQueueCodecRoundTripsNonBlankStepsAndTrimsWhitespace() {
        val encoded = PromptQueueCodec.encode(listOf("  Step 1  ", "", "Step 2\nwith detail", "   "))
        val decoded = PromptQueueCodec.decode(encoded)
        assertEquals(listOf("Step 1", "Step 2\nwith detail"), decoded)
        assertTrue(PromptQueueCodec.decode("broken-json").isEmpty())
    }
}
