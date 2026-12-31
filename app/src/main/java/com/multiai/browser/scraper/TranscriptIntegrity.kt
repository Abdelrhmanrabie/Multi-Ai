package com.multiai.browser.scraper

/**
 * r317: the capture's own completeness report, at block level.
 *
 * Ported from promptfold (MIT, commit b3a5b949a9d00d56740cea61e8527bed17f4355e):
 * `packages/core/src/types.ts:103-117` (the `UnknownBlock` and `IntegrityReport` shapes),
 * `packages/core/src/capture/platforms/claude/normalize.ts:140-172` (counting every block and collecting the
 * ones that could not be classified), `packages/core/src/capture/platforms/claude/artifact-parser.ts:41-44`
 * (the preview: whitespace collapsed, cut at 200 characters with an ellipsis) and
 * `apps/extension/src/content/drawer.ts:111-116` and `packages/core/src/brief/template.ts:47-51` (the
 * sentence shown when the report is not complete). The shape and the rules are theirs; this file is Kotlin
 * written against them, not a transcription.
 *
 * Why it is richer than what we had: r312 wrote one sentence when a Claude conversation held blocks the app
 * did not recognise, and only counted them. A count tells the user something is missing; it does not tell
 * them what, or where. This report says how many blocks there were, how many were understood, and lists the
 * ones that were not, each with the message it came from and a short preview of it, so the file can be
 * checked against the page.
 *
 * One deliberate difference from promptfold: theirs calls a capture complete when `unknown.length === 0`,
 * which is true even if a caller forgot to count a block. Ours also requires every block to be accounted for,
 * because a block that is neither classified nor listed is exactly the silent drop this report exists to
 * prevent.
 */
object TranscriptIntegrity {

    /** A block the app could not classify, with enough context to find it again on the page. */
    data class UnknownBlock(
        val messageUuid: String,
        /** The block's `type` (or `name`), for a reader who wants to look it up. */
        val hint: String,
        /** A short, single-line preview of the block, so the reader can see what it was. */
        val preview: String
    )

    /** Every block the capture saw, how many it understood, and the ones it did not. */
    data class Report(
        val totalBlocks: Int,
        val classifiedBlocks: Int,
        val unknown: List<UnknownBlock>
    ) {
        val complete: Boolean
            get() = unknown.isEmpty() && classifiedBlocks >= totalBlocks
    }

    /**
     * r318: the same report, gathered as a reader walks its payload. A reader calls [record] once per block it
     * looks at, which makes it impossible to count a block and forget it, or to forget it and not count it.
     */
    class BlockCounter {
        private var total = 0
        private var classified = 0
        private val unknown = mutableListOf<UnknownBlock>()

        fun record(verdict: ProviderBlockClassifier.Verdict, messageUuid: String) {
            total += 1
            when (verdict) {
                is ProviderBlockClassifier.Verdict.Content -> classified += 1
                is ProviderBlockClassifier.Verdict.Noise -> classified += 1
                is ProviderBlockClassifier.Verdict.Unknown -> unknown.add(
                    UnknownBlock(
                        messageUuid = messageUuid,
                        hint = verdict.hint,
                        preview = verdict.preview
                    )
                )
            }
        }

        fun report(): Report = of(total, classified, unknown.toList())
    }

    /**
     * r318: the line for a payload that has no block taxonomy at all, such as Gemini's positional batchexecute
     * array. There is nothing to classify, so the file says that instead of inventing blocks to count.
     */
    fun noTaxonomyLine(messageCount: Int): String =
        "- **Integrity**: this payload has no block taxonomy, so there is nothing to classify; " +
            messageCount + " message(s) read"

