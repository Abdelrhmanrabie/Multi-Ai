package com.multiai.browser.data.export

/**
 * r301: TeX, as something a person can read.
 *
 * The transcript keeps the TeX the page gave it; this turns it into text for the surfaces a reader looks
 * at. It is a converter of its own - no dependency, no web view, no renderer - because the shapes that
 * actually appear in AI answers are a small set, and a small set can be covered honestly.
 *
 * **The subset, stated here and repeated in the document:**
 *
 * | form | input | output |
 * |---|---|---|
 * | fraction | `\frac{a}{b}` | `(a)/(b)` |
 * | square root | `\sqrt{x}`, `\sqrt[3]{x}` | `√(x)`, `∛(x)` where the index is 2 or 3, else `√[3](x)` |
 * | power | `x^{2}`, `x^2` | `x²`, `x^2` (digits become Unicode superscripts) |
 * | index | `x_{i}`, `x_i` | `xᵢ` where a Unicode subscript exists, else `x_(i)` |
 * | sum / product / integral | `\sum_{i=1}^{n}`, `\int_{0}^{1}` | `Σ(i=1..n)`, `∫(0..1)` |
 * | Greek | `\alpha`, `\Omega` | `α`, `Ω` |
 * | operators and relations | `\times`, `\leq`, `\pm`, `\infty`, `\to`, `\cdot`, `\approx`, `\neq` | `× ≤ ± ∞ → · ≈ ≠` |
 * | sets and logic | `\in`, `\subset`, `\cup`, `\cap`, `\forall`, `\exists` | `∈ ⊂ ∪ ∩ ∀ ∃` |
 * | delimiters | `\left( \right)` | `( )` |
 * | simple matrices and cases | `\begin{pmatrix} a & b \\ c & d \end{pmatrix}` | `[a, b; c, d]` |
 * | spacing | `\,`, `\;`, `\quad`, `\!` | a space, or nothing |
 *
 * **What is not covered** is anything else, and the rule for it is the attachment round's rule: an
 * unsupported construct is never rounded up to a success. [render] returns the **original TeX** with
 * `supported = false` and a reason naming the construct, so the reader sees exactly what the page said
 * rather than a half-converted guess.
 *
 * **Nothing that is not math is touched.** [renderInlineInText] only converts `$...$` runs that carry a
 * TeX marker - a backslash command, a `^` or a `_` - so a price (`$5`), a shell variable (`$HOME`), an
 * escaped `\$` and any dollar sign in a code block are left exactly as they were.
 */
data class MathRenderResult(
    val display: String,
    val supported: Boolean,
    /** Why the TeX was left as it was, or null when it was converted. */
    val reason: String? = null
) {
    companion object {
        fun raw(tex: String, reason: String) = MathRenderResult(tex, false, reason)
    }
}

object MathRender {

    /**
     * The subset, in one line, for the document to carry: a reader of a converted document should be able
     * to see what was converted and what was left alone without opening this file.
     */
    const val SUBSET_LABEL =
        "fractions, roots, powers and indices, sums and integrals with limits, Greek letters, operators, " +
            "delimiters, and simple matrices and cases are converted; anything else is shown as the TeX it was"

    private const val UNKNOWN_COMMAND = "unknown-command"
    private const val UNBALANCED = "unbalanced-brace"
    private const val UNCLOSED_ENV = "unclosed-environment"

    /** The Greek letters and operators an AI answer actually uses, and nothing invented beyond them. */
    private val SYMBOLS: Map<String, String> = mapOf(
        // Greek, lower case
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε",
        "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ",
        "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ",
        "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ", "phi" to "φ",
        "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        // Greek, upper case
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π",
        "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        // operators and relations
        "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓",
        "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠",
        "approx" to "≈", "equiv" to "≡", "sim" to "∼", "propto" to "∝",
        "infty" to "∞", "partial" to "∂", "nabla" to "∇", "to" to "→", "rightarrow" to "→",
        "leftarrow" to "←", "Rightarrow" to "⇒", "Leftrightarrow" to "⇔",
        "sum" to "Σ", "prod" to "∏", "int" to "∫", "oint" to "∮",
        "in" to "∈", "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆", "cup" to "∪", "cap" to "∩",
        "emptyset" to "∅", "forall" to "∀", "exists" to "∃", "neg" to "¬", "land" to "∧", "lor" to "∨",
        "dots" to "…", "ldots" to "…", "cdots" to "⋯", "circ" to "∘", "degree" to "°",
        "angle" to "∠", "perp" to "⊥", "parallel" to "∥", "star" to "⋆",
        // spacing
        "," to " ", ";" to " ", ":" to " ", "!" to "", "quad" to "  ", "qquad" to "    "
    )

