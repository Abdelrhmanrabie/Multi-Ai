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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.PromptPackCodec
import com.multiai.browser.data.settings.PromptTemplates
import com.multiai.browser.data.settings.SavedPrompt

/**
 * Ophel / LobeChat-style Prompt Library manager & template runner:
 * - Categories, search, pinned-first sorting, and `{{variable}}` placeholder substitution.
 * - Full CRUD (create, edit, pin, delete) directly inside the dialog.
 */
@Composable
fun PromptLibraryDialog(
    onDismiss: () -> Unit,
    savedPrompts: List<SavedPrompt>,
    onInsert: (SavedPrompt) -> Unit,
    onSend: ((SavedPrompt) -> Unit)? = null,
    onSavePrompt: ((SavedPrompt) -> Unit)? = null,
    onUpdatePrompts: ((List<SavedPrompt>) -> Unit)? = null,
    onExportJsonPack: ((String) -> Unit)? = null
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    var activeTemplate by remember { mutableStateOf<SavedPrompt?>(null) }
    var editingPrompt by remember { mutableStateOf<SavedPrompt?>(null) }
    var showImportBox by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importStatus by remember { mutableStateOf<String?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editCategory by remember { mutableStateOf(SavedPrompt.DEFAULT_CATEGORY) }
    var editBody by remember { mutableStateOf("") }
    val varValues = remember { mutableStateMapOf<String, String>() }

    val combined = remember(savedPrompts) {
        val userIds = savedPrompts.map { it.id }.toSet()
        (savedPrompts + PromptTemplates.STARTER_PROMPTS.filterNot { it.id in userIds })
            .sortedWith(
                compareByDescending<SavedPrompt> { it.pinned }
                    .thenBy { it.category.lowercase() }
                    .thenBy { it.title.lowercase() }
            )
    }
    val categories = remember(combined) {
        listOf("All") + combined.map { it.category.ifBlank { SavedPrompt.DEFAULT_CATEGORY } }.distinct()
    }
    val filtered = remember(combined, query, selectedCategory) {
        val q = query.trim().lowercase()
        combined.filter { item ->
            val catOk = selectedCategory == "All" ||
                item.category.equals(selectedCategory, ignoreCase = true)
            val queryOk = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.text.lowercase().contains(q) ||
                item.category.lowercase().contains(q)
            catOk && queryOk
        }
    }
    val savedIds = remember(savedPrompts) { savedPrompts.map { it.id }.toSet() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = when {
                        editingPrompt != null -> if (editingPrompt!!.id in savedIds) "Edit prompt" else "New prompt"
                        activeTemplate != null -> activeTemplate!!.title.ifBlank { "Fill template variables" }
                        else -> "Prompt templates (${filtered.size})"
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (activeTemplate == null && editingPrompt == null && !showImportBox && onUpdatePrompts != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onExportJsonPack != null) {
                            IconButton(
                                onClick = { onExportJsonPack(PromptPackCodec.exportPack(savedPrompts)) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = "Export JSON pack", modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(
                            onClick = {
                                importText = ""
                                importStatus = null
                                showImportBox = true
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = "Import JSON pack", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                editingPrompt = SavedPrompt(
                                    id = "user_${System.currentTimeMillis()}",
                                    title = "",
                                    text = ""
                                )
                                editTitle = ""
                                editCategory = if (selectedCategory == "All") SavedPrompt.DEFAULT_CATEGORY else selectedCategory
                                editBody = ""
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "New prompt")
                        }
                    }
                }
            }
        },
        text = {
            val editing = editingPrompt
            val tpl = activeTemplate
            if (showImportBox && onUpdatePrompts != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Paste a Multi-AI prompt pack JSON array or export object to merge into your library.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        label = { Text("Prompt JSON") },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                    importStatus?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            } else if (editing != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editCategory,
                        onValueChange = { editCategory = it },
                        label = { Text("Category (e.g. Coding, Writing)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editBody,
                        onValueChange = { editBody = it },
                        label = { Text("Prompt (supports {{variable}})") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else if (tpl != null) {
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        categories.forEach { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                label = { Text(cat, maxLines = 1) }
                            )
                        }
                    }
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
                            .heightIn(max = 330.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.id }) { prompt ->
                            val vars = remember(prompt.text) {
                                PromptTemplates.extractVariables(prompt.text)
                            }
                            val isSaved = prompt.id in savedIds
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                tonalElevation = if (prompt.pinned) 4.dp else 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = prompt.title.ifBlank { "Untitled prompt" },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                text = prompt.category,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (isSaved && onUpdatePrompts != null) {
                                            Row {
                                                IconButton(
                                                    onClick = {
                                                        onUpdatePrompts(
                                                            savedPrompts.map {
                                                                if (it.id == prompt.id) it.copy(pinned = !it.pinned) else it
                                                            }
                                                        )
                                                    },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.PushPin,
                                                        contentDescription = "Pin",
                                                        tint = if (prompt.pinned) {
                                                            MaterialTheme.colorScheme.primary
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        editingPrompt = prompt
                                                        editTitle = prompt.title
                                                        editCategory = prompt.category
                                                        editBody = prompt.text
                                                    },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Edit,
                                                        contentDescription = "Edit",
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        onUpdatePrompts(savedPrompts.filterNot { it.id == prompt.id })
                                                    },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Delete,
                                                        contentDescription = "Delete",
                                                        tint = MaterialTheme.colorScheme.error,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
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
                                        if (!isSaved && onSavePrompt != null) {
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
            val editing = editingPrompt
            val tpl = activeTemplate
            when {
                showImportBox && onUpdatePrompts != null -> Button(
                    enabled = importText.isNotBlank(),
                    onClick = {
                        val (merged, added) = PromptPackCodec.importAndMerge(savedPrompts, importText)
                        if (added > 0) {
                            onUpdatePrompts(merged)
                            showImportBox = false
                        } else {
                            importStatus = "No new valid prompts found in JSON."
                        }
                    }
                ) { Text("Import") }
                editing != null && onUpdatePrompts != null -> Button(
                    enabled = editBody.isNotBlank(),
                    onClick = {
                        val updatedItem = editing.copy(
                            title = editTitle.trim().ifBlank { "Untitled" },
                            text = editBody.trim(),
                            category = editCategory.trim().ifBlank { SavedPrompt.DEFAULT_CATEGORY }
                        )
                        val exists = savedPrompts.any { it.id == updatedItem.id }
                        val next = if (exists) {
                            savedPrompts.map { if (it.id == updatedItem.id) updatedItem else it }
                        } else {
                            listOf(updatedItem) + savedPrompts
                        }
                        onUpdatePrompts(next)
                        editingPrompt = null
                    }
                ) { Text("Save") }
                tpl != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        onInsert(tpl.copy(text = PromptTemplates.substitute(tpl.text, varValues)))
                        activeTemplate = null
                        onDismiss()
                    }) { Text("Insert") }
                    if (onSend != null) {
                        Button(onClick = {
                            onSend(tpl.copy(text = PromptTemplates.substitute(tpl.text, varValues)))
                            activeTemplate = null
                            onDismiss()
                        }) { Text("Send") }
                    }
                }
                else -> TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            when {
                showImportBox -> TextButton(onClick = { showImportBox = false }) { Text("Cancel") }
                editingPrompt != null -> TextButton(onClick = { editingPrompt = null }) { Text("Cancel") }
                activeTemplate != null -> TextButton(onClick = { activeTemplate = null }) { Text("Back") }
            }
        }
    )
}
