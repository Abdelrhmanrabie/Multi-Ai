package com.multiai.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.catalog.AccentColors
import com.multiai.browser.data.catalog.ProviderEntry
import com.multiai.browser.data.catalog.ProviderFilter
import com.multiai.browser.data.catalog.ProviderManageModel
import com.multiai.browser.data.catalog.ProviderManagement
import com.multiai.browser.ui.components.ProviderFilterDialog

/**
 * r273: their manage screen (`ui/screens/ManageAiServicesScreen.kt`, GPL-3.0, commit `521dd10a`).
 *
 * Their shape, kept: a header with search, reorder and filter; a list of cards where the switch is the only
 * control in the resting state; a tap opens the details; reorder is a mode with its own bottom bar, because a
 * drag handle on a list of 171 rows is a gesture nobody lands on the first time.
 *
 * Two departures, both on purpose:
 *
 *  * **A disabled service keeps its row, its place and its colour.** Theirs dims it to
 *    `surfaceContainerLowest` with an outline; this one does the same and additionally says "off" in the row,
 *    because this list is 171 rows long and a dimmed card halfway down is easy to scroll past and read as gone.
 *  * **No "Request new AI" button.** Theirs opens a form that files a request to their repo. We have no such
 *    endpoint, and a button that does nothing is the thing this rebuild exists to remove.
 *
 * The summary line at the top is also ours: it states the count out loud ("171 services · 168 on · 3 off") and
 * offers the way back ("Turn all on"), so switching something off can never be a one-way door.
 */