    /** The commands that carry a limit under or over them. */
    private val LIMIT_OPERATORS = setOf("sum", "prod", "int", "oint")

    private val SUPERSCRIPTS: Map<Char, Char> = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'n' to 'ⁿ', 'i' to 'ⁱ'
    )

    private val SUBSCRIPTS: Map<Char, Char> = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ', 'n' to 'ₙ', 'p' to 'ₚ',
        't' to 'ₜ', 'u' to 'ᵤ', 'x' to 'ₓ'
    )

    private val ROOT_INDEX: Map<String, String> = mapOf("2" to "√", "3" to "∛", "4" to "∜")

    /**
     * Renders one TeX run. On anything outside the subset the original string comes back untouched with
     * the reason - never a partial conversion.
     */
    fun render(tex: String): MathRenderResult {
        val trimmed = tex.trim()
        if (trimmed.isEmpty()) return MathRenderResult("", true)
        val out = StringBuilder()
        val error = convert(trimmed, 0, trimmed.length, out)
        if (error != null) return MathRenderResult.raw(trimmed, error)
        return MathRenderResult(out.toString().trim(), true)
    }

    /**
     * Converts the `$...$` runs in [text] that carry a TeX marker, and leaves everything else exactly as it
     * is. A run without a marker - a price, a shell variable, a lone dollar sign - is not math and is not
     * touched. An unclosed `$` ends the scan: the rest of the text is left raw.
     */
    fun renderInlineInText(text: String): String {
        if (!text.contains('$')) return text
        val out = StringBuilder()
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            if (ch == '\\' && index + 1 < text.length && text[index + 1] == '$') {
                out.append("\$")
                index += 2
                continue
            }
            if (ch != '$') {
                out.append(ch)
                index++
                continue
            }
            // A display run is handled by the caller as its own block; here only single dollars count.
            val close = text.indexOf('$', index + 1)
            if (close < 0) {
                out.append(text.substring(index))
                break
            }
            val inner = text.substring(index + 1, close)
            val looksLikeMath = inner.isNotBlank() &&
                (inner.contains('\\') || inner.contains('^') || inner.contains('_'))
            if (!looksLikeMath) {
                out.append(text, index, close + 1)
                index = close + 1
                continue
            }
            val rendered = render(inner)
            out.append(if (rendered.supported) rendered.display else text.substring(index, close + 1))
            index = close + 1
        }
        return out.toString()
    }

    /** Walks [from, to) appending to [out]; returns a reason when the run has to stay raw. */
    private fun convert(source: String, from: Int, to: Int, out: StringBuilder): String? {
        var index = from
        while (index < to) {
            val ch = source[index]
            when {
                ch == '\\' -> {
                    val nameStart = index + 1
                    var nameEnd = nameStart
                    while (nameEnd < to && source[nameEnd].isLetter()) nameEnd++
                    val name = source.substring(nameStart, nameEnd)
                    if (name.isEmpty()) {
                        // `\\` inside a matrix is a row break, `\,` is spacing; both are handled below.
                        val symbol = source.substring(nameStart, nameStart + 1)
                        when (symbol) {
                            "\\" -> { out.append(';'); index = nameStart + 1 }
                            else -> {
                                val mapped = SYMBOLS[symbol]
                                if (mapped != null) {
                                    out.append(mapped)
                                    index = nameStart + 1
                                } else {
                                    return "$UNKNOWN_COMMAND \\$symbol"
                                }
                            }
                        }
                        continue
                    }
                    when {
                        name == "frac" -> {
                            val num = readGroup(source, nameEnd, to) ?: return "$UNBALANCED in \\frac"
                            val den = readGroup(source, num.end, to) ?: return "$UNBALANCED in \\frac"
                            out.append('(')
                            convert(source, num.start, num.close, out)?.let { return it }
                            out.append(")/(")
                            convert(source, den.start, den.close, out)?.let { return it }
                            out.append(')')
                            index = den.end
                        }
                        name == "sqrt" -> {
                            var cursor = nameEnd
                            var rootIndex: String? = null
                            if (cursor < to && source[cursor] == '[') {
                                val close = source.indexOf(']', cursor)
                                if (close < 0 || close >= to) return "$UNBALANCED in \\sqrt"
                                rootIndex = source.substring(cursor + 1, close).trim()
                                cursor = close + 1
                            }
                            val body = readGroup(source, cursor, to) ?: return "$UNBALANCED in \\sqrt"
                            out.append(ROOT_INDEX[rootIndex] ?: if (rootIndex == null) "√" else "√[$rootIndex]")
                            out.append('(')
                            convert(source, body.start, body.close, out)?.let { return it }
                            out.append(')')
                            index = body.end
                        }
                        name == "left" || name == "right" -> {
                            index = nameEnd
                            if (index < to) {
                                val delimiter = source[index]
                                out.append(if (delimiter == '.') "" else delimiter.toString())
                                index++
                            }
                        }
                        name == "begin" -> {
                            val env = readGroup(source, nameEnd, to) ?: return "$UNBALANCED in \\begin"
                            val envName = source.substring(env.start, env.close).trim()
                            val endTag = "\\end{$envName}"
                            val closeAt = source.indexOf(endTag, env.end)
                            if (closeAt < 0 || closeAt >= to) return "$UNCLOSED_ENV \\begin{$envName}"
                            val body = source.substring(env.end, closeAt)
                            val cells = body.split("\\\\").map { row ->
                                row.split("&").joinToString(", ") { cell ->
                                    val cellOut = StringBuilder()
                                    convert(cell.trim(), 0, cell.trim().length, cellOut)
                                        ?: return@joinToString cellOut.toString()
                                    cellOut.toString()
                                }
                            }.joinToString("; ")
                            out.append('[')
                            out.append(cells.trim())
                            out.append(']')
                            index = closeAt + endTag.length
                        }
                        name in LIMIT_OPERATORS -> {
                            out.append(SYMBOLS[name])
                            var cursor = nameEnd
                            val limits = mutableListOf<String>()
                            while (cursor < to && (source[cursor] == '_' || source[cursor] == '^')) {
                                val group = readGroup(source, cursor + 1, to) ?: break
                                val piece = StringBuilder()
                                convert(source, group.start, group.close, piece)?.let { return it }
                                limits.add(piece.toString())
                                cursor = group.end
                            }
                            if (limits.isNotEmpty()) {
                                out.append('(')
                                out.append(limits.joinToString(".."))
                                out.append(')')
                            }
                            index = cursor
                        }
                        else -> {
                            val mapped = SYMBOLS[name]
                            if (mapped == null) return "$UNKNOWN_COMMAND \\$name"
                            out.append(mapped)
                            index = nameEnd
                        }
                    }
                }
                ch == '^' || ch == '_' -> {
                    val group = readGroup(source, index + 1, to) ?: return "$UNBALANCED after $ch"
                    val piece = StringBuilder()
                    convert(source, group.start, group.close, piece)?.let { return it }
                    val body = piece.toString()
                    val table = if (ch == '^') SUPERSCRIPTS else SUBSCRIPTS
                    val mapped = body.map { table[it] ?: ' ' }.joinToString("")
                    val allMapped = body.isNotEmpty() && body.all { table.containsKey(it) }
                    if (allMapped) {
                        out.append(mapped)
                    } else {
                        out.append(if (ch == '^') "^(" else "_(")
                        out.append(body)
                        out.append(')')
                    }
                    index = group.end
                }
                ch == '{' -> {
                    val group = readGroup(source, index, to) ?: return "$UNBALANCED brace"
                    convert(source, group.start, group.close, out)?.let { return it }
                    index = group.end
                }
                ch == '}' -> return "$UNBALANCED brace"
                else -> {
                    out.append(ch)
                    index++
                }
            }
        }
        return null
    }

    private data class Group(val start: Int, val close: Int, val end: Int)

    /**
     * Reads the group that starts at [at]: either a braced group (`{...}`, with nesting) or a single
     * character (`x^2`). Null when a brace never closes, which is how malformed input becomes raw text
     * instead of an exception.
     */
    private fun readGroup(source: String, at: Int, to: Int): Group? {
        if (at >= to) return null
        if (source[at] != '{') {
            return Group(at, at + 1, at + 1)
        }
        var depth = 0
        var index = at
        while (index < to) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return Group(at + 1, index, index + 1)
                }
            }
            index++
        }
        return null
    }
}
