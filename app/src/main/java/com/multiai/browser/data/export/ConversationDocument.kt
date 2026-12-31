package com.multiai.browser.data.export

import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.ExtractedTranscript
import com.multiai.browser.scraper.TranscriptExtractor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything a document needs about one conversation. Built from the transcript, not from a file name. */
data class ConversationDocumentFacts(
    val providerId: String,
    val providerLabel: String,
    val title: String,
    val sourceUrl: String,
    val savedAtMs: Long,
    val messageCount: Int,
    val codeBlockCount: Int,
    val extractionTier: String,
    val dataLayerSource: String?,
    val selectorTier: String?,
    val selectorVersion: String?,
    val healedSelector: String?,
    val streamedTurnCount: Int,
    val completeness: Completeness,
    val messages: List<ExtractedMessage>,
    /** r300: the files the app handed to this page, and whether each landed. Empty and unrecorded by default. */
    val attachments: AttachmentLog = AttachmentLog.NOT_RECORDED
)

/**
 * r280: one conversation as a document a person would keep.
 *
 * A saved chat used to be a body of turns in a file named after the minute it was written, and whether it
 * was whole had to be guessed from the file name or remembered. This is the same conversation with a
 * front matter block, a human summary that states its own completeness and the reason for it, a contents
 * list, and the turns exactly as the extractor renders them. The verdict comes from
 * [BulkExport.assess], the same function the archive uses, so a single document and a bulk export can
 * never disagree about what "complete" means.
 *
 * The front matter is deliberately flat `key: value` YAML: it survives being opened by any editor, parsed
 * by any YAML reader, and read by a later version of this app, which checks `document_version` before
 * trusting anything else.
 */
object ConversationDocument {
    const val DOCUMENT_KIND = "multiai.conversation"
    const val DOCUMENT_VERSION = 1

