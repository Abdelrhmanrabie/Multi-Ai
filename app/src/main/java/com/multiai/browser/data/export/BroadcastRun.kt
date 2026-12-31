package com.multiai.browser.data.export

/**
 * r285: one question, several providers, every answer kept apart.
 *
 * The rule this file exists to enforce: **an answer belongs to the tab that produced it, and nothing
 * else.** Attribution is by tab id, never by order of arrival, never by label, and never by "the only
 * one that answered". A provider that did not answer keeps its place in the result with the reason it
 * did not, so a broadcast can never look like it had more answers than it had.
 */
data class BroadcastTarget(
    val tabId: String,
    val providerId: String,
    val providerLabel: String
)

/**
 * [TIMED_OUT] is a provider the run had already asked and was still waiting on when the broadcast hit its
 * deadline. It is not [NOT_SENT] - that provider was never asked - and it is not [EMPTY] - no answer was
 * read because there was no time left to read one, which is a different fact.
 */
enum class BroadcastState { ANSWERED, EMPTY, NOT_SENT, FAILED, TIMED_OUT }

/** One provider's outcome. [answer] is only ever the text that provider's own tab produced. */
data class BroadcastAnswer(
    val target: BroadcastTarget,
    val state: BroadcastState,
    val answer: String,
    val reason: String,
    val latencyMs: Long = 0L
) {
    val stateLabel: String get() = state.name.lowercase()
}

/** What the run recorded from one tab, before attribution. */
data class BroadcastResult(
    val tabId: String,
    val sent: Boolean,
    val answer: String,
    val reason: String = "",
    /** r294: the broadcast's deadline cut this tab's wait short, so [answer] is whatever had arrived. */
    val timedOut: Boolean = false,
    val latencyMs: Long = 0L
)

data class BroadcastRun(
    val question: String,
    val answers: List<BroadcastAnswer>,
    val startedAtMs: Long,
    /** Results that named a tab nobody asked, so they could not be attributed to a provider. */
    val unattributedResults: Int = 0,
    /** r294: true when the run stopped at [Broadcast.DEADLINE_MS] rather than after its last provider. */
    val stoppedAtDeadline: Boolean = false
) {
    val timedOutCount: Int get() = answers.count { it.state == BroadcastState.TIMED_OUT }
    val answeredCount: Int get() = answers.count { it.state == BroadcastState.ANSWERED }
    val silentCount: Int get() = answers.size - answeredCount

    fun fastestAnsweredTabId(): String? = answers
        .filter { it.state == BroadcastState.ANSWERED && it.latencyMs > 0L }
        .minByOrNull { it.latencyMs }
        ?.target
        ?.tabId

    /** The one line a person reads first. */
    fun summaryLine(): String =
        "${answers.size} provider(s) asked, $answeredCount answered, $silentCount did not"

    /**
     * The document: the question once, then one section per provider in the order they were asked, each
     * stating what happened. A section with no answer says why, in the provider's own section.
     */
    fun markdown(): String = buildString {
        appendLine("# Broadcast: ${question.trim().ifBlank { "(no question)" }}")
        appendLine()
        appendLine("- **Asked**: ${answers.size} provider(s)")
        appendLine("- **Answered**: $answeredCount")
        appendLine("- **Did not answer**: $silentCount")
        if (stoppedAtDeadline) {
            appendLine(
                "- **Stopped at its time limit**: after ${Broadcast.DEADLINE_MS / 60_000} minutes; providers " +
                    "not reached say so below, and providers still answering kept whatever had arrived"
            )
        }
        if (unattributedResults > 0) {
            appendLine(
                "- **Unattributed**: $unattributedResults result(s) named a tab that was not asked and " +
                    "were not counted for anyone"
            )
        }
        appendLine()
        appendLine("> Every answer below belongs to the provider named above it. A provider that did not")
        appendLine("> answer keeps its section, with the reason, rather than disappearing.")
        appendLine()
        for (answer in answers) {
            appendLine("---")
            appendLine()
            appendLine("## ${answer.target.providerLabel}")
            appendLine()
            appendLine("- **Provider id**: ${answer.target.providerId}")
            appendLine("- **State**: ${answer.stateLabel}")
            if (answer.state != BroadcastState.ANSWERED) {
                appendLine("- **Why**: ${answer.reason.ifBlank { "no reason was recorded" }}")
                appendLine()
                appendLine("_This provider has no answer in this broadcast._")
            } else {
                appendLine()
                appendLine(answer.answer.trim())
            }
            appendLine()
        }
    }
}

