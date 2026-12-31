package com.multiai.browser.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.model.ShellGroup
import com.multiai.browser.model.ShellOverflow
import com.multiai.browser.model.ShellMenuEntry

/**
 * r395: the shell's menu, as a sheet with labelled sections.
 *
 * What it replaces, and why: the menu was a `DropdownMenu` anchored to the three-dot button. With about thirty
 * rows it grew taller than the screen, and the last entry sat half under the system edge with no way to scroll
 * to it. The groups existed in [ShellMenuEntry.group] but were drawn as a hairline and nothing else, so the whole
 * thing read as one long list - his words.
 *
 * Three decisions worth knowing before changing it:
 *
 * - **One scrollable, and it is the sheet's.** The list is a single `LazyColumn` with a maximum height; nothing
 *   above it scrolls and nothing inside it nests another scroll. Nesting a `verticalScroll` inside a container
 *   that already carries a `ScrollState` is a measure-time crash, and the sheet is the container.
 * - **The height is the content's, up to the maximum.** A `LazyColumn` measures to its content and stops at its
 *   constraint, so a short menu opens a short sheet rather than a full-height one with empty space under it.
 * - **A header is not a row.** It carries the group's name in a small label, it is not tappable, and it is not a
 *   `ShellMenuEntry` - the list of entries stays exactly what [com.multiai.browser.model.ShellOverflow] built.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShellMenuSheet(
    entries: List<ShellMenuEntry>,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    onDismiss: () -> Unit,
    onAction: (ShellMenuEntry) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // The screen is the ceiling, not the target: the sheet is as tall as its list, and never taller than the part
    // of the screen a person can comfortably reach.
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val maxListHeight = screenHeight * 0.75f

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        // The grouping is the model's, not the sheet's: [ShellOverflow.sections] keeps every entry and the order
        // the enum defines, and a test asserts that. The sheet only draws what it is handed.
        val sections = ShellOverflow.sections(entries)

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxListHeight),
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            sections.forEach { section ->
                item(key = "header-" + section.group.name) {
                    val headerTitle = if (appLanguage == AppLanguage.ARABIC) {
                        when (section.group) {
                            ShellGroup.PAGE -> "الصفحة"
                            ShellGroup.CHAT -> "المحادثة"
                            ShellGroup.TOPICS -> "المواضيع"
                            ShellGroup.STATE -> "الحالة"
                            ShellGroup.LIBRARY -> "المكتبة"
                            ShellGroup.THEIRS -> "التطبيق"
                        }
                    } else {
                        section.group.title
                    }
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.6.sp
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 24.dp, top = 14.dp, bottom = 2.dp)
                    )
                }
                items(section.rows, key = { entry -> entry.action.name }) { entry ->
                    DropdownMenuItem(
                        enabled = entry.enabled,
                        leadingIcon = {
                            Icon(
                                imageVector = shellIcon(entry),
                                contentDescription = null,
                                tint = if (entry.destructive) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        },
                        text = {
                            Text(
                                text = entry.label,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        trailingIcon = if (entry.checked) {
                            {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = "Current",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        } else {
                            null
                        },
                        onClick = { onAction(entry) }
                    )
                }
            }
        }
    }
}
