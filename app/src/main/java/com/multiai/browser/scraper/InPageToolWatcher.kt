package com.multiai.browser.scraper

import kotlinx.coroutines.delay

/** Why a watch stopped without an answer of the model's ending it. */
enum class InPageAbandonReason {
    /** The user handed off again, or the tab the watch belonged to is gone. */
    CANCELLED,

    /**
     * The page the run started on is no longer the page it is running against: the target left its provider,
     * or the source chat moved. A result typed now would land in a conversation the user did not choose.
     */
    PAGE_CHANGED,

    /** The page never produced a reply within the watch's own ceiling. */
    TIMEOUT,

    /** The page stopped being readable for long enough that waiting was pointless. */
    PAGE_SILENT,

    /** A result could not be typed into the page, so the model would have waited for something never sent. */
    TYPING_FAILED
}

/** How a watch ended, and the sentence to show. */
sealed class InPageWatchOutcome {
    /** The run itself ended, for one of [InPageStopReason]'s named reasons. */
    data class Stopped(val reason: InPageStopReason, val sentence: String) : InPageWatchOutcome()

    /** The watch gave up for a reason that is not the model's doing. */
    data class Abandoned(val reason: InPageAbandonReason, val sentence: String) : InPageWatchOutcome()
}

/**
 * Watches a provider's page for the answer that carries a tool request, runs the tool, and types the result
 * back — without ever pressing Send.
 *
 * The two properties this class exists for:
 *
 * 1. **It cannot loop on its own history.** A [baseline] of the assistant turns already on the page is taken
 *    before the first message is typed, and only a turn that appears *after* that baseline, and that has
 *    stopped changing, is ever read. A page reloaded or re-read therefore cannot re-run an old request.
 * 2. **It cannot outlive its reason.** Every exit is one of [InPageWatchOutcome]'s named reasons, the
 *    exchange ceiling from [InPageToolRun] still applies, and [isCancelled] is checked on every tick so a
 *    second handoff or a closed tab stops the job instead of leaving it typing into a page nobody is reading.
 *
 * Everything it touches the outside world with is a lambda, so it runs in a test with no WebView, no page and
 * no clock: [readBubbles], [typeMessage], [now] and [sleep] are all supplied by the caller.
 *
 * Reference: lossefanya/WebMCP `packages/extension/src/content/gate.ts:76` `CallGate` — the same three
 * admissions this class needs, in the same order: a turn that was on screen before we attached is history and
 * is never run (`beginScan`/`seeding`), a turn that is still changing is `settling` and is never run, and a
 * call already dealt with is never run twice. The reference watches a MutationObserver over a live DOM; this
 * app polls a finished answer list, so the de-duplication is a baseline plus the newest text it has handled.
 */
class InPageToolWatcher(
    private val tools: List<ToolExecutor>,
    private val ceiling: Int = InPageTools.MAX_EXCHANGES,
    private val pollIntervalMs: Long = 1_000L,
    /**
     * How long the newest turn must stay unchanged before it counts as a finished answer.
     *
     * A streaming answer is a block whose closing fence has not arrived, and [InPageTools.parseAnswer] would
     * rightly call that ordinary text — so reading it mid-stream would end every run at the first token.
     */
    private val settleMs: Long = 1_200L,
    private val maxWaitMs: Long = 900_000L,
    private val silentPollLimit: Int = 900
) {

    /** The tools this run may call, by the name the model used. */
    private val byName: Map<String, ToolExecutor> = tools.associateBy { it.definition.name }

    suspend fun watch(
        baseline: List<String>,
        readBubbles: suspend () -> List<String>?,
        typeMessage: suspend (String) -> Boolean,
        isCancelled: () -> Boolean = { false },
        /**
         * Whether the page the run started on has changed under it.
         *
         * Checked on every tick and again immediately before a result is typed, because that is the moment a
         * stale result would be delivered to the wrong conversation.
         */
        pageChanged: () -> Boolean = { false },
        now: () -> Long = { System.currentTimeMillis() },
        sleep: suspend (Long) -> Unit = { delay(it) }
    ): InPageWatchOutcome {
        val run = InPageToolRun(toolNames = byName.keys, maxExchanges = ceiling)
        val startedAt = now()
        var seenCount = baseline.size
        var handled = baseline.lastOrNull().orEmpty()
        var pending = ""
        var pendingAt = 0L
        var silentPolls = 0

        while (true) {
            if (isCancelled()) {
                return InPageWatchOutcome.Abandoned(
                    reason = InPageAbandonReason.CANCELLED,
                    sentence = "Stopped watching the page: the transfer was replaced or the tab was closed."
                )
            }
            if (pageChanged()) {
                return InPageWatchOutcome.Abandoned(
                    reason = InPageAbandonReason.PAGE_CHANGED,
                    sentence = "Stopped: the page or the chat changed, so no result was typed into it."
                )
            }
            if (now() - startedAt > maxWaitMs) {
                return InPageWatchOutcome.Abandoned(
                    reason = InPageAbandonReason.TIMEOUT,
                    sentence = "Stopped watching the page after " + (maxWaitMs / 1000) + "s without a reply."
                )
            }

            val bubbles = readBubbles()
            if (bubbles == null) {
                silentPolls++
                if (silentPolls >= silentPollLimit) {
                    return InPageWatchOutcome.Abandoned(
                        reason = InPageAbandonReason.PAGE_SILENT,
                        sentence = "Stopped watching the page: its answers could no longer be read."
                    )
                }
                sleep(pollIntervalMs)
                continue
            }
            silentPolls = 0

            val newest = bubbles.lastOrNull().orEmpty()
            val isNew = bubbles.size > seenCount || (newest.isNotEmpty() && newest != handled)
            if (!isNew || newest.isBlank()) {
                sleep(pollIntervalMs)
                continue
            }

            // Still changing: remember when it changed and wait for it to hold still.
            if (newest != pending) {
                pending = newest
                pendingAt = now()
                sleep(pollIntervalMs)
                continue
            }
            if (now() - pendingAt < settleMs) {
                sleep(pollIntervalMs)
                continue
            }

            handled = newest
            seenCount = bubbles.size
            pending = ""

            when (val step = run.next(newest)) {
                is InPageStep.RunTool -> {
                    // The last moment to notice: the answer arrived, and the page it arrived on may not be
                    // the page the run began on any more.
                    if (pageChanged()) {
                        return InPageWatchOutcome.Abandoned(
                            reason = InPageAbandonReason.PAGE_CHANGED,
                            sentence = "Stopped: the page or the chat changed, so no result was typed into it."
                        )
                    }
                    val executor = byName[step.call.name]
                        ?: return InPageWatchOutcome.Stopped(
                            reason = InPageStopReason.UNKNOWN_TOOL,
                            sentence = "\"" + step.call.name + "\" is not a tool this build can run."
                        )
                    val result = executor.execute(step.call)
                    val message = InPageTools.renderToolResult(step.call, result)
                    if (!typeMessage(message)) {
                        return InPageWatchOutcome.Abandoned(
                            reason = InPageAbandonReason.TYPING_FAILED,
                            sentence = "Stopped: the tool result could not be typed into the page."
                        )
                    }
                }

                is InPageStep.End -> return InPageWatchOutcome.Stopped(step.reason, step.sentence)
            }
            sleep(pollIntervalMs)
        }
    }
}
