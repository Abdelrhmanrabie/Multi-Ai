package com.multiai.browser.data.settings

/**
 * Bilingual string helper (English / العربية) keeping English literals intact for source-scanning invariants.
 */
enum class AppLanguage(val code: String, val label: String) {
    ENGLISH("en", "English"),
    ARABIC("ar", "العربية");

    companion object {
        fun fromCode(raw: String?): AppLanguage =
            values().firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: ENGLISH
    }
}

object AppStrings {
    fun tr(language: AppLanguage, en: String, ar: String): String =
        if (language == AppLanguage.ARABIC) ar else en
}