    /** The document text: front matter, summary, contents, turns, footer. */
    fun build(facts: ConversationDocumentFacts): String {
        // One line, because it is a heading and a YAML value at the same time.
        val title = facts.title.trim().replace(Regex("\\s+"), " ").ifBlank { "Untitled conversation" }
        val savedAt = isoTime(facts.savedAtMs)
        val readBy = readBy(facts)
        val completeness = facts.completeness
        // r282: the shape at a glance, built from the turns that are actually in the transcript.
        val outline = ConversationOutlineBuilder.build(facts.messages, completeness)

        return buildString {
            appendLine("---")
            appendLine("document: $DOCUMENT_KIND")
            appendLine("document_version: $DOCUMENT_VERSION")
            appendLine("title: ${yaml(title)}")
            appendLine("provider: ${yaml(facts.providerId)}")
            appendLine("provider_label: ${yaml(facts.providerLabel)}")
            appendLine("source_url: ${yaml(facts.sourceUrl)}")
            appendLine("saved_at: $savedAt")
            appendLine("messages: ${facts.messageCount}")
            appendLine("code_blocks: ${facts.codeBlockCount}")
            // r283: math is counted where a reader looks for it. It is preserved in every path already -
            // the transcript passes it through and the outline labels it - but a document that says how
            // much math it holds is the difference between "kept" and "kept and findable".
            appendLine("math_blocks: ${mathBlockCount(facts.messages)}")
            // r301: what the converter covers, in the document itself, so a reader knows which parts of the
            // math were rendered and which are still TeX.
            appendLine("math_rendering: " + MathRender.SUBSET_LABEL)
            // r300: what the app knows about attachments, and whether it looked at all. An older
            // conversation says "not recorded", which is a different statement from "none".
            appendLine("attachments_recorded: ${facts.attachments.recorded}")
            if (facts.attachments.recorded) {
                appendLine("attachments_landed: ${facts.attachments.landed.size}")
                appendLine("attachments_not_landed: ${facts.attachments.failed.size}")
            }
            appendLine("read_by: ${yaml(readBy)}")
            facts.selectorVersion?.takeIf { it.isNotBlank() }?.let { appendLine("selectors: ${yaml(it)}") }
            facts.healedSelector?.takeIf { it.isNotBlank() }?.let { appendLine("healed_selector: ${yaml(it)}") }
            appendLine("outline_entries: ${outline.entries.size}")
            // r297: when the outline was capped, the front matter says how many entries existed, so a
            // reader counting lines cannot mistake a capped outline for a short conversation.
            if (outline.isCapped) appendLine("outline_entries_total: ${outline.totalEntries}")
            appendLine("completeness: ${completeness.label}")
            appendLine("completeness_reason: ${yaml(completeness.reason)}")
            appendLine("---")
            appendLine()
            appendLine("# $title")
            appendLine()
            appendLine("> **Completeness: ${completeness.label}** - ${completeness.reason}.")
            appendLine(">")
            appendLine("> Saved $savedAt from ${facts.providerLabel.ifBlank { facts.providerId }}.")
            appendLine("> Read by $readBy.")
            appendLine("> Source: ${facts.sourceUrl}")
            appendLine()

            if (facts.messages.isEmpty()) {
                appendLine("_This conversation has no turns in it._")
            } else {
                // r282: the outline comes first, because it is the thing a person reads before deciding to
                // read the conversation. Its last line says what it covers, so a partial transcript does
                // not get a shape presented as if it were the whole conversation.
                appendLine("## Outline")
                appendLine()
                appendLine("_${outline.summaryLine()}._")
                appendLine()
                outline.entries.forEach { entry ->
                    appendLine("* Turn ${entry.turn} - ${entry.kindLabel} - ${entry.label}")
                }
                appendLine()
                appendLine("> ${outline.coverage}")
                // r297: the line that says what the cap kept and by which rule, directly under the coverage
                // sentence, because the two answer the same question.
                outline.capLine?.let { appendLine("> $it") }
                appendLine()
                appendLine("## Contents")
                appendLine()
                facts.messages.forEachIndexed { index, message ->
                    appendLine("- Turn ${index + 1} - ${roleWord(message)} - ${preview(message)}")
                }
                appendLine()
                facts.messages.forEachIndexed { index, message ->
                    // r301: the turn is written with its math rendered. The stored transcript keeps its
                    // TeX; this is the document's reading of it.
                    appendLine(TranscriptExtractor.formatTurnBlock(index, rendered(message)))
                    val convertedMath = message.segments.filter {
                        it.type == "math" && MathRender.render(it.content).supported
                    }
                    for (segment in message.segments) {
                        if (segment.type != "math") continue
                        val math = MathRender.render(segment.content)
                        if (!math.supported) {
                            appendLine()
                            appendLine("> Math not converted (${math.reason}); the TeX is shown as the page gave it.")
                        }
                    }
                    // r301: a rendered formula is a display decision, not a replacement. The page's own TeX
                    // stays in the document under the turn so the expression can still be copied out of it -
                    // r279's rule that a kept document does not lose what the page said.
                    if (convertedMath.isNotEmpty()) {
                        appendLine()
                        appendLine("> Math above is rendered for reading; the page's own TeX is kept here so the expression can still be copied:")
                        convertedMath.forEach { segment ->
                            appendLine()
                            appendLine(segment.content.trim())
                        }
                    }
                    // r300: the files this turn carried, in the rotation's own words, under the turn they
                    // belong to. A record that never landed says so here instead of disappearing.
                    facts.attachments.forTurn(index + 1).forEach { record ->
                        appendLine()
                        appendLine("> Attachment: ${record.sentence}")
                    }
                    if (index < facts.messages.lastIndex) {
                        appendLine("---")
                        appendLine()
                    }
                }
                appendLine()
                appendLine("## Attachments")
                appendLine()
                appendLine("_${facts.attachments.summaryLine()}._")
                if (!facts.attachments.recorded) {
                    appendLine()
                    appendLine(
                        "> No attachment record was kept for this conversation: it was captured before the app " +
                            "recorded attachments, or its record could not be read, so a file it carried is not " +
                            "listed here. This is the absence of a record, not a record that there were no files."
                    )
                    // r302: say which of the two it is - never written, or written and unreadable.
                    facts.attachments.reason?.let { appendLine("> Reason: $it.") }
                } else {
                    for (record in facts.attachments.records) {
                        appendLine()
                        appendLine("* ${record.sentence}")
                    }
                }
            }

            appendLine()
            appendLine("---")
            appendLine()
            appendLine(
                "_MultiAI conversation document, format version $DOCUMENT_VERSION. " +
                    "The front matter states this conversation's completeness; the same word appears above " +
                    "the contents. A document whose completeness is partial stopped at the scroll ceiling " +
                    "and its oldest turns may be missing._"
            )
        }
    }

