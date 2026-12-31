package com.multiai.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.multiai.browser.data.catalog.ProviderFilter

/**
 * r271: their filter dialog (`ui/screens/dialogs/FilterDialog.kt:1-247`, GPL-3.0, commit `521dd10a`).
 *
 * Their shape: a dialog that is not width-constrained by the platform, a 32dp surface at 95% width capped at
 * 700dp, a title and a close button, then one chip section per dimension, then a full-width Reset. Their
 * capitalisation is kept (`chatbot` reads as `Chatbot`), because it is their label.
 *
 * The selection is applied as it is tapped, not on a confirm button: their dialog has no confirm, and a filter
 * that only takes effect on dismissal is a filter nobody can see working while they choose it.
 */
@Composable
fun ProviderFilterDialog(
    categories: List<String>,
    prices: List<String>,
    privacyOptions: List<String>,
    filter: ProviderFilter,
    onApply: (ProviderFilter) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 700.dp)
                .padding(8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Filter",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Close")
                    }
                }

                FilterSection(
                    label = "Category",
                    options = categories,
                    selected = filter.categories,
                    onSelect = { onApply(filter.copy(categories = it)) }
                )
                FilterSection(
                    label = "Price",
                    options = prices,
                    selected = filter.prices,
                    onSelect = { onApply(filter.copy(prices = it)) }
                )
                FilterSection(
                    label = "Privacy",
                    options = privacyOptions,
                    selected = filter.privacy,
                    onSelect = { onApply(filter.copy(privacy = it)) }
                )
                FilterSection(
                    label = "Login required",
                    options = listOf("Yes", "No"),
                    selected = when (filter.loginRequired) {
                        true -> setOf("Yes")
                        false -> setOf("No")
                        null -> emptySet()
                    },
                    onSelect = { picked ->
                        onApply(
                            filter.copy(
                                loginRequired = when {
                                    "Yes" in picked -> true
                                    "No" in picked -> false
                                    else -> null
                                }
                            )
                        )
                    }
                )

                Button(
                    onClick = { onApply(ProviderFilter()) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Reset filters")
                }
            }
        }
    }
}

/** Their `FilterSection`: a label and a wrapping row of chips, multi-select, empty means no restriction. */
@Composable
private fun FilterSection(
    label: String,
    options: List<String>,
    selected: Set<String>,
    onSelect: (Set<String>) -> Unit
) {
    Column(modifier = Modifier.padding(top = 16.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Their sections are a wrapping flow of chips; a Row with horizontal scroll is the smallest thing
            // that holds 171-entry category names without a FlowRow dependency.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScrollForChips(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEach { option ->
                    FilterChip(
                        selected = option in selected,
                        onClick = {
                            onSelect(if (option in selected) selected - option else selected + option)
                        },
                        label = { Text(option.replaceFirstChar { it.uppercase() }) }
                    )
                }
            }
        }
    }
}

@Composable
private fun Modifier.horizontalScrollForChips(): Modifier =
    this.horizontalScroll(rememberScrollState())
