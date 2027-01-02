package com.multiai.browser.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.compare.CompareMetrics
import com.multiai.browser.data.export.BroadcastRun
import com.multiai.browser.data.export.BroadcastState
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings

/**
 * Displays all answers collected by [BroadcastRun] right inside the app, with latency, fastest winner,
 * word metrics, Copy/TTS, Retry silent tabs, and HTML/JSON export.
 */
@Composable
fun BroadcastResultsDialog(
    run: BroadcastRun,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    onCopy: (label: String, text: String) -> Unit,
    onExportHtml: (BroadcastRun) -> Unit = {},
    onExportJson: (BroadcastRun) -> Unit = {},
    onRetrySilent: (BroadcastRun) -> Unit = {},
    onSendToQuickBar: (label: String, answer: String) -> Unit = { _, _ -> },
    onJumpToTab: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val tts = rememberTtsSpeaker()
    var sideBySide by remember { mutableStateOf(false) }
    val fastestId = run.fastestAnsweredTabId()
    val hasSilent = run.silentCount > 0
    AlertDialog(
        onDismissRequest = {
            tts.stop()
            onDismiss()
        },
        title = { Text(AppStrings.tr(appLanguage, "Broadcast results", "نتائج البث المتعدد")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = run.summaryLine(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    if (run.answers.size > 1) {
                        FilterChip(
                            selected = sideBySide,
                            onClick = { sideBySide = !sideBySide },
                            label = {
                                Text(
                                    AppStrings.tr(
                                        appLanguage,
                                        if (sideBySide) "Side-by-Side" else "List",
                                        if (sideBySide) "جنباً إلى جنب" else "قائمة"
                                    )
                                )
                            }
                        )
                    }
                }
                Text(
                    text = run.question.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3
                )
                if (sideBySide) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        run.answers.forEach { item ->
                            BroadcastAnswerCard(
                                item = item,
                                isFastest = item.target.tabId == fastestId,
                                tts = tts,
                                onCopy = onCopy,
                                onSendToQuickBar = onSendToQuickBar,
                                onJumpToTab = onJumpToTab,
                                scrollable = true,
                                modifier = Modifier.width(270.dp)
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(run.answers, key = { it.target.tabId }) { item ->
                            BroadcastAnswerCard(
                                item = item,
                                isFastest = item.target.tabId == fastestId,
                                tts = tts,
                                onCopy = onCopy,
                                onSendToQuickBar = onSendToQuickBar,
                                onJumpToTab = onJumpToTab,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (hasSilent) {
                    TextButton(onClick = { onRetrySilent(run) }) {
                        Text(AppStrings.tr(appLanguage, "Retry failed", "إعادة الفاشلة"))
                    }
                }
                TextButton(onClick = { onCopy("Broadcast", run.markdown()) }) {
                    Text(AppStrings.tr(appLanguage, "Copy all", "نسخ الكل"))
                }
                TextButton(onClick = { onExportHtml(run) }) { Text("HTML") }
                TextButton(onClick = { onExportJson(run) }) { Text("JSON") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                tts.stop()
                onDismiss()
            }) { Text("Done") }
        }
    )
}

@Composable
private fun BroadcastAnswerCard(
    item: com.multiai.browser.data.export.BroadcastAnswer,
    isFastest: Boolean,
    tts: TtsSpeakerState,
    onCopy: (label: String, text: String) -> Unit,
    onSendToQuickBar: (label: String, answer: String) -> Unit,
    onJumpToTab: (String) -> Unit,
    scrollable: Boolean = false,
    modifier: Modifier = Modifier
) {
    val isAnswered = item.state == BroadcastState.ANSWERED
    val speakId = "broadcast_${item.target.tabId}"
    val isSpeaking = tts.activeId == speakId
    val cardScroll = rememberScrollState()
    Surface(
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 2.dp,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .then(if (scrollable) Modifier.verticalScroll(cardScroll) else Modifier)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.target.providerLabel + if (isFastest) " · Fastest" else "",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    if (isAnswered) {
                        val stats = CompareMetrics.statsFor(item.answer)
                        val latStr = if (item.latencyMs > 0L) {
                            String.format(java.util.Locale.US, "%.1fs · ", item.latencyMs / 1000.0)
                        } else ""
                        Text(
                            text = "$latStr${stats.words}w · ${stats.codeBlocks} code",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row {
                    if (isAnswered) {
                        IconButton(
                            onClick = {
                                tts.stop()
                                onSendToQuickBar(item.target.providerLabel, item.answer)
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Continue in Quick Send",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { tts.toggle(speakId, item.answer) },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Rounded.Stop else Icons.Rounded.VolumeUp,
                                contentDescription = "Read aloud",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { onCopy(item.target.providerLabel, item.answer) },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy answer",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            tts.stop()
                            onJumpToTab(item.target.tabId)
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInBrowser,
                            contentDescription = "Open tab",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            if (isAnswered) {
                MarkdownMessageView(
                    text = item.answer,
                    onCopyCode = { lang, code ->
                        onCopy("${item.target.providerLabel} ($lang)", code)
                    }
                )
            } else {
                Text(
                    text = item.reason.ifBlank { item.state.name.lowercase() },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
