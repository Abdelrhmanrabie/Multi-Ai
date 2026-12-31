package com.multiai.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.PromptTemplates
import com.multiai.browser.data.settings.SavedPrompt

/**
 * Quick Prompt Library dialog accessible directly from the chat menu or Compare view.
 * Supports search, starter templates, and inline `{{variable}}` placeholder filling.
 */
@Composable
fun PromptLibraryDialog(
    onDismiss: () -> Unit,
    savedPrompts: List<SavedPrompt>,
    onInsert: (SavedPrompt) -> Unit,
    onSend: ((SavedPrompt) -> Unit)? = null,
    onSavePrompt: ((SavedPrompt) -> Unit)? = null
) {
    var query by remember { mutableStateOf("") }
    var activeTemplate by remember { mutableStateOf<SavedPrompt?>(null) }
    val varValues = remember { mutableStateMapOf<String, String>() }

    val combined = remember(savedPrompts) {
        val userIds = savedPrompts.map { it.id }.toSet()
        savedPrompts + PromptTemplates.STARTER_PROMPTS.filterNot { it.id in userIds }
    }
    val filtered = remember(combined, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) combined
        else combined.filter {
            it.title.lowercase().contains(q) || it.text.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(activeTemplate?.title?.ifBlank { "Fill template variables" } ?: "Prompt templates")
        },
        text = {
            val tpl = activeTemplate
            if (tpl != null) {
                val vars = remember(tpl) { PromptTemplates.extractVariables(tpl.text) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = tpl.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    vars.forEach { variable ->
                        OutlinedTextField(
                            value = varValues[variable].orEmpty(),
                            onValueChange = { varValues[variable] = it },
                            label = { Text(variable) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Search prompts") },
                        singleLine = true,
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Clear")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.id }) { prompt ->
                            val vars = remember(prompt.text) {
                                PromptTemplates.extractVariables(prompt.text)
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                tonalElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = prompt.title.ifBlank { "Untitled prompt" },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = prompt.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                if (vars.isNotEmpty()) {
                                                    varValues.clear()
                                                    activeTemplate = prompt
                                                } else {
                                                    onInsert(prompt)
                                                    onDismiss()
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(if (vars.isNotEmpty()) "Fill & Insert" else "Insert")
                                        }
                                        if (onSend != null) {
                                            Button(
                                                onClick = {
                                                    if (vars.isNotEmpty()) {
                                                        varValues.clear()
                                                        activeTemplate = prompt
                                                    } else {
                                                        onSend(prompt)
                                                        onDismiss()
                                                    }
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Send")
                                            }
                                        }
                                        if (onSavePrompt != null && savedPrompts.none { it.id == prompt.id }) {
                                            TextButton(onClick = { onSavePrompt(prompt) }) {
                                                Text("Save")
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
        confirmButton = {
            val tpl = activeTemplate
            if (tpl != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val resolved = tpl.copy(
                            text = PromptTemplates.substitute(tpl.text, varValues)
                        )
                        onInsert(resolved)
                        activeTemplate = null
                        onDismiss()
                    }) {
                        Text("Insert")
                    }
                    if (onSend != null) {
                        Button(onClick = {
                            val resolved = tpl.copy(
                                text = PromptTemplates.substitute(tpl.text, varValues)
                            )
                            onSend(resolved)
                            activeTemplate = null
                            onDismiss()
                        }) {
                            Text("Send")
                        }
                    }
                }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (activeTemplate != null) {
                TextButton(onClick = { activeTemplate = null }) { Text("Back") }
            }
        }
    )
}
