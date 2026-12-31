package com.multiai.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.compare.ProviderArenaStanding
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings

/**
 * Chatbot Arena-style model leaderboard computed from user head-to-head comparison votes.
 */
@Composable
fun ArenaLeaderboardDialog(
    standings: List<ProviderArenaStanding>,
    totalVotes: Int,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    onCopyReport: (String) -> Unit = {},
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                AppStrings.tr(
                    appLanguage,
                    "Arena Leaderboard ($totalVotes votes)",
                    "ترتيب النماذج ($totalVotes تصويت)"
                )
            )
        },
        text = {
            if (standings.isEmpty()) {
                Text(
                    text = AppStrings.tr(
                        appLanguage,
                        "No votes recorded yet. Run a Compare between two models and pick a winner (or Tie) to build your personal Elo leaderboard.",
                        "لا توجد أصوات مسجلة بعد. شغّل مقارنة واختر الفائز (أو تعادل) لبناء جدول ترتيب Elo الخاص بك."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(standings, key = { _, item -> item.providerId }) { index, row ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = if (index == 0) 4.dp else 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "#${index + 1} · ${row.label}",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "${row.wins}W · ${row.ties}T · ${row.losses}L (${row.winRatePercent}% score)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = "${row.rating} Elo",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { (row.winRatePercent / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                )
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (totalVotes > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        val report = buildString {
                            appendLine("# Multi-AI Arena Leaderboard ($totalVotes votes)")
                            standings.forEachIndexed { idx, s ->
                                appendLine("${idx + 1}. **${s.label}** — ${s.rating} Elo (${s.wins}W/${s.ties}T/${s.losses}L, ${s.winRatePercent}%)")
                            }
                        }
                        onCopyReport(report)
                    }) {
                        Text(AppStrings.tr(appLanguage, "Copy", "نسخ"))
                    }
                    TextButton(onClick = onReset) {
                        Text(
                            AppStrings.tr(appLanguage, "Reset", "تصفير"),
                            color = MaterialTheme.colorScheme.error
                        )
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
