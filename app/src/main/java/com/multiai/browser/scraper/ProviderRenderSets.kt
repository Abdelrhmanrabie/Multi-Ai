package com.multiai.browser.scraper

/**
 * r324: what a rendered block looks like on each provider's page.
 *
 * r321 ported ophel's hydration judgement with ophel's own rich-content selector,
 * `pre, table, img, canvas, .cm-editor, .katex` (`src/adapters/chatgpt.ts:5272`). That set is ChatGPT's DOM.
 * On a provider that renders a code block as its own custom element - Gemini's `code-block`, Claude's
 * `.artifact-block-cell`, Kimi's split markdown table - a turn that rendered code or a table can still look
 * unhydrated, and a note that cries wolf is worse than no note, because it teaches the reader to ignore the
 * line that exists to be trusted.
 *
 * So the set is per provider, and every entry below is a selector a real project reads that provider's DOM
 * with. ophel (GPL-3.0, commit cc7decd3) covers ChatGPT, Claude, Gemini, DeepSeek, Kimi and Grok; ace
 * (AGPL-3.0, commit d1ff138) was read for the rest and adds nothing here - its Perplexity reader is API-first
 * with a DOM fallback that names only the message body (`.whitespace-pre-line.text-pretty`,
 * `packages/decant-core/ai/perplexity.js:362`), and it has no code-block or table selector for any provider.
 *
 * Every provider keeps [BASE] and gains its own cited selectors on top. Keeping the base is deliberate: a
 * narrower set can only lose detection, and the point of this round is to stop losing it. What changes per
 * provider is what else counts as a rendered block.
 *
 * A provider with no evidence is not guessed at. It stays on [BASE] with [RenderSet.ownEvidence] false, and
 * the hydration line says the set is unverified for that provider, so a file never looks more certain than
 * the evidence behind it.
 */
object ProviderRenderSets {

    /**
     * The base set, unchanged from r321: ophel's own rich-content selector for ChatGPT
     * (`src/adapters/chatgpt.ts:5272`).
     */
    const val BASE = "pre, table, img, canvas, .cm-editor, .katex"

    /**
     * One provider's set.
     *
     * [ownEvidence] is true only when a real project's selector for this provider's rendered content was
     * found and cited in [evidence]. False means the provider is judged with [BASE] alone and the file says so.
     */
    data class RenderSet(
        val providerId: String,
        val selector: String,
        val evidence: String,
        val ownEvidence: Boolean
    )

    /** ChatGPT: ophel's own set, the one the judgement was ported with. */
    val CHATGPT = RenderSet(
        providerId = "chatgpt",
        selector = BASE,
        evidence = "ophel cc7decd3 src/adapters/chatgpt.ts:5272",
        ownEvidence = true
    )

    /**
     * Claude renders an artifact as `.artifact-block-cell` (`src/adapters/claude-config.ts:106`), a block
     * outside the prose markdown (`.standard-markdown, .progressive-markdown`, same file line 105) that a
     * `pre`-only test misses.
     */
    val CLAUDE = RenderSet(
        providerId = "claude",
        selector = BASE + ", .artifact-block-cell",
        evidence = "ophel cc7decd3 src/adapters/claude-config.ts:106",
        ownEvidence = true
    )

    /**
     * Gemini renders code in a `code-block` custom element and its editor surface
     * (`src/adapters/gemini-config.ts:213` and `:214-215`: `xap-code-editor[data-test-id="code-editor"],
     * xap-code-editor, [data-test-id="code-editor"], code-editor, .code-editor, .monaco-editor`).
     */
    val GEMINI = RenderSet(
        providerId = "gemini",
        selector = BASE + ", code-block, xap-code-editor, code-editor, .code-editor, .monaco-editor",
        evidence = "ophel cc7decd3 src/adapters/gemini-config.ts:213-215",
        ownEvidence = true
    )

    /** DeepSeek keeps its reasoning in `.ds-think-content` (`src/adapters/deepseek-config.ts:74`). */
    val DEEPSEEK = RenderSet(
        providerId = "deepseek",
        selector = BASE + ", .ds-think-content",
        evidence = "ophel cc7decd3 src/adapters/deepseek-config.ts:74",
        ownEvidence = true
    )

    /**
     * Kimi: reasoning in `.toolcall-container.thinking-container, .thinking-container`
     * (`src/adapters/kimi-config.ts:298`) and tables split across `.table.markdown-table`
     * (`src/adapters/kimi.ts:915`).
     */
    val KIMI = RenderSet(
        providerId = "kimi",
        selector = BASE + ", .thinking-container, .table.markdown-table",
        evidence = "ophel cc7decd3 src/adapters/kimi-config.ts:298, kimi.ts:915",
        ownEvidence = true
    )

    /**
     * Grok: ophel cites only an inline code span (`src/adapters/grok-config.ts:184`,
     * `span.rounded-sm.font-mono`), which is not a block. No code-block, table or thinking selector exists in
     * either project for Grok, so it stays on the base set and says it is unverified.
     */
    val GROK = RenderSet(
        providerId = "grok",
        selector = BASE,
        evidence = "no block-level DOM selector in ophel or ace; grok-config.ts:184 cites inline code only",
        ownEvidence = false
    )

    /**
     * Perplexity: ophel has no adapter for it, and ace's reader is API-first with a DOM fallback that names
     * only the message body. Unverified, on the base set.
     */
    val PERPLEXITY = RenderSet(
        providerId = "perplexity",
        selector = BASE,
        evidence = "no DOM selector in ophel; ace packages/decant-core/ai/perplexity.js:362 names the body only",
        ownEvidence = false
    )

    /** Every provider with an entry. Anything else gets [forProvider]'s unverified default. */
    val ALL: List<RenderSet> = listOf(CHATGPT, CLAUDE, GEMINI, DEEPSEEK, KIMI, GROK, PERPLEXITY)

    private val byId: Map<String, RenderSet> = ALL.associateBy { it.providerId }

    /**
     * The set a provider's page is judged with. An unknown provider - one of the other profiles in the table -
     * gets [BASE] and `ownEvidence = false`, so its file says the set is unverified instead of implying
     * ChatGPT's DOM is every provider's DOM.
     */
    fun forProvider(providerId: String): RenderSet =
        byId[providerId.lowercase().trim()]
            ?: RenderSet(
                providerId = providerId.lowercase().trim(),
                selector = BASE,
                evidence = "no DOM selector for this provider in ophel or ace",
                ownEvidence = false
            )
}
