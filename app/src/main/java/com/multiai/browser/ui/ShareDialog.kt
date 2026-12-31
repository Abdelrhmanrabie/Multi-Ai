package com.multiai.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.multiai.browser.data.share.ShareDestination
import com.multiai.browser.data.share.ShareDocument

/**
 * r355: the confirm a share has to pass, and the exact payload it would send.
 *
 * The shape follows ChatHub's share confirm (`src/app/components/Share/ShareGPTView.tsx:34-40`, commit `852efba0`,
 * GPL-3.0): a sentence that names the host and the word public, printed **before** the button, and the upload only
 * on a press. Here the sentence is generated from the document itself, and the document's own opening is shown
 * under it, so "what leaves the device" is not a description but the thing.
 *
 * With no host configured the confirm button is disabled and the sentence says nothing will be uploaded: the
 * screen cannot promise a link it has no way to make.
 */
@Composable
fun ShareDialog(
    document: ShareDocument,
    destination: ShareDestination,
    confirmSentence: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 620.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Share this conversation?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = confirmSentence,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "The text itself",
                    style = MaterialTheme.typography.labelLarge
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                ) {
                    Text(
                        text = document.text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }
                if (!destination.configured) {
                    Text(
                        text = "Nothing can be uploaded from this build: no share host is configured. " +
                            "Choosing one is the owner's decision, and until it is chosen this confirm cannot " +
                            "produce a link.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onConfirm,
                        enabled = destination.configured,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Yes, upload it")
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("No")
                    }
                }
            }
        }
    }
}
