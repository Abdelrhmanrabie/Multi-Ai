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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.export.MarkdownParser
import com.multiai.browser.data.export.RichMdBlock
import com.multiai.browser.data.export.pdf.PdfBlockKind
import com.multiai.browser.data.export.pdf.PdfBlocks
import com.multiai.browser.data.local.ChatTranscriptEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class ReaderTurn(
    val heading: String,
    val role: String,
    val body: String,
    val hasCode: Boolean
)

/**
 * In-app reader for any saved Markdown transcript, with clickable outline jump pills (Ophel-style),
 * per-turn copy, and TTS read-aloud.
 */
private enum class ReaderTurnFilter { ALL, QUESTIONS, CODE }
private enum class ReaderPaperStyle { DEFAULT, SEPIA, HIGH_CONTRAST }

@Composable
fun TranscriptReaderDialog(
    transcript: ChatTranscriptEntity,
    onCopyText: (label: String, text: String) -> Unit,
    onExportHtml: ((ChatTranscriptEntity) -> Unit)? = null,
    onExportJson: ((ChatTranscriptEntity) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var turns by remember(transcript.id) { mutableStateOf<List<ReaderTurn>?>(null) }
    var textScale by remember { mutableStateOf(1f) }
    var filter by remember { mutableStateOf(ReaderTurnFilter.ALL) }
    var paperStyle by remember { mutableStateOf(ReaderPaperStyle.DEFAULT) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val tts = rememberTtsSpeaker()

    LaunchedEffect(transcript.id, transcript.transcriptFilePath) {
        val parsed = withContext(Dispatchers.IO) {
            val md = runCatching { File(transcript.transcriptFilePath).readText(Charsets.UTF_8) }.getOrNull()
                ?: return@withContext emptyList<ReaderTurn>()
            val blocks = PdfBlocks.fromMarkdown(md)
            val grouped = ArrayList<ReaderTurn>()
            var currentHeading = ""
            var currentRole = "assistant"
            val buf = StringBuilder()
            var hasCode = false

            fun flush() {
                if (buf.isNotBlank()) {
                    grouped.add(
                        ReaderTurn(
                            heading = currentHeading.ifBlank { "Turn ${grouped.size + 1}" },
                            role = currentRole,
                            body = buf.toString().trim(),
                            hasCode = hasCode
                        )
                    )
                }
                buf.setLength(0)
                hasCode = false
            }

            for (block in blocks) {
                when (block.kind) {
                    PdfBlockKind.TITLE, PdfBlockKind.META -> Unit
                    PdfBlockKind.HEADING -> {
                        if (block.text.startsWith("Turn ", ignoreCase = true)) {
                            flush()
                            currentHeading = block.text
                            currentRole = "assistant"
                        } else {
                            if (buf.isNotEmpty()) buf.append("\n\n")
                            buf.append(block.text)
                        }
                    }
                    PdfBlockKind.ROLE -> {
                        currentRole = block.text.lowercase()
                    }
                    PdfBlockKind.CODE -> {
                        hasCode = true
                        if (buf.isNotEmpty()) buf.append("\n\n")
                        buf.append("```").append(block.language).append('\n')
                            .append(block.text).append("\n```")
                    }
                    PdfBlockKind.PARAGRAPH -> {
                        if (buf.isNotEmpty()) buf.append("\n\n")
                        buf.append(block.text)
                    }
                }
            }
            flush()
            grouped
        }
        turns = parsed
    }

    AlertDialog(
        onDismissRequest = {
            tts.stop()
            onDismiss()
        },
        title = {
            Text(
                text = transcript.pageTitle.ifBlank { transcript.providerLabel },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            val loaded = turns
            if (loaded == null) {
                Text("Loading conversation…", style = MaterialTheme.typography.bodyMedium)
            } else if (loaded.isEmpty()) {
                Text(
                    "No readable turns were found in this transcript file.",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                val visibleTurns = remember(loaded, filter) {
                    when (filter) {
                        ReaderTurnFilter.ALL -> loaded
                        ReaderTurnFilter.QUESTIONS -> loaded.filter { it.role.equals("user", ignoreCase = true) }
                        ReaderTurnFilter.CODE -> loaded.filter { it.hasCode }
                    }
                }
                val userOutline = remember(visibleTurns) {
                    visibleTurns.mapIndexedNotNull { index, turn ->
                        if (turn.role.equals("user", ignoreCase = true)) index to turn else null
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${transcript.providerLabel} · ${loaded.size} turns",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AssistChip(
                            onClick = { textScale = (textScale - 0.1f).coerceAtLeast(0.85f) },
                            label = { Text("A-") }
                        )
                        AssistChip(
                            onClick = { textScale = (textScale + 0.1f).coerceAtMost(1.45f) },
                            label = { Text("A+") }
                        )
                        AssistChip(
                            onClick = {
                                paperStyle = when (paperStyle) {
                                    ReaderPaperStyle.DEFAULT -> ReaderPaperStyle.SEPIA
                                    ReaderPaperStyle.SEPIA -> ReaderPaperStyle.HIGH_CONTRAST
                                    ReaderPaperStyle.HIGH_CONTRAST -> ReaderPaperStyle.DEFAULT
                                }
                            },
                            label = {
                                Text(
                                    when (paperStyle) {
                                        ReaderPaperStyle.DEFAULT -> "Theme: Auto"
                                        ReaderPaperStyle.SEPIA -> "Theme: Sepia"
                                        ReaderPaperStyle.HIGH_CONTRAST -> "Theme: High"
                                    }
                                )
                            }
                        )
                        FilterChip(
                            selected = filter == ReaderTurnFilter.ALL,
                            onClick = { filter = ReaderTurnFilter.ALL },
                            label = { Text("All") }
                        )
                        FilterChip(
                            selected = filter == ReaderTurnFilter.QUESTIONS,
                            onClick = { filter = ReaderTurnFilter.QUESTIONS },
                            label = { Text("Q") }
                        )
                        FilterChip(
                            selected = filter == ReaderTurnFilter.CODE,
                            onClick = { filter = ReaderTurnFilter.CODE },
                            label = { Text("Code") }
                        )
                    }
                    if (userOutline.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            userOutline.forEach { (idx, q) ->
                                val preview = q.body.lineSequence().firstOrNull().orEmpty().take(24)
                                AssistChip(
                                    onClick = { scope.launch { listState.animateScrollToItem(idx) } },
                                    label = { Text("Q${idx + 1}: $preview", maxLines = 1) }
                                )
                            }
                        }
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 370.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(visibleTurns, key = { idx, t -> "${t.heading}_$idx" }) { idx, turn ->
                            val isUser = turn.role.equals("user", ignoreCase = true)
                            val speakId = "reader_${transcript.id}_$idx"
                            val isSpeaking = tts.activeId == speakId
                            val cardColor = when (paperStyle) {
                                ReaderPaperStyle.SEPIA -> if (isUser) Color(0xFFEBDDC6) else Color(0xFFF6EFE0)
                                ReaderPaperStyle.HIGH_CONTRAST -> MaterialTheme.colorScheme.surfaceContainerHighest
                                ReaderPaperStyle.DEFAULT -> if (isUser) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                tonalElevation = if (isUser) 1.dp else 3.dp,
                                color = cardColor,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${turn.heading} · ${turn.role.uppercase()}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Row {
                                            IconButton(
                                                onClick = { tts.toggle(speakId, turn.body) },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isSpeaking) Icons.Rounded.Stop else Icons.Rounded.VolumeUp,
                                                    contentDescription = if (isSpeaking) "Stop" else "Read aloud",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    onCopyText(turn.heading, turn.body)
                                                },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ContentCopy,
                                                    contentDescription = "Copy turn",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                    MarkdownMessageView(
                                        text = turn.body,
                                        textScale = textScale,
                                        onCopyCode = { lang, code ->
                                            onCopyText("${turn.heading} ($lang)", code)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val allText = turns?.joinToString("\n\n") { "${it.heading} (${it.role})\n${it.body}" }.orEmpty()
                val allCode = remember(turns) {
                    turns.orEmpty()
                        .flatMap { t -> MarkdownParser.parse(t.body).filterIsInstance<RichMdBlock.Code>() }
                        .joinToString("\n\n") { block -> "// [${block.language}]\n${block.code}" }
                }
                if (allText.isNotBlank()) {
                    TextButton(onClick = { onCopyText(transcript.pageTitle.ifBlank { "Transcript" }, allText) }) {
                        Text("Copy all")
                    }
                }
                if (allCode.isNotBlank()) {
                    TextButton(onClick = { onCopyText("Code snippets", allCode) }) {
                        Text("Code")
                    }
                }
                if (onExportHtml != null) {
                    TextButton(onClick = { onExportHtml(transcript) }) { Text("HTML") }
                }
                if (onExportJson != null) {
                    TextButton(onClick = { onExportJson(transcript) }) { Text("JSON") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                tts.stop()
                onDismiss()
            }) {
                Text("Close")
            }
        }
    )
}