    /** The facts for a document, from the transcript the extractor produced. */
    fun factsFrom(transcript: ExtractedTranscript, savedAtMs: Long): ConversationDocumentFacts =
        ConversationDocumentFacts(
            providerId = transcript.providerId,
            providerLabel = transcript.providerLabel,
            title = transcript.pageTitle,
            sourceUrl = transcript.sourceUrl,
            savedAtMs = savedAtMs,
            messageCount = transcript.effectiveMessageCount,
            codeBlockCount = transcript.codeBlockCount,
            extractionTier = transcript.extractionTier,
            dataLayerSource = transcript.dataLayerSource,
            selectorTier = transcript.matchedTier,
            selectorVersion = transcript.matchedSelectorVersion,
            healedSelector = transcript.healedSelectorUsed,
            streamedTurnCount = transcript.streamedTurnCount,
            completeness = BulkExport.assess(
                messageCount = transcript.effectiveMessageCount,
                markdown = transcript.markdownContent,
                streamedTurnCount = transcript.streamedTurnCount
            ),
            messages = transcript.messages
        )

    /**
     * `<slug>_<yyyyMMdd-HHmm>.md`. Named after the conversation, not only after the minute: two chats saved
     * in the same minute are two documents, and the name says which one this is.
     */
    fun fileName(facts: ConversationDocumentFacts, savedAtMs: Long = facts.savedAtMs): String {
        val slug = facts.title
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(60)
            .ifBlank { facts.providerId.lowercase().ifBlank { "conversation" } }
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(savedAtMs))
        return "${slug}_$stamp.md"
    }

    /** How many display-math blocks the conversation holds. Inline `$...$` is prose, and is not counted. */
    private fun mathBlockCount(messages: List<ExtractedMessage>): Int =
        messages.sumOf { message -> message.segments.count { it.type == "math" } }

    /**
     * r301: the message as the document shows it - code untouched, math rendered, inline math in prose
     * converted only where it carries a TeX marker. The stored Markdown is not this: it keeps the TeX.
     */
    private fun rendered(message: ExtractedMessage): ExtractedMessage = message.copy(
        segments = message.segments.map { segment ->
            when (segment.type) {
                "code" -> segment
                "math" -> {
                    val math = MathRender.render(segment.content)
                    if (math.supported) segment.copy(content = math.display) else segment
                }
                else -> segment.copy(content = MathRender.renderInlineInText(segment.content))
            }
        }
    )

    /** Which reader answered, in the words the front matter and the summary both use. */
    private fun readBy(facts: ConversationDocumentFacts): String = when {
        !facts.dataLayerSource.isNullOrBlank() -> "the page's own data (${facts.dataLayerSource})"
        !facts.selectorTier.isNullOrBlank() -> "the page's DOM (${facts.selectorTier} selectors)"
        else -> "the page's DOM (${facts.extractionTier})"
    }

    private fun roleWord(message: ExtractedMessage): String =
        if (message.role.equals("user", ignoreCase = true)) "you" else "assistant"

    private fun preview(message: ExtractedMessage): String {
        val text = message.segments.joinToString(" ") { it.content }.replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return "(empty)"
        return if (text.length <= 80) text else text.take(77).trimEnd() + "..."
    }

    /**
     * A YAML double-quoted scalar. A title can hold a quote, a colon, or a newline, and a document that
     * cannot be parsed by the reader that opens it is worse than a plain one.
     */
    private fun yaml(value: String): String {
        val escaped = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", "")
            .replace("\n", " ")
        return "\"$escaped\""
    }

    private fun isoTime(timestampMs: Long): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(timestampMs))
}
