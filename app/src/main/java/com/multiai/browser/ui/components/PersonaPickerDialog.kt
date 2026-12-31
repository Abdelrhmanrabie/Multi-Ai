package com.multiai.browser.ui.components

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings
import com.multiai.browser.data.settings.SystemPersona
import com.multiai.browser.data.settings.SystemPersonas

/**
 * Interactive picker & custom instruction editor for Open WebUI-style system personas.
 */
@Composable
fun PersonaPickerDialog(
    activePersona: SystemPersona,
    customInstructionInitial: String,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    onSelectBuiltin: (String) -> Unit,
    onSaveCustom: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var customDraft by remember(customInstructionInitial) { mutableStateOf(customInstructionInitial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(AppStrings.tr(appLanguage, "System persona", "شخصية النظام / الأسلوب"))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(SystemPersonas.BUILTIN, key = { it.id }) { item ->
                        val selected = item.id == activePersona.id
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = if (selected) 4.dp else 1.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectBuiltin(item.id)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                    if (item.instruction.isNotBlank()) {
                                        Text(
                                            text = item.instruction,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = customDraft,
                    onValueChange = { customDraft = it },
                    label = {
                        Text(
                            AppStrings.tr(
                                appLanguage,
                                "Custom system instruction",
                                "تعليمة مخصصة للنظام"
                            )
                        )
                    },
                    placeholder = { Text("e.g. Always respond with concise step-by-step code...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.tr(appLanguage, "Close", "إغلاق"))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSaveCustom(customDraft)
                    onDismiss()
                },
                enabled = customDraft.isNotBlank()
            ) {
                Text(AppStrings.tr(appLanguage, "Use custom", "استخدام المخصص"))
            }
        }
    )
}