@Composable
fun ProviderManageScreen(
    model: ProviderManageModel,
    onBack: () -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onMove: (String, Int) -> Unit,
    onEnableAll: () -> Unit,
    onResetOrder: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isSearching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var isReorderMode by rememberSaveable { mutableStateOf(false) }
    var selectedForReorder by rememberSaveable { mutableStateOf<String?>(null) }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(ProviderFilter()) }

    val visible = remember(model, query, filter) {
        val needle = query.trim()
        model.providers
            .filter { filter.matches(it, isFavourite = it.id in model.favourites) }
            .filter { needle.isEmpty() || it.label.contains(needle, ignoreCase = true) }
    }
    val filterCount = filter.activeCount(query)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to settings"
                            )
                        }
                        Text(
                            text = "Manage AI services",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!isReorderMode) {
                            IconButton(onClick = { isSearching = !isSearching; if (!isSearching) query = "" }) {
                                Icon(
                                    if (isSearching) Icons.Rounded.Close else Icons.Rounded.Search,
                                    contentDescription = if (isSearching) "Close search" else "Search services"
                                )
                            }
                            IconButton(onClick = { showFilterDialog = true }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.FilterList, contentDescription = "Filter services")
                                    if (filterCount > 0) {
                                        Text(
                                            text = filterCount.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(onClick = {
                            isReorderMode = !isReorderMode
                            selectedForReorder = null
                            if (isReorderMode) {
                                isSearching = false
                                query = ""
                            }
                        }) {
                            Icon(
                                Icons.Rounded.SwapVert,
                                contentDescription = if (isReorderMode) "Finish reordering" else "Reorder services",
                                tint = if (isReorderMode) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                    if (isSearching && !isReorderMode) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            placeholder = { Text("Search services") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        },
        bottomBar = {
            if (isReorderMode) {
                ReorderBar(
                    selectedName = selectedForReorder?.let { id -> model.providers.firstOrNull { it.id == id }?.label },
                    canMoveUp = selectedForReorder?.let { id ->
                        visible.indexOfFirst { it.id == id } > 0
                    } ?: false,
                    canMoveDown = selectedForReorder?.let { id ->
                        val index = visible.indexOfFirst { it.id == id }
                        index >= 0 && index < visible.lastIndex
                    } ?: false,
                    onMoveUp = { selectedForReorder?.let { onMove(it, -1) } },
                    onMoveDown = { selectedForReorder?.let { onMove(it, 1) } },
                    onClear = { selectedForReorder = null }
                )
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "summary") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = summaryLine(model),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (model.disabledCount > 0) {
                        TextButton(onClick = onEnableAll) { Text("Turn all on") }
                    }
                    if (model.serviceOrder.isNotEmpty()) {
                        TextButton(onClick = onResetOrder) { Text("Reset to the catalog order") }
                    }
                    if (isReorderMode) {
                        Text(
                            text = "Tap a service, then move it with the arrows below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (visible.isEmpty()) {
                item(key = "empty") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (query.isBlank()) {
                                "No service matches these filters."
                            } else {
                                "No service matches \"$query\"."
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        TextButton(onClick = { filter = ProviderFilter(); query = "" }) {
                            Text("Clear search and filters")
                        }
                    }
                }
            }

            items(visible, key = { it.id }) { entry ->
                ManageServiceCard(
                    entry = entry,
                    selectorLabel = model.selectorLabel(entry.id),
                    isEnabled = model.isEnabled(entry.id),
                    canToggle = ProviderManagement.canDisable(
                        model.enabledIds,
                        model.providers.map { it.id },
                        entry.id
                    ),
                    isFavourite = entry.id in model.favourites,
                    isExpanded = expandedId == entry.id && !isReorderMode,
                    isSelectedForReorder = selectedForReorder == entry.id,
                    isReorderMode = isReorderMode,
                    onToggleEnabled = { on -> onToggleEnabled(entry.id, on) },
                    onClick = {
                        if (isReorderMode) {
                            selectedForReorder = if (selectedForReorder == entry.id) null else entry.id
                        } else {
                            expandedId = if (expandedId == entry.id) null else entry.id
                        }
                    }
                )
            }
        }
    }

    if (showFilterDialog) {
        ProviderFilterDialog(
            categories = ProviderFilter.categoryOptions(model.providers),
            prices = ProviderFilter.priceOptions(model.providers),
            privacyOptions = ProviderFilter.privacyOptions(model.providers),
            filter = filter,
            onApply = { filter = it; showFilterDialog = false },
            onDismiss = { showFilterDialog = false }
        )
    }
}

private fun summaryLine(model: ProviderManageModel): String {
    val base = "${model.totalCount} services · ${model.enabledCount} on"
    return if (model.disabledCount > 0) "$base · ${model.disabledCount} off" else base
}

/** One service: their card grammar, with the off state said in words as well as in colour. */
@Composable
private fun ManageServiceCard(
    entry: ProviderEntry,
    selectorLabel: String,
    isEnabled: Boolean,
    canToggle: Boolean,
    isFavourite: Boolean,
    isExpanded: Boolean,
    isSelectedForReorder: Boolean,
    isReorderMode: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val accent = remember(entry.id) {
        runCatching { Color(android.graphics.Color.parseColor(AccentColors.hexFromName(entry.label))) }
            .getOrDefault(Color(0xFF6750A4))
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isEnabled) {
                accent.copy(alpha = 0.12f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLowest
            }
        ),
        border = when {
            isSelectedForReorder -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            !isEnabled -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            else -> BorderStroke(1.dp, accent.copy(alpha = 0.3f))
        },
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = entry.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (isEnabled) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isFavourite) {
                            Icon(
                                Icons.Rounded.Star,
                                contentDescription = "Favourite",
                                tint = accent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        if (!isEnabled) {
                            Text(
                                text = "off",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = if (entry.group.isBlank()) "uncategorised" else entry.group,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!isReorderMode) {
                    Switch(
                        checked = isEnabled,
                        onCheckedChange = { on -> if (canToggle || on) onToggleEnabled(on) },
                        enabled = canToggle || !isEnabled
                    )
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.3f),
                            RoundedCornerShape(14.dp)
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DetailLine("Pricing", entry.pricing)
                    DetailLine("Privacy", entry.privacy)
                    DetailLine("Login required", if (entry.loginRequired) "Yes" else "No")
                    if (entry.bestFor.isNotEmpty()) {
                        DetailLine("Best for", entry.bestFor.joinToString(", "))
                    }
                    DetailLine("Website", entry.url)
                    // r289: a capability nobody can see is not a feature. A provider read with the generic
                    // selector set says so here, next to everything else the screen knows about it.
                    DetailLine("Selectors", selectorLabel)
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Their reorder bar: the selected service's name, and the two arrows that move it. */
@Composable
private fun ReorderBar(
    selectedName: String?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onClear: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 8.dp,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (selectedName != null) {
                Text(
                    text = selectedName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onClear() }
                )
                IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move up")
                }
                IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move down")
                }
            } else {
                Text(
                    text = "Select a service to move it",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
