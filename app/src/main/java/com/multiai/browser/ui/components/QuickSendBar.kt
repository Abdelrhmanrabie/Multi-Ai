package com.multiai.browser.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings
import com.multiai.browser.data.settings.SystemPersona

data class QuickSendTargetOption(
    val tabId: String,
    val label: String,
    val selected: Boolean
)

/**
 * ChatHub / Open WebUI style universal quick composer bar:
 * type once, pick an optional system persona prefix, choose target tabs, and dispatch
 * to the active tab, Compare, or targeted Broadcast.
 */
@Composable
fun QuickSendBar(
    prompt: String,
    activeLabel: String,
    openTabCount: Int,
    targetOptions: List<QuickSendTargetOption> = emptyList(),
    activePersona: SystemPersona? = null,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    isSending: Boolean,
    onPromptChange: (String) -> Unit,
    onSendActive: () -> Unit,
    onSendCompare: () -> Unit,
    onSendBroadcastAll: () -> Unit,
    onToggleTarget: (String) -> Unit = {},
    onCyclePersona: () -> Unit = {},
    onOpenPersonaPicker: () -> Unit = {},
    onOpenTemplates: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedCount = targetOptions.count { it.selected }.let { count ->
        if (targetOptions.isEmpty()) openTabCount else count
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        tonalElevation = 8.dp,
        shadowElevation = 6.dp,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (targetOptions.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    targetOptions.forEach { target ->
                        AssistChip(
                            onClick = { onToggleTarget(target.tabId) },
                            leadingIcon = if (target.selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            label = { Text(target.label, maxLines = 1) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = onOpenTemplates, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "Prompt templates",
                        modifier = Modifier.size(18.dp)
                    )
                }
                OutlinedTextField(
                    value = prompt,
                    onValueChange = onPromptChange,
                    placeholder = {
                        Text(
                            AppStrings.tr(
                                appLanguage,
                                "Quick prompt to $activeLabel or selected…",
                                "أرسل أمراً سريعاً إلى $activeLabel أو التابات المحددة…"
                            )
                        )
                    },
                    maxLines = 3,
                    modifier = Modifier.weight(1f)
                )
                VoiceInputButton(
                    language = appLanguage,
                    enabled = !isSending,
                    onResult = { spoken ->
                        val next = if (prompt.isBlank()) spoken else "${prompt.trimEnd()} $spoken"
                        onPromptChange(next)
                    }
                )
                FilledTonalIconButton(
                    onClick = onSendActive,
                    enabled = prompt.isNotBlank() && !isSending,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send to active tab",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Hide quick bar",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = onOpenPersonaPicker,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Psychology,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (activePersona == null || activePersona.instruction.isBlank()) {
                                AppStrings.tr(appLanguage, "Persona: Default", "الشخصية: افتراضي")
                            } else {
                                "${AppStrings.tr(appLanguage, "Persona", "الشخصية")}: ${activePersona.name}"
                            },
                            maxLines = 1
                        )
                    }
                )
                AssistChip(
                    onClick = onSendCompare,
                    enabled = prompt.isNotBlank() && !isSending,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(AppStrings.tr(appLanguage, "Compare 2", "قارن نموذجين")) }
                )
                AssistChip(
                    onClick = onSendBroadcastAll,
                    enabled = prompt.isNotBlank() && selectedCount > 0 && !isSending,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(AppStrings.tr(appLanguage, "Ask selected ($selectedCount)", "اسأل المحدد ($selectedCount)")) }
                )
            }
        }
    }
}
