package com.multiai.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings

data class SessionDashboardStats(
    val openTabs: Int,
    val ramTabs: Int,
    val savedTranscripts: Int,
    val savedPrompts: Int,
    val compareRuns: Int,
    val arenaVotes: Int,
    val bookmarks: Int,
    val queuedPrompts: Int,
    val blockedTrackers: Int = 0
)

/**
 * Open WebUI / Ophel style local workspace overview showing live tab, memory, and saved library counts
 * with instant one-tap shortcuts (100% offline/local counts).
 */
@Composable
fun SessionDashboardDialog(
    stats: SessionDashboardStats,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    onOpenBookmarks: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onOpenPromptLibrary: () -> Unit,
    onOpenPromptQueue: () -> Unit,
    onTrimRam: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(AppStrings.tr(appLanguage, "Workspace overview", "لوحة الجلسة والإحصائيات"))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DashboardMetricRow(
                    label = AppStrings.tr(appLanguage, "Open tabs / Live in RAM", "التابات المفتوحة / النشطة بالرام"),
                    value = "${stats.openTabs} / ${stats.ramTabs}"
                )
                DashboardMetricRow(
                    label = AppStrings.tr(appLanguage, "Saved conversations", "المحادثات المحفوظة"),
                    value = stats.savedTranscripts.toString()
                )
                DashboardMetricRow(
                    label = AppStrings.tr(appLanguage, "Comparisons & Arena votes", "المقارنات وأصوات Arena"),
                    value = "${stats.compareRuns} / ${stats.arenaVotes}"
                )
                DashboardMetricRow(
                    label = AppStrings.tr(appLanguage, "Templates / Queued steps", "القوالب / خطوات الطابور"),
                    value = "${stats.savedPrompts} / ${stats.queuedPrompts}"
                )
                DashboardMetricRow(
                    label = AppStrings.tr(appLanguage, "Pinned chat links", "الروابط المحفوظة"),
                    value = stats.bookmarks.toString()
                )
                DashboardMetricRow(
                    label = AppStrings.tr(appLanguage, "Blocked ad/trackers", "المتعقبات المحجوبة"),
                    value = stats.blockedTrackers.toString()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(onClick = onOpenLeaderboard, modifier = Modifier.weight(1f)) {
                        Text(AppStrings.tr(appLanguage, "Arena", "الترتيب"), maxLines = 1)
                    }
                    OutlinedButton(onClick = onOpenBookmarks, modifier = Modifier.weight(1f)) {
                        Text(AppStrings.tr(appLanguage, "Bookmarks", "الروابط"), maxLines = 1)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(onClick = onOpenPromptLibrary, modifier = Modifier.weight(1f)) {
                        Text(AppStrings.tr(appLanguage, "Templates", "القوالب"), maxLines = 1)
                    }
                    OutlinedButton(onClick = onOpenPromptQueue, modifier = Modifier.weight(1f)) {
                        Text(AppStrings.tr(appLanguage, "Queue", "الطابور"), maxLines = 1)
                    }
                }
                if (stats.ramTabs > 1) {
                    OutlinedButton(onClick = onTrimRam, modifier = Modifier.fillMaxWidth()) {
                        Text(AppStrings.tr(appLanguage, "Free background WebView RAM", "تحرير رام التابات الخلفية"))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.tr(appLanguage, "Close", "إغلاق"))
            }
        }
    )
}

@Composable
private fun DashboardMetricRow(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.bodySmall)
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
