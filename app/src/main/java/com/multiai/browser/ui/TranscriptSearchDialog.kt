package com.multiai.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.export.TranscriptLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * r367: the saved captures, searchable. r369: through an index on disk. r370: and the index holds locators, so the
 * text is read when it is needed.
 *
 * The reading, the matching and the index are [TranscriptLibrary]'s and are tested there; this file is the surface.
 * Three things it does deliberately:
 *
 * - the index is built off the main thread, so opening the screen shows "Reading the saved captures…" instead of
 *   freezing the page behind it;
 * - a search reads the capture files that could match, so it runs off the main thread after a short pause in typing,
 *   and the dialog says "Searching the saved captures…" while it does. Typing quickly runs one search, not one per key;
 * - opening a result reads exactly that turn's bytes back from its file, which is why the index can stay small, and
 *   the dialog says "Reading the turn…" for the moment that takes.
 */
@Composable
fun TranscriptSearchDialog(directory: File, onDismiss: () -> Unit) {
    var index by remember(directory) { mutableStateOf<TranscriptLibrary.Index?>(null) }
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<TranscriptLibrary.Result?>(null) }
    var searching by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<TranscriptLibrary.Match?>(null) }
    var selectedText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(directory) {
        index = withContext(Dispatchers.IO) { TranscriptLibrary.load(directory) }
    }

    LaunchedEffect(index, query) {
        val loaded = index ?: return@LaunchedEffect
        if (query.isBlank()) {
            result = TranscriptLibrary.search(loaded, query)
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(250L)
        result = withContext(Dispatchers.IO) { TranscriptLibrary.search(loaded, query) }
        searching = false
    }

    LaunchedEffect(selected) {
        val match = selected ?: return@LaunchedEffect
        selectedText = withContext(Dispatchers.IO) { TranscriptLibrary.turnText(match.capture, match.turn) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(selected?.capture?.title ?: "Search saved chats")
        },
        text = {
            val open = selected
            val found = result
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    open != null -> {
                        Text(
                            text = open.capture.provider + " · turn " + (open.turn.index + 1) +
                                " (" + open.turn.role + ") · line " + open.lineInFile,
                            style = MaterialTheme.typography.labelSmall
                        )
                        val body = selectedText
                        Text(
                            text = body ?: "Reading the turn…",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .heightIn(max = 360.dp)
                                .verticalScroll(rememberScrollState())
                        )
                        if (body == null) {
                            Text(
                                text = "If this does not load, the capture file has changed or been removed.",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    index == null -> {
                        Text("Reading the saved captures…", style = MaterialTheme.typography.bodyMedium)
                    }
                    else -> {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            label = { Text("Words, or \"a phrase\"") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (searching) {
                            Text("Searching the saved captures…", style = MaterialTheme.typography.bodySmall)
                        }
                        found?.let { Text(it.sentence(), style = MaterialTheme.typography.bodySmall) }
                        if (found != null && found.matches.isNotEmpty()) {
                            LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                                items(found.matches) { match ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { selected = match }
                                            .padding(vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = match.capture.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = match.capture.provider + " · turn " +
                                                (match.turn.index + 1) + " (" + match.turn.role + ") · line " +
                                                match.lineInFile,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        Text(match.snippet, style = MaterialTheme.typography.bodySmall)
                                        // r372: a capture whose header claims more turns than its file holds was
                                        // written by something that stopped part way. Saying so beside the result is
                                        // the difference between a short capture and a complete one that is short.
                                        // r376: and a capture whose own file says pages of it could not be read. The
                                        // sentence comes from TranscriptLibrary.shortfall, the same function the
                                        // search sentence counts with, so the row and the count cannot disagree.
                                        val shortfall = TranscriptLibrary.shortfall(match.capture)
                                        if (shortfall != null) {
                                            Text(
                                                text = shortfall,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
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
            if (selected == null) {
                TextButton(onClick = onDismiss) { Text("Close") }
            } else {
                TextButton(onClick = { selected = null; selectedText = null }) { Text("Back to results") }
            }
        }
    )
}
