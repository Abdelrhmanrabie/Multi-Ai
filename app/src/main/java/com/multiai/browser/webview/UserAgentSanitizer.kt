package com.multiai.browser.webview

import android.os.Build

/**
 * Produces the reduced Chrome Mobile User-Agent that Chrome itself sends.
 *
 * Google OAuth (`accounts.google.com`) blocks embedded WebViews that expose `; wv` in their
 * User-Agent header with `Error 403: disallowed_useragent`, so the `wv` token has to go.
 *
 * The rest of the string is normalised rather than copied, which is what DuckDuckGo does: the
 * platform block is frozen to `Linux; Android 10; K`, the Chrome build is zeroed to
 * `major.0.0.0`, and `Version/x.y` is dropped. The result is byte-identical across every device
 * that runs the same Chrome major version, so it identifies the browser far less than the stock
 * WebView string, which carries the real Android release, the real device model and the exact
 * Chrome build. Per-site exceptions live in [com.multiai.browser.scraper.UserAgentExceptionsRepository].
 */
object UserAgentSanitizer {

    private const val FALLBACK_CHROME_VERSION = "131.0.0.0"
    private const val FALLBACK_CHROME_MAJOR = "131"

    /** Chrome on Android sends this exact platform block; anything more specific is a fingerprint. */
    private const val FROZEN_PLATFORM = "Linux; Android 10; K"

    private val CONTROL_CHARS_REGEX = Regex("[\\u0000\\r\\n]")
    private val WV_SEGMENT_REGEX = Regex(";\\s*wv(?=\\s*[;)])", RegexOption.IGNORE_CASE)
    private val WV_LEADING_REGEX = Regex("\\(\\s*wv\\s*;\\s*", RegexOption.IGNORE_CASE)
    private val WV_SOLO_REGEX = Regex("\\(\\s*wv\\s*\\)", RegexOption.IGNORE_CASE)
    private val VERSION_TOKEN_REGEX = Regex("\\s+Version/\\d+(?:\\.\\d+)*", RegexOption.IGNORE_CASE)
    private val CHROME_VERSION_REGEX = Regex("Chrome/(\\d+\\.\\d+\\.\\d+\\.\\d+)")
    private val CHROME_MAJOR_REGEX = Regex("Chrome/(\\d+)")
    private val CHROME_BUILD_REGEX = Regex("Chrome/\\d+(?:\\.\\d+){0,3}")
    private val ENGINE_TAIL_REGEX = Regex("AppleWebKit/\\S+ \\(KHTML, like Gecko\\).*$")

    fun stripControlCharacters(value: String): String =
        value.replace(CONTROL_CHARS_REGEX, "")

    /**
     * Builds the reduced Chrome Mobile User-Agent. [androidRelease] and [deviceModel] are kept in
     * the signature so existing callers compile, but they are deliberately not used: the platform
     * block is frozen, which is the point of the normalisation.
     */
    @Suppress("UNUSED_PARAMETER")
    fun toChromeMobileUserAgent(
        rawDefaultUserAgent: String?,
        androidRelease: String = Build.VERSION.RELEASE ?: "14",
        deviceModel: String = Build.MODEL ?: "Pixel 8"
    ): String {
        val sanitizedInput = rawDefaultUserAgent?.let(::stripControlCharacters)?.trim()
        val chromeMajor = sanitizedInput
            ?.let { CHROME_MAJOR_REGEX.find(it)?.groupValues?.getOrNull(1) }
            ?: FALLBACK_CHROME_MAJOR

        // Keep the WebKit engine tail from the device so the string stays consistent with the
        // engine actually rendering the page, but zero the Chrome build and drop Version/x.y.
        val engineTail = sanitizedInput
            ?.let { ENGINE_TAIL_REGEX.find(it)?.value }
            ?.replace(CHROME_BUILD_REGEX, "Chrome/$chromeMajor.0.0.0")
            ?.replace(VERSION_TOKEN_REGEX, "")
            ?.replace(Regex("\\s{2,}"), " ")
            ?.trim()
            ?.takeIf { it.startsWith("AppleWebKit/") && it.contains("Mobile Safari/", ignoreCase = true) }
            ?: "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeMajor.0.0.0 Mobile Safari/537.36"

        return "Mozilla/5.0 ($FROZEN_PLATFORM) $engineTail"
    }

    fun resolveUserAgent(
        rawDefaultUserAgent: String?,
        desktopMode: Boolean,
        androidRelease: String = Build.VERSION.RELEASE ?: "14",
        deviceModel: String = Build.MODEL ?: "Pixel 8"
    ): String {
        return if (desktopMode) {
            toDesktopChromeUserAgent(rawDefaultUserAgent)
        } else {
            toChromeMobileUserAgent(rawDefaultUserAgent, androidRelease, deviceModel)
        }
    }

    fun toDesktopChromeUserAgent(rawDefaultUserAgent: String?): String {
        val sanitizedInput = rawDefaultUserAgent?.let(::stripControlCharacters)
        val detectedChrome = sanitizedInput
            ?.let { CHROME_VERSION_REGEX.find(it)?.groupValues?.getOrNull(1) }
            ?: FALLBACK_CHROME_VERSION
        return "Mozilla/5.0 (X11; Linux x86_64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$detectedChrome Safari/537.36"
    }

    fun containsWvToken(userAgent: String): Boolean {
        return Regex("(?:^|[\\s(;])wv(?=[\\s);]|$)", RegexOption.IGNORE_CASE)
            .containsMatchIn(userAgent)
    }

}
