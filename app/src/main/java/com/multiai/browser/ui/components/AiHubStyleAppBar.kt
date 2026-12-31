package com.multiai.browser.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.model.ShellAction
import com.multiai.browser.model.ShellGroup
import com.multiai.browser.model.ShellMenuEntry
import com.multiai.browser.model.ShellOverflow

/**
 * r272: their app bar (`AppBar.kt:70-300`, GPL-3.0, commit `521dd10a`), carrying our overflow.
 *
 * Their shape: menu icon on the left, the provider's name as the title, then the active-services icon with a
 * count badge and the `MoreVert`. Under the bar, their thin loading line in the provider's accent.
 *
 * The one deliberate departure is the menu's contents: our functions, grouped, instead of their four, because he
 * asked for them to live there rather than be deleted. Every item is drawn from [ShellOverflow], so the list has
 * one definition and the bar cannot drift from it.
 *
 * The loading line is honest. While a page is loading it shows the page's own progress when the WebView reports
 * one (1..99); at 0 it is indeterminate, because a bar parked at zero would claim a page that is not moving.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiHubStyleAppBar(
    providerName: String,
    openTabCount: Int,
    isLoading: Boolean,
    loadingProgress: Int,
    accentColor: Color,
    entries: List<ShellMenuEntry>,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    onMenu: () -> Unit,
    onOpenActiveServices: () -> Unit,
    onQuickSend: () -> Unit = {},
    onQuickCompare: () -> Unit = {},
    onAction: (ShellMenuEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        TopAppBar(
            title = {
                Text(
                    text = providerName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onOpenActiveServices)
                )
            },
            navigationIcon = {
                IconButton(onClick = onMenu, modifier = Modifier.size(48.dp).clip(CircleShape)) {
                    Icon(Icons.Rounded.Menu, contentDescription = "Providers", modifier = Modifier.size(24.dp))
                }
            },
            actions = {
                IconButton(
                    onClick = onQuickSend,
                    modifier = Modifier.size(40.dp).clip(CircleShape)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Quick send bar",
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onQuickCompare,
                    modifier = Modifier.size(40.dp).clip(CircleShape)
                ) {
                    Icon(
                        Icons.Rounded.SwapHoriz,
                        contentDescription = "Compare two tabs",
                        modifier = Modifier.size(20.dp)
                    )
                }

                BadgedBox(
                    badge = {
                        if (openTabCount > 0) {
                            Badge(containerColor = MaterialTheme.colorScheme.primary) {
                                Text(
                                    text = openTabCount.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                ) {
                    IconButton(
                        onClick = onOpenActiveServices,
                        modifier = Modifier.size(48.dp).clip(CircleShape)
                    ) {
                        Icon(
                            Icons.Rounded.Apps,
                            contentDescription = "Open services",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Box {
                    IconButton(onClick = { expanded = true }) {
                        Icon(
                            Icons.Rounded.MoreVert,
                            contentDescription = "More options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        )

        // Their loading line: 2 dp, in the provider's accent, under the bar, only while a page loads.
        if (isLoading) {
            if (loadingProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadingProgress / 100f },
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.15f),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.15f),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // r395: the menu is a sheet, not a drop-down. Thirty rows in a popup anchored to a three-dot button grew past
    // the screen and put the last entry under the system edge; a sheet has a height its content can scroll inside,
    // and the groups get a label instead of a hairline. Drawn after the column, not inside it: a sheet is its own
    // surface over the screen, and a bar's column is no place to lay one out.
    if (expanded) {
        ShellMenuSheet(
            entries = entries,
            appLanguage = appLanguage,
            onDismiss = { expanded = false },
            onAction = { entry ->
                expanded = false
                onAction(entry)
            }
        )
    }
}

/** The icon for a menu line: by action, with the two state-bearing rows drawn from their own state. */
internal fun shellIcon(entry: ShellMenuEntry): ImageVector = when (entry.action) {
    ShellAction.RELOAD -> Icons.Rounded.Refresh
    ShellAction.HARD_RELOAD -> Icons.Rounded.SyncProblem
    ShellAction.BACK -> Icons.AutoMirrored.Rounded.ArrowBack
    ShellAction.FORWARD -> Icons.AutoMirrored.Rounded.ArrowForward
    ShellAction.SCROLL_TO_TOP -> Icons.Rounded.ArrowUpward
    ShellAction.SCROLL_TO_BOTTOM -> Icons.Rounded.ArrowDownward
    ShellAction.FIND_IN_PAGE -> Icons.Rounded.FindInPage
    ShellAction.LIVE_OUTLINE -> Icons.Rounded.FormatListNumbered
    ShellAction.HOME -> Icons.Rounded.Home
    ShellAction.DESKTOP_VIEW -> Icons.Rounded.DesktopWindows
    ShellAction.KEEP_LIGHT -> Icons.Rounded.LightMode
    ShellAction.SPLIT_VIEW -> Icons.Rounded.Splitscreen
    ShellAction.QUICK_SEND -> Icons.AutoMirrored.Rounded.Send
    ShellAction.PROMPT_LIBRARY -> Icons.Rounded.AutoAwesome
    ShellAction.PROMPT_QUEUE -> Icons.Rounded.PlaylistPlay
    ShellAction.COPY_LAST_REPLY -> Icons.Rounded.ContentCopy
    ShellAction.SUMMARIZE -> Icons.Rounded.Summarize
    ShellAction.SAVE_MARKDOWN -> Icons.Rounded.Description
    ShellAction.BULK_EXPORT -> Icons.Rounded.Apps
    ShellAction.CHAT_IMAGE -> Icons.Rounded.Share
    ShellAction.BROADCAST -> Icons.Rounded.Apps
    ShellAction.CONTEXT_PROBE -> Icons.Rounded.Info
    ShellAction.HAND_OFF -> Icons.Rounded.SwapHoriz
    ShellAction.SECOND_OPINION -> Icons.Rounded.Psychology
    ShellAction.COMPARE -> Icons.Rounded.SwapHoriz
    ShellAction.SHARE_LINK -> Icons.Rounded.Share
    ShellAction.AUTO_SCROLL_CAPTURE -> Icons.Rounded.Download
    ShellAction.SAVE_MANUAL_CAPTURE -> Icons.Rounded.Save
    ShellAction.TOPIC -> if (entry.checked) Icons.Rounded.CheckCircle else Icons.Rounded.FiberManualRecord
    ShellAction.NEW_TOPIC -> Icons.Rounded.Add
    ShellAction.ADD_ACCOUNT -> Icons.Rounded.PersonAdd
    ShellAction.DELETE_TOPIC -> Icons.Rounded.Delete
    ShellAction.ACTIVE_SERVICES -> Icons.Rounded.Apps
    ShellAction.PROVIDER_STATUS -> Icons.Rounded.Schedule
    ShellAction.ARENA_LEADERBOARD -> Icons.Rounded.EmojiEvents
    ShellAction.SESSION_STATS -> Icons.Rounded.BarChart
    ShellAction.CAPTURE_LOG -> Icons.Rounded.ListAlt
    ShellAction.COOLDOWN -> Icons.Rounded.Schedule
    ShellAction.BOOKMARK_CHAT -> Icons.Rounded.BookmarkAdd
    ShellAction.BOOKMARKS -> Icons.Rounded.Bookmarks
    ShellAction.SAVED_BRIEFS -> Icons.Rounded.History
    ShellAction.EXPORT_HISTORY -> Icons.Rounded.History
    ShellAction.TRANSCRIPT_SEARCH -> Icons.Rounded.Search
    ShellAction.MEMORY -> Icons.Rounded.SmartToy
    ShellAction.COPY_CHAT_URL -> Icons.Rounded.ContentCopy
    ShellAction.OPEN_EXTERNAL -> Icons.Rounded.OpenInBrowser
    ShellAction.SETTINGS -> Icons.Rounded.Settings
    ShellAction.CLEAR_SITE_DATA -> Icons.Rounded.DeleteSweep
    ShellAction.SIGN_OUT_GOOGLE -> Icons.Rounded.Logout
    ShellAction.CLOSE_SLOT -> Icons.Rounded.Close
    ShellAction.ABOUT -> Icons.Rounded.Info
}
