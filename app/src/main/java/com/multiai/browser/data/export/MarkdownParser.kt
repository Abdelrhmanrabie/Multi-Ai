package com.multiai.browser.data.export

/**
 * Pure Kotlin block-level Markdown parser for rich in-app message rendering (LobeChat / Open WebUI pattern).
 * Supports headings, prose, fenced code blocks, blockquotes, display math (`$$` / `\[...\]`),
 * horizontal rules, and pipe tables.
 */
sealed interface RichMdBlock {
    data class Heading(val level: Int, val text: String) : RichMdBlock
    data class Prose(val text: String) : RichMdBlock
    data class Quote(val text: String) : RichMdBlock
    data class Code(val language: String, val code: String) : RichMdBlock
    data class MathBlock(val expression: String) : RichMdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : RichMdBlock
    data object Rule : RichMdBlock
}

object MarkdownParser {

    private val TABLE_SEP = Regex("^\\s*\\|?(?:\\s*:?-{3,}:?\\s*\\|)+\\s*(?::?-{3,}:?\\s*\\|?)?\\s*$")
    private val HR_REGEX = Regex("^\\s*(?:[-*_]){3,}\\s*$")
    private val TRAILING_HASHES = Regex("\\s+#+\\s*$")

    private data class Fence(val marker: Char, val length: Int, val info: String)

    private fun openingFence(trimmed: String): Fence? {
        val marker = trimmed.firstOrNull() ?: return null
        if (marker != '`' && marker != '~') return null
        var length = 0
        while (length < trimmed.length && trimmed[length] == marker) length++
        if (length < 3) return null
        val info = trimmed.substring(length).trim()
        // A backtick fence's info string cannot contain a backtick (CommonMark).
        if (marker == '`' && info.contains('`')) return null
        return Fence(marker, length, info)
    }

    private fun isClosingFence(trimmed: String, marker: Char, length: Int): Boolean {
        if (trimmed.length < length) return false
        var count = 0
        while (count < trimmed.length && trimmed[count] == marker) count++
        if (count < length) return false
        return trimmed.substring(count).isBlank()
    }

    fun parse(markdown: String): List<RichMdBlock> {
        val out = ArrayList<RichMdBlock>()
        val lines = markdown.split("\n")
        val prose = StringBuilder()
        val quote = StringBuilder()
        val code = StringBuilder()
        var inCode = false
        var codeLang = ""
        var fenceChar = '`'
        var fenceLen = 0
        var inMath = false
        val mathBuf = StringBuilder()
        var i = 0

        fun flushProse() {
            if (prose.isNotBlank()) out.add(RichMdBlock.Prose(prose.toString().trim()))
            prose.setLength(0)
        }

        fun flushQuote() {
            if (quote.isNotBlank()) out.add(RichMdBlock.Quote(quote.toString().trim()))
            quote.setLength(0)
        }

        while (i < lines.size) {
            val raw = lines[i]
            val trimmed = raw.trim()

            // Fenced code blocks: CommonMark closes a fence only with the same marker, at least the
            // opening length, and nothing but spaces after it. The old check closed on any line starting
            // with ``` - including a shorter fence or a ```lang line inside a longer fence - and ignored
            // tilde fences entirely.
            if (inCode) {
                if (isClosingFence(trimmed, fenceChar, fenceLen)) {
                    out.add(RichMdBlock.Code(codeLang.ifBlank { "code" }, code.toString().trimEnd()))
                    inCode = false
                    fenceLen = 0
                    codeLang = ""
                } else {
                    code.append(raw).append('\n')
                }
                i++
                continue
            }
            val fence = if (!inMath) openingFence(trimmed) else null
            if (fence != null) {
                flushProse()
                flushQuote()
                inCode = true
                fenceChar = fence.marker
                fenceLen = fence.length
                codeLang = fence.info
                code.setLength(0)
                i++
                continue
            }

            // Display math $$...$$ or \[...\]
            if (!inMath && (trimmed == "$$" || trimmed == "\\[")) {
                flushProse()
                flushQuote()
                inMath = true
                mathBuf.setLength(0)
                i++
                continue
            }
            if (inMath) {
                if (trimmed == "$$" || trimmed == "\\]") {
                    if (mathBuf.isNotBlank()) out.add(RichMdBlock.MathBlock(mathBuf.toString().trim()))
                    inMath = false
                } else {
                    if (mathBuf.isNotEmpty()) mathBuf.append('\n')
                    mathBuf.append(raw)
                }
                i++
                continue
            }
            if (trimmed.startsWith("$$") && trimmed.endsWith("$$") && trimmed.length > 4) {
                flushProse()
                flushQuote()
                out.add(RichMdBlock.MathBlock(trimmed.substring(2, trimmed.length - 2).trim()))
                i++
                continue
            }

            // Pipe table lookahead (header row + separator row)
            if (trimmed.contains('|') && i + 1 < lines.size && TABLE_SEP.matches(lines[i + 1])) {
                flushProse()
                flushQuote()
                val headers = splitTableRow(raw)
                val rows = ArrayList<List<String>>()
                i += 2
                while (i < lines.size) {
                    val rowLine = lines[i].trim()
                    if (rowLine.isEmpty() || !rowLine.contains('|')) break
                    val cells = splitTableRow(lines[i])
                    rows.add(normalizeCellCount(cells, headers.size))
                    i++
                }
                if (headers.isNotEmpty()) {
                    out.add(RichMdBlock.Table(headers, rows))
                }
                continue
            }

            // Headings: 1-6 hashes followed by whitespace or the end of the line. `#1 issue` and
            // `#hashtag` are prose, and seven hashes are not a level-6 heading.
            if (trimmed.startsWith("#")) {
                val hashes = trimmed.takeWhile { it == '#' }.length
                val rest = trimmed.drop(hashes)
                if (hashes in 1..6 && (rest.isEmpty() || rest.first().isWhitespace())) {
                    flushProse()
                    flushQuote()
                    val text = rest.trim().replace(TRAILING_HASHES, "").trim()
                    out.add(RichMdBlock.Heading(hashes, text))
                    i++
                    continue
                }
            }

            // Horizontal rule
            if (HR_REGEX.matches(trimmed)) {
                flushProse()
                flushQuote()
                out.add(RichMdBlock.Rule)
                i++
                continue
            }

            // Blockquote
            if (trimmed.startsWith(">")) {
                flushProse()
                if (quote.isNotEmpty()) quote.append('\n')
                quote.append(trimmed.removePrefix(">").trimStart())
                i++
                continue
            }

            flushQuote()
            if (trimmed.isEmpty()) {
                flushProse()
            } else {
                if (prose.isNotEmpty()) prose.append('\n')
                prose.append(raw)
            }
            i++
        }

        if (inCode && code.isNotEmpty()) {
            out.add(RichMdBlock.Code(codeLang.ifBlank { "code" }, code.toString().trimEnd()))
        }
        if (inMath && mathBuf.isNotEmpty()) {
            out.add(RichMdBlock.MathBlock(mathBuf.toString().trim()))
        }
        flushQuote()
        flushProse()
        return out
    }

    internal fun splitTableRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.drop(1)
        if (s.endsWith("|")) s = s.dropLast(1)
        return s.split('|').map { it.trim() }
    }

    private fun normalizeCellCount(cells: List<String>, targetSize: Int): List<String> {
        if (cells.size == targetSize) return cells
        if (cells.size > targetSize) return cells.take(targetSize)
        return cells + List(targetSize - cells.size) { "" }
    }
}
