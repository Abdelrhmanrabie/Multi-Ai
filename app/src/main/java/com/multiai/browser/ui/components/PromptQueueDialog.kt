package com.multiai.browser.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings
import com.multiai.browser.data.settings.SavedPrompt

/**
 * Ophel-style sequential prompt queue: add multiple prompts, reorder steps, or insert from saved templates,
 * and run them one after another on the active tab, waiting for each reply before advancing.
 */
@Composable
fun PromptQueueDialog(
    activeTabLabel: String,
    queuedPrompts: List<String>,
    savedPrompts: List<SavedPrompt> = emptyList(),
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    isRunning: Boolean,
    statusMessage: String?,
    onAddPrompt: (String) -> Unit,
    onMoveItem: (Int, Int) -> Unit = { _, _ -> },
    onRemoveAt: (Int) -> Unit,
    onClear: () -> Unit,
    onStartQueue: () -> Unit,
    onStopQueue: () -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                AppStrings.tr(appLanguage, "Prompt queue", "طابور الأوامر") + " · $activeTabLabel"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = AppStrings.tr(
                        appLanguage,
                        "Prompts run in order on the active tab; each waits for the previous reply to finish.",
                        "تُرسل الأوامر بالترتيب في التاب النشط؛ ينتظر كل أمر انتهاء الرد السابق."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!isRunning && savedPrompts.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        savedPrompts.take(8).forEach { saved ->
                            AssistChip(
                                onClick = { onAddPrompt(saved.text) },
                                label = { Text("+ ${saved.title.ifBlank { "Saved" }}", maxLines = 1) }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text("Add step prompt") },
                        maxLines = 3,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            if (draft.isNotBlank()) {
                                onAddPrompt(draft.trim())
                                draft = ""
                            }
                        },
                        enabled = draft.isNotBlank() && !isRunning
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add to queue")
                    }
                }
                if (isRunning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (queuedPrompts.isEmpty()) {
                    Text(
                        text = "Queue is empty.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(queuedPrompts) { index, item ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                tonalElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "${index + 1}.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = item,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (!isRunning) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (index > 0) {
                                                IconButton(
                                                    onClick = { onMoveItem(index, index - 1) },
                                                    modifier = Modifier.size(26.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.ArrowUpward,
                                                        contentDescription = "Move up",
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                            if (index < queuedPrompts.lastIndex) {
                                                IconButton(
                                                    onClick = { onMoveItem(index, index + 1) },
                                                    modifier = Modifier.size(26.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.ArrowDownward,
                                                        contentDescription = "Move down",
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { onRemoveAt(index) },
                                                modifier = Modifier.size(26.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Close,
                                                    contentDescription = "Remove",
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!isRunning && queuedPrompts.isNotEmpty()) {
                    TextButton(onClick = onClear) { Text("Clear") }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        confirmButton = {
            if (isRunning) {
                OutlinedButton(onClick = onStopQueue) { Text("Stop queue") }
            } else {
                Button(
                    onClick = onStartQueue,
                    enabled = queuedPrompts.isNotEmpty()
                ) { Text("Run (${queuedPrompts.size})") }
            }
        }
    )
}
