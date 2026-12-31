package com.multiai.browser.data.catalog

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * r268: the accent colour a provider row is drawn in, taken from aihub's `generateAccentColorFromName`
 * (`utils/Helper.kt:48-70`, GPL-3.0, commit `521dd10a`).
 *
 * Their rule, ported as it is written: the hue is the name's `hashCode` modulo 360, the lightness is
 * `0.55 + ((hash / 360) % 30) / 100`, and the saturation is fixed at 0.7 through their `c` term. Two
 * providers whose names hash to the same hue get the same colour, which is theirs too.
 *
 * It hashes the **name**, not our id: two entries that share a provider family (ChatGPT and ChatGPT
 * Translate) are meant to look related, and an id is an implementation detail the user never sees.
 *
 * Returned as `#RRGGBB` so it stays data: the catalog layer has no Compose dependency, and the row parses it.
 */
object AccentColors {

    /** `#RRGGBB` for [name]. Deterministic, and pinned by a test against eight known names. */
    fun hexFromName(name: String): String {
        val hash = name.hashCode().toUInt()
        val hue = (hash % 360u).toFloat()
        val lightness = 0.55f + ((hash / 360u) % 30u).toFloat() / 100f
        return hslToHex(hue, lightness)
    }

    /**
     * Their `hslToColor`, with the same six hue bands. Compose clamps each channel to 0..1; here each channel
     * is clamped the same way and then rounded to 0..255, because a hex string is what the catalog carries.
     */
    private fun hslToHex(hue: Float, lightness: Float): String {
        val c = (1 - abs(2 * lightness - 1)) * 0.7f
        val x = c * (1 - abs((hue / 60f) % 2 - 1))
        val m = lightness - c / 2
        val (r, g, b) = when (hue.toInt()) {
            in 0..59 -> Triple(c, x, 0f)
            in 60..119 -> Triple(x, c, 0f)
            in 120..179 -> Triple(0f, c, x)
            in 180..239 -> Triple(0f, x, c)
            in 240..299 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return "#%02X%02X%02X".format(channel(r + m), channel(g + m), channel(b + m))
    }

    private fun channel(value: Float): Int = (value.coerceIn(0f, 1f) * 255f).roundToInt()
}
