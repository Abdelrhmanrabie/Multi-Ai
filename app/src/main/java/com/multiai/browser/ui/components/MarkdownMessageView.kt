package com.multiai.browser.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private sealed interface MessageSegment {
    data class Heading(val text: String) : MessageSegment
    data class Prose(val text: String) : MessageSegment
    data class Code(val language: String, val code: String) : MessageSegment
}

private fun parseMessageSegments(markdown: String): List<MessageSegment> {
    val out = ArrayList<MessageSegment>()
    val prose = StringBuilder()
    val code = StringBuilder()
    var inCode = false
    var lang = ""

    fun flushProse() {
        if (prose.isNotBlank()) {
            out.add(MessageSegment.Prose(prose.toString().trim()))
        }
        prose.setLength(0)
    }

    for (raw in markdown.split("\n")) {
        val trimmed = raw.trim()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                flushProse()
                inCode = true
                lang = trimmed.removePrefix("```").trim()
                code.setLength(0)
            } else {
                out.add(MessageSegment.Code(lang.ifBlank { "code" }, code.toString().trimEnd()))
                inCode = false
                lang = ""
            }
            continue
        }
        if (inCode) {
            code.append(raw).append('\n')
        } else if (trimmed.startsWith("#")) {
            flushProse()
            out.add(MessageSegment.Heading(trimmed.trimStart('#').trim()))
        } else if (trimmed.isEmpty()) {
            flushProse()
        } else {
            if (prose.isNotEmpty()) prose.append('\n')
            prose.append(raw)
        }
    }
    if (inCode && code.isNotEmpty()) {
        out.add(MessageSegment.Code(lang.ifBlank { "code" }, code.toString().trimEnd()))
    }
    flushProse()
    return out
}

/**
 * Renders AI Markdown answers with styled headings, prose, and fenced code blocks
 * featuring a language header and one-tap Copy Code button (LobeChat / Open WebUI style).
 */
@Composable
fun MarkdownMessageView(
    text: String,
    onCopyCode: (language: String, code: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val segments = remember(text) { parseMessageSegments(text) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        segments.forEach { seg ->
            when (seg) {
                is MessageSegment.Heading -> Text(
                    text = seg.text,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                is MessageSegment.Prose -> Text(
                    text = seg.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                is MessageSegment.Code -> Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = seg.language,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            IconButton(
                                onClick = { onCopyCode(seg.language, seg.code) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy code",
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Text(
                            text = seg.code,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                        )
                    }
                }
            }
        }
    }
}
