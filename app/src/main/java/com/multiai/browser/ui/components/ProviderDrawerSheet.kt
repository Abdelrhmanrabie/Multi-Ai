package com.multiai.browser.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiai.browser.data.catalog.ProviderDrawerModel
import com.multiai.browser.data.catalog.ProviderFilter
import com.multiai.browser.data.catalog.ProviderRow

/**
 * r260: the provider drawer.
 *
 * The shape is aihub's drawer (GPL-3.0, `ui/components/NavigationDrawerContent.kt`): search at the top, a
 * favourites shelf, a recent shelf, then the body grouped by category — with our own additions kept rather than
 * flattened away: the per-provider status dot, the favourite star, and the note about providers this build
 * cannot open yet.
 *
 * This composable decides nothing. Every list it draws comes from [ProviderDrawerModel], which the view model
 * builds through `ProviderCatalogLoader.arrange`, so the ordering has one implementation and the screen cannot
 * drift from it.
 */
@Composable
fun ProviderDrawerSheet(
    model: ProviderDrawerModel?,
    query: String,
    onQueryChange: (String) -> Unit,
    /** r271: their four filter dimensions and the callback that applies them. */
    filter: ProviderFilter = ProviderFilter(),
    onFilterChange: (ProviderFilter) -> Unit = {},
    onOpenProvider: (String) -> Unit,
    onToggleFavourite: (String) -> Unit,
    onClose: () -> Unit,
    /** r270: which provider the surface is showing, so their card can raise its border and elevation. */
    selectedProviderId: String? = null,
    modifier: Modifier = Modifier
) {
    // r393: 320dp on a phone that is 360dp wide leaves 40dp of scrim, which reads as the sheet being the page
    // rather than laid over it. A sheet that keeps a visible strip of dimmed page beside it is the difference he
    // asked for, so the width gives way on a narrow screen and stays 320dp where there is room.
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val sheetWidth = if (screenWidth * 0.86f < 320.dp) screenWidth * 0.86f else 320.dp
    ModalDrawerSheet(modifier = modifier.width(sheetWidth)) {
        Column(modifier = Modifier.fillMaxHeight()) {
            // r271: their header. App name, search toggle, filter with the active count. The close button is
            // ours and stays until the shell replaces this sheet with a real navigation drawer, which is
            // dismissed by back and by the scrim.
            var showFilterDialog by remember { mutableStateOf(false) }
            var showSearchField by remember { mutableStateOf(query.isNotBlank()) }
            val activeFilterCount = filter.activeCount(query)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 8.dp, top = 20.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "MultiAI",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { showSearchField = !showSearchField }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                BadgedBox(
                    badge = {
                        if (activeFilterCount > 0) {
                            Badge(containerColor = MaterialTheme.colorScheme.primary) {
                                Text(
                                    text = activeFilterCount.toString(),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                ) {
                    IconButton(onClick = { showFilterDialog = true }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.FilterList,
                            contentDescription = "Filter",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close providers",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (showSearchField) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = { Text("Search services") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (showFilterDialog) {
                ProviderFilterDialog(
                    categories = ProviderFilter.categoryOptions(model?.rows()?.map { it.entry } ?: emptyList()),
                    prices = ProviderFilter.priceOptions(model?.rows()?.map { it.entry } ?: emptyList()),
                    privacyOptions = ProviderFilter.privacyOptions(model?.rows()?.map { it.entry } ?: emptyList()),
                    filter = filter,
                    onApply = onFilterChange,
                    onDismiss = { showFilterDialog = false }
                )
            }

            // A local val, so the compiler can smart-cast the branches below without the parameter being
            // captured by a lambda.
            val drawer = model
            when {
                // r261: the catalog is read before the first state exists, so a null model is no longer "still
                // reading" - it is a build whose provider list could not be read at all.
                drawer == null -> {
                    Text(
                        text = "The provider list could not be read from this build.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp)
                    )
                }

                drawer.isEmpty -> {
                    Text(
                        text = if (query.isBlank()) {
                            "No providers are listed in this build."
                        } else {
                            "No provider matches \"$query\"."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }

                else -> {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        if (drawer.favourites.isNotEmpty()) {
                            item(key = "header-favourites") { DrawerHeader("Favourites") }
                            items(
                                items = drawer.favourites,
                                key = { row -> "favourite-${row.entry.id}" }
                            ) { row ->
                                ProviderServiceCard(
                                    row = row,
                                    isSelected = row.entry.id == selectedProviderId,
                                    onOpen = { onOpenProvider(row.entry.id) },
                                    onToggleFavourite = { onToggleFavourite(row.entry.id) }
                                )
                            }
                        }
                        // r269: their body. One flat list of the enabled providers in the user's order,
                        // no group headers, no recent shelf. The favourites above are already excluded from
                        // it by the model, so nothing is drawn twice.
                        items(
                            items = drawer.others,
                            key = { row -> "body-${row.entry.id}" }
                        ) { row ->
                            ProviderServiceCard(
                                row = row,
                                isSelected = row.entry.id == selectedProviderId,
                                onOpen = { onOpenProvider(row.entry.id) },
                                onToggleFavourite = { onToggleFavourite(row.entry.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
    )
}

