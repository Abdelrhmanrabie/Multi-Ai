package com.multiai.browser

import com.multiai.browser.data.export.Completeness
import com.multiai.browser.data.export.ConversationDocument
import com.multiai.browser.data.export.ConversationDocumentFacts
import com.multiai.browser.data.export.MathRender
import com.multiai.browser.scraper.ExtractedMessage
import com.multiai.browser.scraper.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r301: TeX rendered for a reader.
 *
 * Two rules decide whether this round is safe: a construct outside the subset keeps its TeX rather than
 * becoming a half-converted guess, and nothing that is not math is touched - not a price, not a shell
 * variable, not a code block.
 */
class MathRenderTest {

    private fun rendered(tex: String) = MathRender.render(tex).display

    // ── the subset ───────────────────────────────────────────────────────────────────────────────────

    @Test
    fun aFractionBecomesAParenthesisedQuotient() {
        assertEquals("(a)/(b)", rendered("\\frac{a}{b}"))
        assertEquals("(x+1)/(2)", rendered("\\frac{x+1}{2}"))
        assertEquals("(1)/(√(4))", rendered("\\frac{1}{\\sqrt{4}}"))
    }

    @Test
    fun aRootKeepsItsIndex() {
        assertEquals("√(x)", rendered("\\sqrt{x}"))
        assertEquals("∛(8)", rendered("\\sqrt[3]{8}"))
    }

    @Test
    fun powersAndIndicesUseUnicodeWhereItExistsAndBracketsWhereItDoesNot() {
        assertEquals("x²", rendered("x^{2}"))
        assertEquals("xᵢ", rendered("x_{i}"))
        assertEquals("aⁿ⁺¹", rendered("a^{n+1}"))
        assertEquals("x₁₂", rendered("x_{12}"))
    }

    @Test
    fun aSumCarriesItsLimits() {
        assertEquals("Σ(i=1..n) i", rendered("\\sum_{i=1}^{n} i"))
        assertEquals("∫(0..1) x dx", rendered("\\int_{0}^{1} x dx"))
    }

    @Test
    fun greekLettersAndOperatorsAreMapped() {
        assertEquals("α ≤ β", rendered("\\alpha \\leq \\beta"))
        assertEquals("x × y · z ≠ 0", rendered("x \\times y \\cdot z \\neq 0"))
        assertEquals("∞", rendered("\\infty"))
    }

    @Test
    fun aSimpleMatrixBecomesRowsAndCells() {
        assertEquals("[a, b; c, d]", rendered("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}"))
    }

    @Test
    fun delimitersAndSpacingAreCleanedUp() {
        assertEquals("(x)", rendered("\\left(x\\right)"))
        assertEquals("a b", rendered("a\\,b"))
    }

    // ── outside the subset: raw, with a reason ───────────────────────────────────────────────────────

    @Test
    fun anUnknownCommandKeepsItsTexAndSaysWhy() {
        val result = MathRender.render("\\foobar{x} + 1")
        assertFalse(result.supported)
        assertEquals("\\foobar{x} + 1", result.display)
        assertTrue(result.reason!!.contains("unknown-command"))
    }

    @Test
    fun anUnclosedBraceKeepsItsTexRatherThanThrowing() {
        val result = MathRender.render("\\frac{1}{2")
        assertFalse(result.supported)
        assertEquals("\\frac{1}{2", result.display)
        assertTrue(result.reason!!.contains("unbalanced-brace"))
    }

    @Test
    fun anUnclosedEnvironmentKeepsItsTex() {
        val result = MathRender.render("\\begin{matrix} a & b")
        assertFalse(result.supported)
        assertTrue(result.reason!!.contains("unclosed-environment"))
    }

    // ── nothing that is not math ─────────────────────────────────────────────────────────────────────

    @Test
    fun aPriceIsNotMath() {
        assertEquals("it costs $5 and then $10", MathRender.renderInlineInText("it costs $5 and then $10"))
    }

    @Test
    fun aShellVariableIsNotMath() {
        assertEquals("echo \$HOME", MathRender.renderInlineInText("echo \$HOME"))
        assertEquals("\$PATH and \$HOME", MathRender.renderInlineInText("\$PATH and \$HOME"))
    }

    @Test
    fun anEscapedDollarStaysADollar() {
        assertEquals("a \$5 note", MathRender.renderInlineInText("a \\\$5 note"))
    }

    @Test
    fun inlineMathWithAMarkerIsConverted() {
        assertEquals("so x² is the square", MathRender.renderInlineInText("so \$x^2\$ is the square"))
        assertEquals("α is the first", MathRender.renderInlineInText("\$\\alpha\$ is the first"))
    }

    @Test
    fun anUnclosedDollarLeavesTheRestAlone() {
        val text = "half \$x^2 and the rest of the sentence"
        assertEquals(text, MathRender.renderInlineInText(text))
    }

    // ── the document ─────────────────────────────────────────────────────────────────────────────────

    private fun facts(vararg messages: ExtractedMessage) = ConversationDocumentFacts(
        providerId = "gemini",
        providerLabel = "Gemini",
        title = "Math",
        sourceUrl = "https://gemini.google.com/app/c_math",
        savedAtMs = 1764004484000L,
        messageCount = messages.size,
        codeBlockCount = 0,
        extractionTier = "page_data",
        dataLayerSource = "gemini batchexecute hNvQHb",
        selectorTier = null,
        selectorVersion = null,
        healedSelector = null,
        streamedTurnCount = 0,
        completeness = Completeness.complete("every turn the page showed was captured"),
        messages = messages.toList()
    )

    @Test
    fun theDocumentRendersMathAndLeavesCodeAlone() {
        val document = ConversationDocument.build(
            facts(
                ExtractedMessage("user", listOf(TranscriptSegment("text", "", "what is 1/2?"))),
                ExtractedMessage(
                    "assistant",
                    listOf(
                        TranscriptSegment("text", "", "It is \$\\frac{1}{2}\$."),
                        TranscriptSegment("math", "", "\\frac{a}{b}"),
                        TranscriptSegment("code", "latex", "\\frac{a}{b}")
                    )
                )
            )
        )
        assertTrue("display math must be rendered", document.contains("(a)/(b)"))
        assertTrue("inline math must be rendered", document.contains("It is (1)/(2)."))
        assertTrue("the code block must keep its TeX", document.contains("\\frac{a}{b}"))
        assertTrue("the document must say what the converter covers", document.contains("math_rendering:"))
    }

    @Test
    fun anUnsupportedConstructIsMarkedInTheDocumentRatherThanConverted() {
        val document = ConversationDocument.build(
            facts(
                ExtractedMessage("user", listOf(TranscriptSegment("text", "", "q"))),
                ExtractedMessage("assistant", listOf(TranscriptSegment("math", "", "\\foobar{x}")))
            )
        )
        assertTrue(document.contains("\\foobar{x}"))
        assertTrue(document.contains("Math not converted (unknown-command"))
        assertTrue(document.contains("the TeX is shown as the page gave it"))
    }

    @Test
    fun aCodeBlockHoldingDollarsIsNeverTouched() {
        val code = "echo \$HOME && price=\$5"
        val document = ConversationDocument.build(
            facts(
                ExtractedMessage("user", listOf(TranscriptSegment("text", "", "run this"))),
                ExtractedMessage("assistant", listOf(TranscriptSegment("code", "bash", code)))
            )
        )
        assertTrue(document.contains(code))
    }
}
