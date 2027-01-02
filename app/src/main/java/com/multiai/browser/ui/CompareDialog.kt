package com.multiai.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.multiai.browser.data.compare.ArenaOutcome
import com.multiai.browser.data.compare.CompareMetrics
import com.multiai.browser.data.compare.CompareSession
import com.multiai.browser.data.compare.CompareSide
import com.multiai.browser.data.compare.CompareSideStatus
import com.multiai.browser.data.compare.SavedCompareRecord
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings
import com.multiai.browser.data.settings.SavedPrompt
import com.multiai.browser.data.settings.SystemPersona
import com.multiai.browser.ui.components.MarkdownMessageView
import com.multiai.browser.ui.components.MenuBottomInset
import com.multiai.browser.ui.components.PromptLibraryDialog
import com.multiai.browser.ui.components.TtsSpeakerState
import com.multiai.browser.ui.components.VoiceInputButton
import com.multiai.browser.ui.components.rememberTtsSpeaker

/**
 * r354/r405: the compare view - one prompt, two providers, parallel execution, copy/TTS/open-tab actions,
 * searchable provider picker, prompt templates, and 3rd-AI judge synthesis.
 */
@Composable
fun CompareDialog(
    providers: List<Pair<String, String>>,
    openProviderIds: List<String> = emptyList(),
    savedPrompts: List<SavedPrompt> = emptyList(),
    compareHistory: List<SavedCompareRecord> = emptyList(),
    activePersona: SystemPersona? = null,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    blindMode: Boolean = false,
    votedOutcome: ArenaOutcome? = null,
    prompt: String,
    leftProviderId: String?,
    rightProviderId: String?,
    startFresh: Boolean = true,
    session: CompareSession?,
    isComparing: Boolean,
    onPromptChange: (String) -> Unit,
    onSelectLeft: (String) -> Unit,
    onSelectRight: (String) -> Unit,
    onToggleStartFresh: (Boolean) -> Unit = {},
    onToggleBlindMode: (Boolean) -> Unit = {},
    onSwapSides: () -> Unit = {},
    onCyclePersona: () -> Unit = {},
    onOpenPersonaPicker: () -> Unit = {},
    onCopyAnswer: (label: String, text: String) -> Unit = { _, _ -> },
    onJumpToTab: (String) -> Unit = {},
    onAskJudge: (String) -> Unit = {},
    onVoteOutcome: (ArenaOutcome) -> Unit = {},
    onOpenLeaderboard: () -> Unit = {},
    onExportHtml: () -> Unit = {},
    onExportJson: () -> Unit = {},
    onRestoreHistory: (SavedCompareRecord) -> Unit = {},
    onClearHistory: () -> Unit = {},
    aftercare: String,
    onStart: () -> Unit,
    onSaveDocument: () -> Unit,
    onDismiss: () -> Unit
) {
    val tts = rememberTtsSpeaker()
    var searchTargetIsLeft by remember { mutableStateOf<Boolean?>(null) }
    var showPromptPicker by remember { mutableStateOf(false) }
    var showJudgePicker by remember { mutableStateOf(false) }
    var showHistoryPicker by remember { mutableStateOf(false) }
    // Blind Arena hides the model identities of the current answer pair until the user votes. While it is
    // hiding, every control that prints the chosen provider names has to disappear too, or the mask is
    // pointless: the selectors and "Open:" chips above the answers used to keep the names on screen.
    val hideIdentity = blindMode && session != null && votedOutcome == null

    Dialog(
        onDismissRequest = {
            tts.stop()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 640.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Compare two models",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onOpenLeaderboard,
                            enabled = !isComparing
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.EmojiEvents,
                                contentDescription = "Arena leaderboard"
                            )
                        }
                        if (compareHistory.isNotEmpty()) {
                            TextButton(
                                onClick = { showHistoryPicker = true },
                                enabled = !isComparing
                            ) {
                                Text("History (${compareHistory.size})")
                            }
                        }
                        IconButton(
                            onClick = { showPromptPicker = true },
                            enabled = !isComparing
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = "Prompt templates"
                            )
                        }
                        IconButton(
                            onClick = onSwapSides,
                            enabled = !isComparing
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = "Swap providers"
                            )
                        }
                        TextButton(onClick = {
                            tts.stop()
                            onDismiss()
                        }) { Text("Close") }
                    }
                }

                Text(
                    text = "Sends the exact same prompt to both providers in parallel. Already-open tabs are reused.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = prompt,
                    onValueChange = onPromptChange,
                    label = { Text("Prompt") },
                    minLines = 3,
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            VoiceInputButton(
                                language = appLanguage,
                                enabled = !isComparing,
                                onResult = { spoken ->
                                    val next = if (prompt.isBlank()) spoken else "${prompt.trimEnd()} $spoken"
                                    onPromptChange(next)
                                }
                            )
                            if (prompt.isNotEmpty() && !isComparing) {
                                IconButton(onClick = { onPromptChange("") }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Clear prompt")
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                if (providers.size < 2) {
                    Text(
                        text = "This build has fewer than two providers, so there is nothing to compare.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (openProviderIds.isNotEmpty() && !hideIdentity) {
                    val openEntries = remember(openProviderIds, providers) {
                        openProviderIds.distinct().mapNotNull { id ->
                            providers.firstOrNull { it.first == id }
                        }
                    }
                    if (openEntries.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Open:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            openEntries.forEach { (id, label) ->
                                AssistChip(
                                    onClick = {
                                        when {
                                            leftProviderId.isNullOrBlank() || leftProviderId == id ->
                                                onSelectLeft(id)
                                            rightProviderId.isNullOrBlank() || rightProviderId != id ->
                                                onSelectRight(id)
                                            else -> onSelectLeft(id)
                                        }
                                    },
                                    label = { Text(label, maxLines = 1) }
                                )
                            }
                        }
                    }
                }

                if (!hideIdentity) {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stack = maxWidth < 380.dp
                        if (stack) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ProviderChooser(
                                    label = "Left",
                                    providers = providers,
                                    selectedId = leftProviderId,
                                    onSelect = onSelectLeft,
                                    onOpenSearch = { searchTargetIsLeft = true },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                ProviderChooser(
                                    label = "Right",
                                    providers = providers,
                                    selectedId = rightProviderId,
                                    onSelect = onSelectRight,
                                    onOpenSearch = { searchTargetIsLeft = false },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ProviderChooser(
                                    label = "Left",
                                    providers = providers,
                                    selectedId = leftProviderId,
                                    onSelect = onSelectLeft,
                                    onOpenSearch = { searchTargetIsLeft = true },
                                    modifier = Modifier.weight(1f)
                                )
                                ProviderChooser(
                                    label = "Right",
                                    providers = providers,
                                    selectedId = rightProviderId,
                                    onSelect = onSelectRight,
                                    onOpenSearch = { searchTargetIsLeft = false },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Start fresh chat in both tabs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Switch(
                            checked = startFresh,
                            onCheckedChange = onToggleStartFresh,
                            enabled = !isComparing
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AssistChip(
                            onClick = { onToggleBlindMode(!blindMode) },
                            enabled = !isComparing,
                            label = {
                                Text(
                                    AppStrings.tr(
                                        appLanguage,
                                        if (blindMode) "Blind Arena: ON" else "Blind Arena: OFF",
                                        if (blindMode) "تصويت أعمى: مفعل" else "تصويت أعمى: متوقف"
                                    ),
                                    maxLines = 1
                                )
                            }
                        )
                        AssistChip(
                            onClick = onOpenPersonaPicker,
                            enabled = !isComparing,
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
                        if (session != null && !isComparing) {
                            AssistChip(
                                onClick = {
                                    onToggleStartFresh(false)
                                    onPromptChange("")
                                },
                                label = { Text("Follow-up in both") }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onStart,
                            enabled = !isComparing && providers.size >= 2,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isComparing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                            }
                            Text(if (isComparing) "Comparing…" else "Send to both")
                        }
                        OutlinedButton(
                            onClick = onSaveDocument,
                            enabled = session != null && !isComparing && !hideIdentity,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save MD")
                        }
                        OutlinedButton(
                            onClick = onExportHtml,
                            enabled = session != null && !isComparing && !hideIdentity
                        ) {
                            Text("HTML")
                        }
                        OutlinedButton(
                            onClick = onExportJson,
                            enabled = session != null && !isComparing && !hideIdentity
                        ) {
                            Text("JSON")
                        }
                    }

                    val leftDisplayLabel = if (hideIdentity) "Model A" else session?.left?.providerLabel.orEmpty()
                    val rightDisplayLabel = if (hideIdentity) "Model B" else session?.right?.providerLabel.orEmpty()

                    val canJudge = session != null &&
                        !isComparing &&
                        !hideIdentity &&
                        session.left.status == CompareSideStatus.ANSWERED &&
                        session.right.status == CompareSideStatus.ANSWERED
                    if (session != null && !isComparing &&
                        session.left.status == CompareSideStatus.ANSWERED &&
                        session.right.status == CompareSideStatus.ANSWERED
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AssistChip(
                                    onClick = { onVoteOutcome(ArenaOutcome.LEFT_WIN) },
                                    leadingIcon = if (votedOutcome == ArenaOutcome.LEFT_WIN) {
                                        {
                                            Icon(
                                                Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    label = { Text("$leftDisplayLabel wins", maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                                AssistChip(
                                    onClick = { onVoteOutcome(ArenaOutcome.TIE) },
                                    leadingIcon = if (votedOutcome == ArenaOutcome.TIE) {
                                        {
                                            Icon(
                                                Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    label = { Text("Tie", maxLines = 1) }
                                )
                                AssistChip(
                                    onClick = { onVoteOutcome(ArenaOutcome.RIGHT_WIN) },
                                    leadingIcon = if (votedOutcome == ArenaOutcome.RIGHT_WIN) {
                                        {
                                            Icon(
                                                Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    label = { Text("$rightDisplayLabel wins", maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (canJudge) {
                                OutlinedButton(
                                    onClick = { showJudgePicker = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Gavel,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Ask a 3rd AI to judge & synthesize")
                                }
                            }
                        }
                    }

                Text(
                    text = if (hideIdentity) {
                        "Blind mode active: vote for Model A, Model B, or Tie to reveal which AI answered each side."
                    } else aftercare,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (session != null) {
                    val diff = remember(session) { CompareMetrics.summarize(session) }
                    if (diff != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 1.dp,
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                val fasterShown = when (diff.fasterSide) {
                                    session.left.providerLabel -> leftDisplayLabel
                                    session.right.providerLabel -> rightDisplayLabel
                                    else -> diff.fasterSide
                                }
                                Text(
                                    text = "Metrics · Word overlap ${diff.overlapPercent}%" +
                                        (fasterShown?.let {
                                            " · $it faster by " + String.format(
                                                java.util.Locale.US,
                                                "%.1fs",
                                                diff.fasterMarginMs / 1000.0
                                            )
                                        }.orEmpty()),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "$leftDisplayLabel: ${diff.left.words}w, ${diff.left.codeBlocks} code · " +
                                        "$rightDisplayLabel: ${diff.right.words}w, ${diff.right.codeBlocks} code",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (diff.leftUniqueTerms.isNotEmpty() || diff.rightUniqueTerms.isNotEmpty()) {
                                    Text(
                                        text = "Distinct terms · $leftDisplayLabel: " +
                                            diff.leftUniqueTerms.joinToString(", ").ifBlank { "—" } +
                                            " | $rightDisplayLabel: " +
                                            diff.rightUniqueTerms.joinToString(", ").ifBlank { "—" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                    val shownLeft = if (hideIdentity) {
                        session.left.copy(providerLabel = "Model A", modelLabel = "blind mode", tabId = "")
                    } else session.left
                    val shownRight = if (hideIdentity) {
                        session.right.copy(providerLabel = "Model B", modelLabel = "blind mode", tabId = "")
                    } else session.right
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        if (maxWidth >= 580.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CompareSideCard(
                                    side = shownLeft,
                                    tts = tts,
                                    onCopy = { onCopyAnswer(shownLeft.providerLabel, shownLeft.answer) },
                                    onCopyCode = { lang, code ->
                                        onCopyAnswer("${shownLeft.providerLabel} ($lang)", code)
                                    },
                                    onJump = { onJumpToTab(shownLeft.tabId) },
                                    modifier = Modifier.weight(1f)
                                )
                                CompareSideCard(
                                    side = shownRight,
                                    tts = tts,
                                    onCopy = { onCopyAnswer(shownRight.providerLabel, shownRight.answer) },
                                    onCopyCode = { lang, code ->
                                        onCopyAnswer("${shownRight.providerLabel} ($lang)", code)
                                    },
                                    onJump = { onJumpToTab(shownRight.tabId) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                CompareSideCard(
                                    side = shownLeft,
                                    tts = tts,
                                    onCopy = { onCopyAnswer(shownLeft.providerLabel, shownLeft.answer) },
                                    onCopyCode = { lang, code ->
                                        onCopyAnswer("${shownLeft.providerLabel} ($lang)", code)
                                    },
                                    onJump = { onJumpToTab(shownLeft.tabId) }
                                )
                                CompareSideCard(
                                    side = shownRight,
                                    tts = tts,
                                    onCopy = { onCopyAnswer(shownRight.providerLabel, shownRight.answer) },
                                    onCopyCode = { lang, code ->
                                        onCopyAnswer("${shownRight.providerLabel} ($lang)", code)
                                    },
                                    onJump = { onJumpToTab(shownRight.tabId) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    searchTargetIsLeft?.let { isLeft ->
        SearchableProviderPickerDialog(
            title = if (isLeft) "Choose Left provider" else "Choose Right provider",
            providers = providers,
            selectedId = if (isLeft) leftProviderId else rightProviderId,
            onSelect = { id ->
                if (isLeft) onSelectLeft(id) else onSelectRight(id)
                searchTargetIsLeft = null
            },
            onDismiss = { searchTargetIsLeft = null }
        )
    }

    if (showJudgePicker && session != null) {
        val excluded = setOf(session.left.providerId, session.right.providerId)
        val judgeCandidates = providers.filterNot { it.first in excluded || it.first == "generic" }
        SearchableProviderPickerDialog(
            title = "Pick a 3rd AI judge",
            providers = judgeCandidates,
            selectedId = null,
            onSelect = { id ->
                showJudgePicker = false
                tts.stop()
                onAskJudge(id)
            },
            onDismiss = { showJudgePicker = false }
        )
    }

    if (showPromptPicker) {
        PromptLibraryDialog(
            onDismiss = { showPromptPicker = false },
            savedPrompts = savedPrompts,
            onInsert = { chosen ->
                onPromptChange(chosen.text)
            }
        )
    }

    if (showHistoryPicker) {
        AlertDialog(
            onDismissRequest = { showHistoryPicker = false },
            title = { Text("Compare history (${compareHistory.size})") },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(compareHistory, key = { it.id }) { item ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 2.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onRestoreHistory(item)
                                    showHistoryPicker = false
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "${item.session.left.providerLabel} vs ${item.session.right.providerLabel}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = item.session.prompt,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    onClearHistory()
                    showHistoryPicker = false
                }) { Text("Clear") }
            },
            confirmButton = {
                TextButton(onClick = { showHistoryPicker = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun SearchableProviderPickerDialog(
    title: String,
    providers: List<Pair<String, String>>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(providers, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) providers
        else providers.filter { (id, label) ->
            label.lowercase().contains(q) || id.lowercase().contains(q)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search ${providers.size} providers") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                ) {
                    items(filtered, key = { it.first }) { (id, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(id) }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (id == selectedId) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

/**
 * r396: one side of the compare, as a labelled chooser.
 */
@Composable
private fun ProviderChooser(
    label: String,
    providers: List<Pair<String, String>>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onOpenSearch: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    val selectedLabel = providers.firstOrNull { it.first == selectedId }?.second ?: "Choose a provider"
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            IconButton(onClick = onOpenSearch, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "Search $label provider",
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Box {
            OutlinedButton(
                onClick = { open = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = selectedLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                modifier = Modifier.heightIn(max = 320.dp)
            ) {
                providers.forEach { (providerId, providerLabel) ->
                    DropdownMenuItem(
                        text = { Text(providerLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            open = false
                            onSelect(providerId)
                        },
                        trailingIcon = if (providerId == selectedId) {
                            {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        } else {
                            null
                        }
                    )
                }
                MenuBottomInset()
            }
        }
    }
}

/** One side: who answered, latency/length stats, Copy/TTS/Open actions, and answer or error reason. */
@Composable
private fun CompareSideCard(
    side: CompareSide,
    tts: TtsSpeakerState,
    onCopy: () -> Unit,
    onCopyCode: (language: String, code: String) -> Unit,
    onJump: () -> Unit,
    modifier: Modifier = Modifier
) {
    val speakId = "compare_${side.providerId}_${side.tabId}"
    val isSpeaking = tts.activeId == speakId
    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = side.providerLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    val meta = buildString {
                        append(side.modelLabel)
                        if (side.latencyMs > 0L) {
                            append(" · ")
                            append(String.format(java.util.Locale.US, "%.1fs", side.latencyMs / 1000.0))
                        }
                        if (side.status == CompareSideStatus.ANSWERED) {
                            append(" · ${side.answer.length} chars")
                        }
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (side.status == CompareSideStatus.ANSWERED) {
                        IconButton(
                            onClick = { tts.toggle(speakId, side.answer) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Rounded.Stop else Icons.Rounded.VolumeUp,
                                contentDescription = if (isSpeaking) "Stop reading" else "Read aloud",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(onClick = onCopy, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy answer",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (side.tabId.isNotBlank()) {
                        IconButton(
                            onClick = {
                                tts.stop()
                                onJump()
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInBrowser,
                                contentDescription = "Open tab",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            when (side.status) {
                CompareSideStatus.WAITING -> Text(
                    text = "Waiting.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                CompareSideStatus.SENDING -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Sending & waiting for reply…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                CompareSideStatus.ANSWERED -> MarkdownMessageView(
                    text = side.answer,
                    onCopyCode = onCopyCode
                )
                CompareSideStatus.FAILED -> Text(
                    text = "Failed: " + side.failureReason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