object Broadcast {

    /**
     * r294: how long a whole broadcast may run, in milliseconds. **A judgement call, not a measurement.**
     *
     * Ten minutes, for a loop that asks one provider at a time. A provider that answers usually takes under
     * two minutes, and a provider that never answers already gives up on its own at 90 seconds
     * (`FAN_OUT_COMPARE_TIMEOUT_MS`), so a five- or six-provider run fits before this cap starts to matter.
     * What it bounds is the sum: with no cap, five silent providers are seven and a half minutes of a
     * document that says nothing, and a tab that ignores its own timeout holds the run for as long as it
     * likes. Shorter would cut honest answers off; longer would let one dead tab own the session.
     */
    const val DEADLINE_MS = 10 * 60 * 1000L

    /** The providers to ask, in the order they are open. A tab appears once even if it is passed twice. */
    fun targets(tabs: List<BroadcastTarget>): List<BroadcastTarget> {
        val seen = LinkedHashSet<String>()
        return tabs.filter { target ->
            target.tabId.isNotBlank() && seen.add(target.tabId)
        }
    }

    /**
     * Attributes [results] to [targets] by tab id.
     *
     * A target with no result is `NOT_SENT`; a result whose send failed is `FAILED`; a result with a
     * blank answer is `EMPTY`. A result for a tab that was not asked is counted as unattributed and is
     * never given to a provider.
     */
    fun run(
        question: String,
        targets: List<BroadcastTarget>,
        results: List<BroadcastResult>,
        startedAtMs: Long,
        stoppedAtDeadline: Boolean = false
    ): BroadcastRun {
        val byTab = LinkedHashMap<String, BroadcastResult>()
        for (result in results) {
            // First result for a tab wins: a retry must not replace an answer that already arrived.
            if (!byTab.containsKey(result.tabId)) byTab[result.tabId] = result
        }
        val askedIds = targets.map { it.tabId }.toSet()
        val unattributed = results.count { it.tabId !in askedIds }
        val answers = targets.map { target ->
            val result = byTab[target.tabId]
            when {
                result != null && result.timedOut -> BroadcastAnswer(
                    target = target,
                    state = BroadcastState.TIMED_OUT,
                    answer = result.answer,
                    reason = result.reason.ifBlank {
                        "the broadcast stopped at its time limit while this provider was still answering"
                    },
                    latencyMs = result.latencyMs
                )
                result == null && stoppedAtDeadline -> BroadcastAnswer(
                    target = target,
                    state = BroadcastState.NOT_SENT,
                    answer = "",
                    reason = "the broadcast stopped at its time limit before this provider was asked"
                )
                result == null -> BroadcastAnswer(
                    target = target,
                    state = BroadcastState.NOT_SENT,
                    answer = "",
                    reason = "no result was recorded for this tab"
                )
                !result.sent -> BroadcastAnswer(
                    target = target,
                    state = BroadcastState.FAILED,
                    answer = "",
                    reason = result.reason.ifBlank { "the prompt could not be put in this tab" },
                    latencyMs = result.latencyMs
                )
                result.answer.isBlank() -> BroadcastAnswer(
                    target = target,
                    state = BroadcastState.EMPTY,
                    answer = "",
                    reason = result.reason.ifBlank { "the prompt was sent, and no answer was read back" },
                    latencyMs = result.latencyMs
                )
                else -> BroadcastAnswer(
                    target = target,
                    state = BroadcastState.ANSWERED,
                    answer = result.answer,
                    reason = "",
                    latencyMs = result.latencyMs
                )
            }
        }
        return BroadcastRun(
            question = question,
            answers = answers,
            startedAtMs = startedAtMs,
            unattributedResults = unattributed,
            stoppedAtDeadline = stoppedAtDeadline
        )
    }

    /** A filename that says what it is and when, and stays ASCII. */
    fun fileName(startedAtMs: Long): String {
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
            .withZone(java.time.ZoneId.systemDefault())
            .format(java.time.Instant.ofEpochMilli(startedAtMs))
        return "broadcast_$stamp.md"
    }
}
