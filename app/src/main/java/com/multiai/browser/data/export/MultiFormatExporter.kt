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

    /** r413: formats written by the structured BroadcastRun exporter. */
    const val FORMAT_BROADCAST_JSON = "multiai.broadcast.json"
    const val FORMAT_COMPARE_JSON = "multiai.compare.json"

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

    /**
     * r413: structured export for a BroadcastRun (used by both Broadcast and Compare).
     *
     * Their Markdown is a set of provider sections, not Turn N blocks; feeding it through [parseTurns] collapsed
     * every provider into one assistant turn and lost the provider attribution. This overload writes one answer
     * object per provider, in the original order, with state, reason and latency kept beside the answer.
     */
    fun toJson(
        run: BroadcastRun,
        format: String = "multiai.broadcast.json",
        exportTitle: String = "Broadcast"
    ): String {
        val question = run.question.trim().ifBlank { "(no question)" }
        val root = JSONObject()
        root.put("format", format)
        root.put("version", 1)
        root.put("title", "$exportTitle: $question")
        root.put("question", run.question)
        root.put("askedAtEpochMs", run.startedAtMs)
        root.put("stoppedAtDeadline", run.stoppedAtDeadline)
        root.put("askedCount", run.answers.size)
        root.put("answeredCount", run.answeredCount)
        root.put("silentCount", run.silentCount)
        root.put("timedOutCount", run.timedOutCount)
        root.put("unattributedResults", run.unattributedResults)
        root.put("fastestAnsweredTabId", run.fastestAnsweredTabId() ?: JSONObject.NULL)
        val answers = JSONArray()
        run.answers.forEach { answer ->
            answers.put(
                JSONObject().apply {
                    put("providerId", answer.target.providerId)
                    put("provider", answer.target.providerLabel)
                    put("tabId", answer.target.tabId)
                    put("state", answer.state.name.lowercase())
                    put("answer", answer.answer)
                    put("reason", answer.reason)
                    put("latencyMs", answer.latencyMs)
                }
            )
        }
        root.put("answers", answers)
        return root.toString(2)
    }

    /**
     * r413: structured HTML for a BroadcastRun. Each provider gets its own section with its id, state and
     * latency in the markup, and a provider without an answer keeps its section with the reason instead of
     * disappearing into another provider's card.
     */
    fun toHtml(
        run: BroadcastRun,
        heading: String = "Broadcast"
    ): String {
        val question = run.question.trim().ifBlank { "(no question)" }
        return buildString {
            appendLine("<!doctype html>")
            appendLine("<html lang=\"en\"><head><meta charset=\"utf-8\">")
            appendLine("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            appendLine("<title>${esc("$heading: $question")}</title>")
            appendLine(
                "<style>" +
                    ":root{color-scheme:light dark;font-family:system-ui,-apple-system,sans-serif;}" +
                    "body{max-width:860px;margin:0 auto;padding:24px 16px;line-height:1.6;background:#f8fafc;color:#0f172a;}" +
                    "@media(prefers-color-scheme:dark){body{background:#0f172a;color:#e2e8f0;}.turn{background:#1e293b;border-color:#334155;}pre{background:#020617;}}" +
                    ".meta{color:#64748b;font-size:0.9rem;margin-bottom:12px;}" +
                    ".turn{border:1px solid #cbd5e1;border-radius:14px;padding:14px 16px;margin-bottom:14px;background:#fff;}" +
                    ".role{font-size:0.95rem;font-weight:700;color:#2563eb;margin-bottom:4px;}" +
                    "pre{background:#0f172a;color:#e2e8f0;padding:12px;border-radius:10px;overflow-x:auto;font-size:0.86rem;}" +
                    "p{margin:0 0 10px 0;white-space:pre-wrap;}" +
                    ".reason{color:#b91c1c;font-weight:600;}" +
                    "</style></head><body>"
            )
            appendLine("<h1>${esc(heading)}: ${esc(question)}</h1>")
            appendLine(
                "<div class=\"meta\">Asked: ${run.answers.size} &middot; Answered: ${run.answeredCount}" +
                    " &middot; Did not answer: ${run.silentCount}" +
                    (if (run.stoppedAtDeadline) " &middot; Stopped at the time limit" else "") +
                    "</div>"
            )
            run.answers.forEach { answer ->
                val cls = if (answer.state == BroadcastState.ANSWERED) "turn" else "turn provider-missing"
                appendLine(
                    "<section class=\"$cls\" data-provider-id=\"${esc(answer.target.providerId)}\"" +
                        " data-state=\"${esc(answer.state.name.lowercase())}\">"
                )
                appendLine(
                    "<div class=\"role\">${esc(answer.target.providerLabel)} &middot; " +
                        "${esc(answer.stateLabel)}</div>"
                )
                appendLine(
                    "<div class=\"meta\">Provider id: ${esc(answer.target.providerId)}" +
                        (if (answer.latencyMs > 0L) " &middot; ${answer.latencyMs} ms" else "") +
                        "</div>"
                )
                if (answer.state == BroadcastState.ANSWERED) {
                    renderBodyHtml(answer.answer.trim(), this)
                } else {
                    appendLine(
                        "<p class=\"reason\">${esc(answer.reason.ifBlank { "no reason was recorded" })}</p>"
                    )
                }
                appendLine("</section>")
            }
            appendLine("</body></html>")
        }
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
