package com.multiai.browser.data.settings

/**
 * Normalizes Arabic text for resilient in-app search:
 * strips Tashkeel diacritics & Tatweel, unifies Alef forms (أ إ آ ٱ -> ا),
 * Teh Marbuta (ة -> ه), and Alef Maksura (ى -> ي), and lowercases Latin letters.
 */
object ArabicTextNormalizer {

    private val TASHKEEL_AND_TATWEEL = Regex("[\\u064B-\\u065F\\u0670\\u0640]")

    fun normalize(input: String): String {
        if (input.isEmpty()) return ""
        val stripped = TASHKEEL_AND_TATWEEL.replace(input, "")
        val sb = StringBuilder(stripped.length)
        for (ch in stripped) {
            when (ch) {
                '\u0623', '\u0625', '\u0622', '\u0671' -> sb.append('\u0627') // Alef forms -> ا
                '\u0629' -> sb.append('\u0647') // ة -> ه
                '\u0649' -> sb.append('\u064A') // ى -> ي
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    fun containsNormalized(haystack: String, needle: String): Boolean {
        val cleanNeedle = normalize(needle).trim()
        if (cleanNeedle.isEmpty()) return true
        return normalize(haystack).contains(cleanNeedle)
    }
}
