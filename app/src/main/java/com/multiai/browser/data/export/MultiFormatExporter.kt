package com.multiai.browser.data.export

import com.multiai.browser.data.export.pdf.PdfBlockKind
import com.multiai.browser.data.export.pdf.PdfBlocks
import org.json.JSONArray
import org.json.JSONObject

/**
 * Multi-format conversation exporter (Ophel / ai-chat-exporter pattern):
 * converts saved MultiAI Markdown transcripts into self-contained HTML or structured JSON.
 */
object MultiFormatExporter {

    private data class ParsedTurn(
        val number: Int,
        val role: String,
        val bodyMarkdown: String,
        val codeBlocks: List<Pair<String, String>>
    )

    private fun parseTurns(markdown: String): Pair<String, List<ParsedTurn>> {
        val blocks = PdfBlocks.fromMarkdown(markdown)
        var title = "AI Conversation"
        val turns = ArrayList<ParsedTurn>()
        var currentNumber = 0
        var currentRole = "assistant"
        val body = StringBuilder()
        val codes = ArrayList<Pair<String, String>>()

        fun flush() {
            if (body.isNotBlank() || codes.isNotEmpty()) {
                turns.add(
                    ParsedTurn(
                        number = if (currentNumber > 0) currentNumber else turns.size + 1,
                        role = currentRole,
                        bodyMarkdown = body.toString().trim(),
                        codeBlocks = codes.toList()
                    )
                )
            }
            body.setLength(0)
            codes.clear()
        }

        for (block in blocks) {
            when (block.kind) {
                PdfBlockKind.TITLE -> if (title == "AI Conversation" && block.text.isNotBlank()) {
                    title = block.text
                }
                PdfBlockKind.META -> Unit
                PdfBlockKind.HEADING -> {
                    if (block.text.startsWith("Turn ", ignoreCase = true)) {
                        flush()
                        currentNumber = block.text.removePrefix("Turn ").trim().toIntOrNull() ?: (turns.size + 1)
                        currentRole = "assistant"
                    } else {
                        if (body.isNotEmpty()) body.append("\n\n")
                        body.append("## ").append(block.text)
                    }
                }
                PdfBlockKind.ROLE -> currentRole = block.text.lowercase()
                PdfBlockKind.CODE -> {
                    codes.add(block.language to block.text)
                    if (body.isNotEmpty()) body.append("\n\n")
                    body.append("```").append(block.language).append('\n')
                        .append(block.text).append("\n```")
                }
                PdfBlockKind.PARAGRAPH -> {
                    if (body.isNotEmpty()) body.append("\n\n")
                    body.append(block.text)
                }
            }
        }
        flush()
        return title to turns
    }

    fun toJson(
        markdown: String,
        providerLabel: String,
        sourceUrl: String,
        savedAtMs: Long
    ): String {
        val (title, turns) = parseTurns(markdown)
        val root = JSONObject()
        root.put("format", "multiai.transcript.json")
        root.put("version", 1)
        root.put("title", title)
        root.put("provider", providerLabel)
        root.put("sourceUrl", sourceUrl)
        root.put("savedAtEpochMs", savedAtMs)
        val arr = JSONArray()
        turns.forEach { turn ->
            val obj = JSONObject()
            obj.put("turn", turn.number)
            obj.put("role", turn.role)
            obj.put("content", turn.bodyMarkdown)
            val codeArr = JSONArray()
            turn.codeBlocks.forEach { (lang, code) ->
                codeArr.put(
                    JSONObject().apply {
                        put("language", lang)
                        put("code", code)
                    }
                )
            }
            obj.put("codeBlocks", codeArr)
            arr.put(obj)
        }
        root.put("turns", arr)
        return root.toString(2)
    }

    fun toHtml(
        markdown: String,
        providerLabel: String,
        sourceUrl: String
    ): String {
        val (title, turns) = parseTurns(markdown)
        return buildString {
            appendLine("<!doctype html>")
            appendLine("<html lang=\"en\"><head><meta charset=\"utf-8\">")
            appendLine("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            appendLine("<title>${esc(title)}</title>")
            appendLine(
                "<style>" +
                    ":root{color-scheme:light dark;font-family:system-ui,-apple-system,sans-serif;}" +
                    "body{max-width:860px;margin:0 auto;padding:24px 16px;line-height:1.6;background:#f8fafc;color:#0f172a;}" +
                    "@media(prefers-color-scheme:dark){body{background:#0f172a;color:#e2e8f0;}.turn{background:#1e293b;border-color:#334155;}.user{background:#172554;}pre{background:#020617;}}" +
                    ".meta{color:#64748b;font-size:0.9rem;margin-bottom:20px;}" +
                    ".turn{border:1px solid #cbd5e1;border-radius:14px;padding:14px 16px;margin-bottom:14px;background:#fff;}" +
                    ".user{background:#eff6ff;}" +
                    ".role{font-size:0.78rem;font-weight:700;text-transform:uppercase;letter-spacing:.05em;color:#2563eb;margin-bottom:6px;}" +
                    "pre{background:#0f172a;color:#e2e8f0;padding:12px;border-radius:10px;overflow-x:auto;font-size:0.86rem;}" +
                    "p{margin:0 0 10px 0;white-space:pre-wrap;}" +
                    "</style></head><body>"
            )
            appendLine("<h1>${esc(title)}</h1>")
            appendLine("<div class=\"meta\">Provider: ${esc(providerLabel)} · Turns: ${turns.size}")
            if (sourceUrl.isNotBlank()) append(" · <a href=\"${esc(sourceUrl)}\">${esc(sourceUrl)}</a>")
            appendLine("</div>")
            turns.forEach { turn ->
                val cls = if (turn.role.equals("user", ignoreCase = true)) "turn user" else "turn"
                appendLine("<section class=\"$cls\">")
                appendLine("<div class=\"role\">Turn ${turn.number} · ${esc(turn.role)}</div>")
                renderBodyHtml(turn.bodyMarkdown, this)
                appendLine("</section>")
            }
            appendLine("</body></html>")
        }
    }

    private fun renderBodyHtml(md: String, out: StringBuilder) {
        val lines = md.split("\n")
        var inCode = false
        val codeBuf = StringBuilder()
        val paraBuf = StringBuilder()
        fun flushPara() {
            if (paraBuf.isNotBlank()) {
                out.appendLine("<p>${esc(paraBuf.toString().trim())}</p>")
                paraBuf.setLength(0)
            }
        }
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                if (!inCode) {
                    flushPara()
                    inCode = true
                    codeBuf.setLength(0)
                } else {
                    out.appendLine("<pre><code>${esc(codeBuf.toString().trimEnd())}</code></pre>")
                    inCode = false
                }
                continue
            }
            if (inCode) {
                codeBuf.append(line).append('\n')
            } else if (trimmed.isEmpty()) {
                flushPara()
            } else {
                if (paraBuf.isNotEmpty()) paraBuf.append('\n')
                paraBuf.append(line)
            }
        }
        if (inCode && codeBuf.isNotEmpty()) {
            out.appendLine("<pre><code>${esc(codeBuf.toString().trimEnd())}</code></pre>")
        }
        flushPara()
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
