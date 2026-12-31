package com.multiai.browser.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.local.MemoryEntity
import com.multiai.browser.data.MemoryContext
import com.multiai.browser.data.settings.ProviderCooldowns

/**
 * r272: the surfaces the new shell needs that our old chrome used to provide.
 *
 * Their app has none of these; they exist because our functions have to stay reachable once the tab strip and
 * the address bar are gone. Each one is a move of something that already worked, not a new capability, except
 * scroll-to-top which is a five-line script and was asked for by name.
 */

/** One open tab in the active-services list: what is open, and which one is on screen. */
data class ActiveServiceRow(
    val tabId: String,
    val label: String,
    val providerLabel: String,
    val isActive: Boolean,
    val inRam: Boolean = false,
    val contextChars: Int = 0,
    val isDesktopMode: Boolean = false
)

/**
 * Their `ActiveServicesDialog`: the list of open services, which one is on screen, close one, close the rest.
 *
 * This is the replacement for the tab strip, so it does the three things the strip did: show what is open, say
 * which is on screen, and close. "Close others" is here because the strip's swipe-to-close is gone and a user
 * with eight tabs should not have to tap eight times.
 */
@Composable
fun ActiveServicesDialog(
    rows: List<ActiveServiceRow>,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onCloseOthers: (String) -> Unit,
    onOpenInSplit: (String) -> Unit = {},
    onTrimBackgroundTabs: () -> Unit = {},
    /**
     * r390: the second way in to another account tab. This dialog is the list of open services, so it is where a
     * person looks to open one more; the menu carries the first way in.
     */
    onAddAccount: () -> Unit,
    onDismiss: () -> Unit
) {
    val inRamCount = rows.count { it.inRam }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Open services (${rows.size})")
                if (inRamCount > 1) {
                    TextButton(onClick = onTrimBackgroundTabs) {
                        Text("Free RAM ($inRamCount)")
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (rows.isEmpty()) {
                    Text("Nothing is open.", style = MaterialTheme.typography.bodyMedium)
                }
                // r272: the deviation, said where he will see it. The tab strip is gone by his own instruction, so
                // this list is now the only place open tabs are shown and the only way to move between them.
                Text(
                    text = "The tab strip is gone. This list is where open tabs live now.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
                rows.forEach { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSelect(row.tabId) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = row.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (row.isActive) FontWeight.SemiBold else FontWeight.Normal
                            )
                            val statusParts = buildList {
                                add(row.providerLabel)
                                if (row.isActive) add("on screen")
                                add(if (row.inRam) "in RAM" else "parked")
                                if (row.contextChars > 0) add(formatCharCount(row.contextChars))
                                if (row.isDesktopMode) add("Desktop")
                            }
                            Text(
                                text = statusParts.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (row.inRam && !row.isActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        if (rows.size > 1) {
                            if (!row.isActive) {
                                TextButton(onClick = {
                                    onOpenInSplit(row.tabId)
                                    onDismiss()
                                }) {
                                    Text("Split", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            TextButton(onClick = { onCloseOthers(row.tabId) }) {
                                Text("Others", style = MaterialTheme.typography.labelMedium)
                            }
                            IconButton(onClick = { onClose(row.tabId) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Close ${row.label}",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            // r390: an action, not a dismissal, so it sits on the left where the secondary button goes. It is drawn
            // whether or not anything is open: a list of nothing is exactly when a person wants to add one.
            TextButton(onClick = onAddAccount) { Text("Add account") }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

/**
 * Provider status: the cooldown list that has been rendering inside Settings since r177, moved into a dialog so
 * the shell has somewhere to show it. The sentence is the same one the settings screen prints.
 */
@Composable
fun ProviderStatusDialog(
    rows: List<ProviderCooldowns.StatusRow>,
    nowEpochMs: Long,
    onTryAgain: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Provider status") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (rows.isEmpty()) {
                    Text(
                        "No provider is configured yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("${row.position}.", style = MaterialTheme.typography.labelLarge)
                        Text(row.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(
                            text = row.state ?: row.lastGoodLabel(nowEpochMs) ?: "ready",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (row.ready) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                        if (!row.ready) {
                            TextButton(onClick = { onTryAgain(row.baseUrl) }) {
                                Text("Try again", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

/** Memory: the list, the field, delete one, delete all. Everything here already existed inside Settings. */
@Composable
fun MemoryDialog(
    memories: List<MemoryEntity>,
    status: String,
    onRemember: (String) -> Unit,
    onForget: (Long) -> Unit,
    onForgetAll: () -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Memory") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Notes you asked the app to remember. They are shown to a provider only as part of a " +
                        "request you started.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Something to remember") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            onRemember(draft)
                            draft = ""
                        },
                        enabled = draft.isNotBlank()
                    ) { Text("Remember this") }
                    OutlinedButton(onClick = onForgetAll, enabled = memories.isNotEmpty()) { Text("Delete all") }
                }
                if (status.isNotBlank()) {
                    Text(status, style = MaterialTheme.typography.bodySmall)
                }
                if (memories.isEmpty()) {
                    Text(
                        "Nothing is stored yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                memories.forEach { memory ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(memory.content, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = MemoryContext.provenanceOf(memory),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { onForget(memory.id) }) { Text("Delete") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

/** About. Their app has one; ours did not, and the menu needs a home for it. */
@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    // r390: the sentence below points at NOTICE.txt, so the app has to be able to show it. Until this existed the
    // text named a file that shipped inside the build and that no screen could open, which is the same kind of
    // claim-without-a-mechanism the round set out to remove.
    var showNotice by remember { mutableStateOf(false) }
    var noticeText by remember { mutableStateOf("") }
    val context = LocalContext.current
    LaunchedEffect(showNotice) {
        if (showNotice && noticeText.isEmpty()) {
            noticeText = runCatching {
                context.assets.open("NOTICE.txt").bufferedReader().use { it.readText() }
            }.getOrElse { "NOTICE.txt could not be read from this build: ${it.message}" }
        }
    }
    if (showNotice) {
        AlertDialog(
            onDismissRequest = { showNotice = false },
            title = { Text("NOTICE.txt") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(noticeText, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showNotice = false }) { Text("Back") } }
        )
    } else {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("MultiAI") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "One browser window per AI service, with capture, handoff, summarisation and memory " +
                        "on top of it.",
                    style = MaterialTheme.typography.bodyMedium
                )
                // r390: the old sentence said "the capture, the summariser and the memory are ours", and the code
                // records otherwise in its own citations: the capture formats follow promptfold, chatgpt-exporter,
                // ophel and MoveChat, and the share flow follows ChatHub. This says what the tree says.
                Text(
                    "The provider list and the shape of this screen come from aihub (GPL-3.0). The capture " +
                        "formats, the PDF and image layouts, the archive and the share flow follow promptfold " +
                        "(MIT), ophel (GPL-3.0), chatgpt-exporter (MIT), ai-chat-exporter (MIT), MoveChat (MIT) " +
                        "and ChatHub (GPL-3.0). Each project is named with its commit and its licence in " +
                        "NOTICE.txt, which is inside this build.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = { showNotice = true }) { Text("Read NOTICE.txt") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
    }
}
