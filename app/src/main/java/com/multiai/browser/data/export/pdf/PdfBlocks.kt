package com.multiai.browser.data.export.pdf

/**
 * r346: a saved conversation as the blocks that go on a page.
 *
 * The saved file is the Markdown this app already writes (`TranscriptExtractor.formatTranscriptMarkdown`):
 * an H1 with the page title, a list of `- **Key**: value` header lines, a note block, a rule, then
 * `### Turn N` headings each followed by a bold role line and the turn's text or fenced code. The PDF does
 * not re-read the page and does not invent a second model of a conversation - it reads that file, so the
 * document a person exports as PDF says exactly what the document they already have says.
 *
 * The block kinds are the ones a page can be laid out for, not the ones Markdown happens to have: a TITLE and
 * its META lines are drawn bigger and once, a ROLE line is what tells a reader who is speaking, and a CODE
 * block is the only kind that must not be split when it can be avoided (see [PdfLayout]).
 *
 * Shape followed: MoveChat's document model (`src/shared/pdf.ts`, commit aaa22af6, MIT) separates the same
 * way - a header card with title, platform and date, then one role line per message, then code drawn in its
 * own font inside its own panel.
 */
enum class PdfBlockKind { TITLE, META, HEADING, ROLE, PARAGRAPH, CODE }

data class PdfBlock(val kind: PdfBlockKind, val text: String, val language: String = "")

object PdfBlocks {

    private val FENCE = Regex("^(`{3,})(.*)$")
    private val META_LINE = Regex("^-\\s+\\*\\*([^*]+)\\*\\*:\\s*(.*)$")
    private val ROLE_LINE = Regex("^\\*\\*(User|Assistant|System|Tool)\\*\\*:?$")
    private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
    private val RULE = Regex("^-{3,}$")

    /**
     * The blocks of a saved conversation, in file order.
     *
     * A fenced block is one CODE block whatever it contains, including blank lines and lines that look like
     * Markdown - that is the whole point of a fence. Everything outside a fence is read line by line, and a
     * paragraph ends at a blank line, a heading, a rule or the start of a fence.
     */
    fun fromMarkdown(markdown: String): List<PdfBlock> {
        val blocks = ArrayList<PdfBlock>()
        val paragraph = StringBuilder()
        var fenceMarker = ""
        var fenceLanguage = ""
        val code = StringBuilder()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks.add(PdfBlock(PdfBlockKind.PARAGRAPH, paragraph.toString().trim()))
                paragraph.setLength(0)
            }
        }

        for (raw in markdown.split("\n")) {
            val line = raw.trimEnd()
            if (fenceMarker.isNotEmpty()) {
                if (line.trim() == fenceMarker) {
                    blocks.add(PdfBlock(PdfBlockKind.CODE, code.toString().trimEnd('\n'), fenceLanguage))
                    code.setLength(0)
                    fenceMarker = ""
                    fenceLanguage = ""
                } else {
                    code.append(line).append('\n')
                }
                continue
            }
            val fence = FENCE.find(line)
            if (fence != null) {
                flushParagraph()
                fenceMarker = fence.groupValues[1]
                fenceLanguage = fence.groupValues[2].trim()
                continue
            }
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> flushParagraph()
                RULE.matches(trimmed) -> flushParagraph()
                HEADING.matches(trimmed) -> {
                    flushParagraph()
                    val match = HEADING.find(trimmed)!!
                    val level = match.groupValues[1].length
                    val text = match.groupValues[2].trim()
                    blocks.add(PdfBlock(if (level == 1) PdfBlockKind.TITLE else PdfBlockKind.HEADING, text))
                }
                META_LINE.matches(trimmed) -> {
                    flushParagraph()
                    val match = META_LINE.find(trimmed)!!
                    blocks.add(
                        PdfBlock(
                            PdfBlockKind.META,
                            match.groupValues[1].trim() + ": " + match.groupValues[2].trim()
                        )
                    )
                }
                ROLE_LINE.matches(trimmed) -> {
                    flushParagraph()
                    blocks.add(PdfBlock(PdfBlockKind.ROLE, ROLE_LINE.find(trimmed)!!.groupValues[1]))
                }
                trimmed.startsWith(">") -> {
                    flushParagraph()
                    blocks.add(PdfBlock(PdfBlockKind.PARAGRAPH, trimmed.removePrefix(">").trim()))
                }
                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append(' ')
                    paragraph.append(trimmed)
                }
            }
        }
        if (fenceMarker.isNotEmpty()) {
            // An unclosed fence is still a code block: the person wrote it, so the page shows it.
            blocks.add(PdfBlock(PdfBlockKind.CODE, code.toString().trimEnd('\n'), fenceLanguage))
        }
        flushParagraph()
        return blocks
    }
}