    /**
     * r328: the header line for the paths that read text runs - the DOM read and the session-API read.
     *
     * Those two paths classify every run they receive (code, math, quote, table, list, text), so there is no
     * residue of "seen but unclassified" to count: nothing they are handed falls through. What they never see
     * is a block the page rendered as an image, an artifact or tool output, and counting *those* would mean
     * deciding what a DOM block is, which is the taxonomy r320 established no project has. So the line states
     * the number it can prove - the blocks it classified, by type - and says plainly what the number is not.
     *
     * A session-API payload is different: it declares its own block types (`content_type`, `type`), so the ones
     * the reader declined to read can be counted under the payload's own names, and [unread] carries them. That
     * count is of blocks the reader saw and did not classify, which is the number this line exists to give.
     */
    fun textPathLine(
        segmentsByType: Map<String, Int>,
        messageCount: Int,
        unread: Map<String, Int> = emptyMap()
    ): String {
        val total = segmentsByType.values.sum()
        // A fixed order first, so two captures of the same conversation produce the same line, then any type
        // this list does not know about, alphabetically.
        val known = BLOCK_TYPE_ORDER.map { type -> type + " " + (segmentsByType[type] ?: 0) }
        val rest = segmentsByType.keys.filter { type -> type !in BLOCK_TYPE_ORDER }.sorted()
            .map { type -> type + " " + segmentsByType.getValue(type) }
        val counted = (known + rest).joinToString(", ")
        val head = "- **Integrity**: " + total + " block(s) classified from " + messageCount + " turn(s) (" +
            counted + ")"
        if (unread.isEmpty()) {
            return head + "; this path reads text runs, so anything the page rendered as an image, an artifact" +
                " or tool output is not in this file and is not counted."
        }
        val unreadTotal = unread.values.sum()
        val unreadList = unread.entries.sortedBy { it.key }.joinToString(", ") { it.key + " " + it.value }
        return head + "; " + unreadTotal + " block(s) the payload declared and this reader did not read (" +
            unreadList + "), counted under the payload's own type names rather than a taxonomy this app invented."
    }

    /** The block types this app classifies, in the order the line lists them. */
    private val BLOCK_TYPE_ORDER = listOf("code", "math", "quote", "table", "list", "text")

    fun of(totalBlocks: Int, classifiedBlocks: Int, unknown: List<UnknownBlock>): Report =
        Report(totalBlocks = totalBlocks, classifiedBlocks = classifiedBlocks, unknown = unknown)

    /** The one-line statement that always goes in the header, so a clean capture says so too. */
    fun summaryLine(report: Report): String =
        "- **Integrity**: " + report.classifiedBlocks + " of " + report.totalBlocks + " blocks classified" +
            (if (report.complete) "" else " (not complete)")

    /**
     * The banner and the appendix for a capture that is not 100% clean. Empty when it is, so a clean file
     * carries the summary line and nothing else.
     */
    fun warningLines(report: Report): List<String> {
        if (report.complete) return emptyList()
        val lines = mutableListOf<String>()
        // r317 fix: the count is what was not classified, not the length of the list we could name. A block
        // that is neither classified nor listed is the case the report exists to catch, and the banner was
        // reporting the smaller of the two numbers.
        val unparsed = maxOf(report.totalBlocks - report.classifiedBlocks, report.unknown.size)
        lines.add(
            "> **Note:** Capture not 100% clean. " + unparsed +
                " block(s) could not be parsed and are listed below; nothing was dropped silently."
        )
        if (report.unknown.size < unparsed) {
            lines.add(
                "> " + (unparsed - report.unknown.size) +
                    " of them could not be named: the reader had nothing to describe them with, so only" +
                    " the ones below can be looked up."
            )
        }
        lines.add("")
        for (block in report.unknown) {
            lines.add(
                "- `" + block.hint + "` (message " + shortUuid(block.messageUuid) + "): " + block.preview
            )
        }
        return lines
    }

    /** The first eight characters of a message id, the way promptfold shortens it in its appendix. */
    fun shortUuid(uuid: String): String = if (uuid.length <= 8) uuid else uuid.substring(0, 8)

    /** Whitespace collapsed to single spaces, cut at [max] characters with an ellipsis. */
    fun preview(raw: String, max: Int = 200): String {
        val oneLine = raw.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length > max) oneLine.substring(0, max) + "\u2026" else oneLine
    }
}
