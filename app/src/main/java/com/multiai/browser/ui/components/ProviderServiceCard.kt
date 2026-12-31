package com.multiai.browser.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiai.browser.data.catalog.AccentColors
import com.multiai.browser.data.catalog.ProviderDot
import com.multiai.browser.data.catalog.ProviderRow

/**
 * r270: one provider row, built to aihub's measurements (`ui/components/NavigationDrawerContent.kt:661-751`, GPL-3.0,
 * commit `521dd10a`).
 *
 * Their row, exactly: a card with 16dp corners, a 6x40dp gradient bar in the provider's accent, a 10dp status
 * dot, the name in bodyLarge semibold, and the star on the right. No icon, no logo, no subtitle, no
 * description, and no pricing or privacy text: their card prints the name and those four elements, and the four
 * fields live in the filter dialog. Adding them here would be a deviation he did not ask for.
 *
 * Accent from [AccentColors], which is their `generateAccentColorFromName`: the colour comes from the name, not
 * from a hand-picked hex per provider.
 *
 * Their dot has four states and ours has six. The two extra ones are mapped, not invented (see the round's
 * report): BUSY draws as their loading orange, COOLING_DOWN as their error red. The cooldown countdown lives in
 * the overflow's Provider status, because their row has nowhere to put a line of text.
 */
@Composable
fun ProviderServiceCard(
    row: ProviderRow,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onToggleFavourite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = accentOf(row)
    val colorScheme = MaterialTheme.colorScheme

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (isSelected) 4.dp else 1.dp,
            pressedElevation = 4.dp
        ),
        border = BorderStroke(
            width = 1.5.dp,
            color = if (isSelected) accent else colorScheme.outlineVariant.copy(alpha = 0.2f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(6.dp)
                    .height(40.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(accent, accent.copy(alpha = 0.5f))
                        )
                    )
            )

            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dotColor(row.dot))
                    // The dot is the only thing on the row that speaks, so it has to speak to a screen reader
                    // too: without this, "cooling down" and "last load failed" are the same grey to it.
                    .semantics { contentDescription = dotDescription(row.dot) }
            )

            Text(
                text = row.entry.label,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp
                ),
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            // r390: said where the provider is chosen. Twenty-two of the 172 catalogue entries have no selector
            // profile of their own - music, voice, video and image generators, translators - so a capture on them
            // runs on the generic selectors and may come back with nothing. The person learns that here, before
            // they open the tab and try, rather than from an empty file afterwards.
            if (!row.entry.hasOwnProfile()) {
                Text(
                    text = "no capture profile",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (row.isFavourite) accent.copy(alpha = 0.15f) else Color.Transparent
                    )
            ) {
                IconButton(onClick = onToggleFavourite, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (row.isFavourite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (row.isFavourite) {
                            "Remove ${row.entry.label} from favourites"
                        } else {
                            "Add ${row.entry.label} to favourites"
                        },
                        tint = if (row.isFavourite) {
                            Color(0xFFFFB300)
                        } else {
                            colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        },
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

/** Their four dot colours, with our two extra states mapped onto the nearest of them. */
private fun dotColor(dot: ProviderDot): Color = when (dot) {
    ProviderDot.LOADING, ProviderDot.BUSY -> Color(0xFFFFA726)
    ProviderDot.ERROR, ProviderDot.COOLING_DOWN -> Color(0xFFEF5350)
    ProviderDot.READY -> Color(0xFF66BB6A)
    ProviderDot.IDLE -> Color.Gray
}

private fun dotDescription(dot: ProviderDot): String = when (dot) {
    ProviderDot.LOADING -> "Loading"
    ProviderDot.BUSY -> "A run is in progress"
    ProviderDot.ERROR -> "Last load failed"
    ProviderDot.COOLING_DOWN -> "Resting after a refusal; the countdown is in Provider status"
    ProviderDot.READY -> "Open"
    ProviderDot.IDLE -> "Not open"
}

private fun accentOf(row: ProviderRow): Color =
    runCatching { Color(android.graphics.Color.parseColor(AccentColors.hexFromName(row.entry.label))) }
        .getOrDefault(Color(0xFF475569))
