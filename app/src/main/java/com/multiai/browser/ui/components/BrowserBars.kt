package com.multiai.browser.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.ui.graphics.vector.ImageVector
import com.multiai.browser.data.catalog.ProviderEntry
import java.net.URI

/**
 * Shared display helpers for provider badges and compact character labels.
 * Legacy top/bottom bar composables that were superseded by [AiHubStyleAppBar] have been removed.
 */
internal fun providerIcon(provider: ProviderEntry): ImageVector = when (provider.iconKey) {
    "psychology" -> Icons.Rounded.Psychology
    "auto-awesome" -> Icons.Rounded.AutoAwesome
    "search" -> Icons.Rounded.Search
    "whatshot" -> Icons.Rounded.Whatshot
    else -> Icons.Rounded.SmartToy
}

internal fun extractHost(url: String): String = try {
    URI(url).host?.removePrefix("www.") ?: url
} catch (_: Exception) {
    url
}

/**
 * Compact character count for the context pill. One decimal is enough to see the number move
 * without the pill changing width on every tick; the unit is spelled out at the call site.
 */
internal fun formatCharCount(value: Int): String {
    if (value < 1_000) return value.toString()
    val thousands = String.format(java.util.Locale.US, "%.1f", value / 1000.0)
    return thousands.removeSuffix(".0") + "k"
}
