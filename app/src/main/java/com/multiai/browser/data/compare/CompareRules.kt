package com.multiai.browser.data.compare

import com.multiai.browser.data.export.Broadcast
import com.multiai.browser.data.export.BroadcastResult
import com.multiai.browser.data.export.BroadcastRun
import com.multiai.browser.data.export.BroadcastTarget

/**
 * r353: one prompt, two providers, read side by side.
 *
 * The shape follows ChatHub (`852efba00ca7f2888093510b3add33f3ee01dc9b`, MIT): one prompt typed once and carried
 * to every bot in the conversation, each bot's own stream reporting its own outcome, and a failure arriving as a
 * value rather than as a blank message - `src/app/bots/abstract-bot.ts:17-20` types the stream as
 * `{ type: 'ERROR', error: ChatError }` beside `ANSWER`/`DONE`, `:62-71` wraps and hands that error to
 * `controller.error`, and `src/utils/errors.ts:1-30` names every failure (quota, unauthorised, network) so the
 * pane can say which one it was. **Pattern and shape adopted, no code copied.** What is not taken: ChatHub sends
 * through each site's own injected API script; this app has one way to talk to a provider - the r214 fan-out send
 * - and a comparison uses that rather than a second one.
 *
 * Two things this file decides, and both are tested:
 *
 * - **the pairing rule**: exactly two providers, distinct, both in the catalogue the app actually has, and
 *   neither of them the shared `generic` profile - that one has no site of its own to send to.
 * - **the prompt**: the text is carried exactly as given. Nothing here trims it, rewraps it or cuts it, so the
 *   two sides receive the same bytes; a blank prompt is refused before anything is opened.
 */
data class ComparePlan(
    /** The text both sides receive, character for character as the person wrote it. */
    val prompt: String,
    val leftProviderId: String,
    val rightProviderId: String
)

sealed interface ComparePlanResult {
    data class Ready(val plan: ComparePlan) : ComparePlanResult
    data class Refused(val reason: String) : ComparePlanResult
}

/** What one side of a comparison is doing. A failed side keeps a sentence; it is never an empty pane. */
enum class CompareSideStatus { WAITING, SENDING, ANSWERED, FAILED }

/**
 * One side. [modelLabel] is filled where the app knows which model answered; a web page does not say, so
 * [MODEL_NOT_REPORTED] is the honest value there rather than a guess.
 */
data class CompareSide(
    val providerId: String,
    val providerLabel: String,
    /**
     * r354: the tab this side was sent through. Empty when the side was built by a test or before the send,
     * which is why it is last and defaulted: the r353 rule tests build sides from a plan and never name a tab.
     */
    val tabId: String = "",
    val modelLabel: String = MODEL_NOT_REPORTED,
    val status: CompareSideStatus = CompareSideStatus.WAITING,
    val answer: String = "",
    val failureReason: String = "",
    val latencyMs: Long = 0L
) {
    companion object {
        const val MODEL_NOT_REPORTED = "model not reported by the page"
    }
}

/** One comparison: the prompt that was sent, and the two sides. */
data class CompareSession(
    val prompt: String,
    val left: CompareSide,
    val right: CompareSide
) {
    val sides: List<CompareSide> get() = listOf(left, right)

    /** True when both sides have finished, one way or the other, which is when the pair is worth reading. */
    val settled: Boolean
        get() = sides.all {
            it.status == CompareSideStatus.ANSWERED || it.status == CompareSideStatus.FAILED
        }
}

/** One side's tab: one that is already open, or one the comparison opens for it. */
sealed interface CompareTabChoice {
    data class Reuse(val tabId: String) : CompareTabChoice
    data class Open(val providerId: String) : CompareTabChoice
}

/** Which tab each side will use, decided before anything opens or sends. */
data class CompareTabPlan(val left: CompareTabChoice, val right: CompareTabChoice)

object CompareRules {

    /** The id of the shared fallback profile: it has no site of its own, so it cannot be one side of a send. */
    const val GENERIC_PROFILE_ID = "generic"

    /**
     * Decide whether these two providers can be compared, and with what text.
     *
     * [availableProviderIds] is the catalogue in use, so a comparison cannot name a provider the app does not
     * have. Every refusal is a sentence the screen can show as it stands.
     */
    fun plan(
        prompt: String,
        leftProviderId: String?,
        rightProviderId: String?,
        availableProviderIds: List<String>
    ): ComparePlanResult {
        if (prompt.isBlank()) {
            return ComparePlanResult.Refused("A comparison needs a prompt.")
        }
        val left = leftProviderId?.trim().orEmpty()
        val right = rightProviderId?.trim().orEmpty()
        if (left.isEmpty() || right.isEmpty()) {
            return ComparePlanResult.Refused("Choose two providers to compare.")
        }
        if (left == right) {
            return ComparePlanResult.Refused("A comparison needs two different providers.")
        }
        for (id in listOf(left, right)) {
            if (id == GENERIC_PROFILE_ID) {
                return ComparePlanResult.Refused(
                    "The generic profile has no site of its own, so it cannot be one side of a comparison."
                )
            }
            if (id !in availableProviderIds) {
                return ComparePlanResult.Refused("'" + id + "' is not in the provider list.")
            }
        }
        // The prompt is passed through untouched: this is the line that makes "the same text to both" true.
        return ComparePlanResult.Ready(ComparePlan(prompt = prompt, leftProviderId = left, rightProviderId = right))
    }

    /** A session with both sides waiting, built from a plan. */
    fun session(
        plan: ComparePlan,
        labelOf: (String) -> String
    ): CompareSession = CompareSession(
        prompt = plan.prompt,
        left = CompareSide(providerId = plan.leftProviderId, providerLabel = labelOf(plan.leftProviderId)),
        right = CompareSide(providerId = plan.rightProviderId, providerLabel = labelOf(plan.rightProviderId))
    )

    /** The text a side was sent. Both sides of one session report the session's own prompt, by construction. */
    fun textSentTo(session: CompareSession, side: CompareSide): String = session.prompt

    /** The side that answered: its answer as the page gave it, with nothing added and nothing cut. */
    fun answered(side: CompareSide, answer: String, latencyMs: Long = side.latencyMs): CompareSide = side.copy(
        status = CompareSideStatus.ANSWERED,
        answer = answer,
        failureReason = "",
        latencyMs = latencyMs
    )

    /** The side that failed: the reason the send gave, kept so the pane says why instead of staying empty. */
    fun failed(side: CompareSide, reason: String, latencyMs: Long = side.latencyMs): CompareSide = side.copy(
        status = CompareSideStatus.FAILED,
        answer = "",
        failureReason = reason.ifBlank { "the send failed and gave no reason" },
        latencyMs = latencyMs
    )

    fun sending(side: CompareSide): CompareSide = side.copy(status = CompareSideStatus.SENDING)

    // ── r357: the comparison opens its own tabs ──────────────────────────────

    /**
     * The sentence a comparison is refused with when one of its providers cannot be opened.
     *
     * The rule it carries: **nothing is sent to either side.** A comparison with one side missing is not a
     * comparison, and a prompt in one box with an empty pane beside it is the failure this sentence exists to
     * prevent. The refusal happens before any send, so no side is ever left holding a prompt the other never got.
     */
    fun openRefusedSentence(providerLabel: String): String =
        "Could not open " + providerLabel + ", so nothing was sent to either side: a comparison with one side " +
            "missing is not a comparison."

    /**
     * What the two tabs are after the comparison: **they stay open.**
     *
     * Nothing is closed, for two reasons. The answer is on the page as well as in the session, and a tab that
     * disappears while its answer is being read is a worse surprise than a tab that stays. And closing one would
     * mean selecting it first, which moves the person's view without them asking. So [tabsToClose] is always
     * empty, and [aftercareSentence] says so in the dialog instead of leaving it to be discovered.
     */
    fun tabsToClose(plan: CompareTabPlan): List<String> = emptyList()

    fun aftercareSentence(plan: CompareTabPlan): String {
        val opened = listOf(plan.left, plan.right).filterIsInstance<CompareTabChoice.Open>()
        return if (opened.isEmpty()) {
            "Both providers were already open, and both tabs stay open."
        } else {
            "The tabs this comparison opened stay open too: nothing is closed behind you."
        }
    }

    /**
     * Which tab each side uses: the one already open for that provider, or a new one for it.
     *
     * [openTabs] is tab id to provider id, which is what the app's own tab map holds. The first tab in that map
     * for a provider is the one reused, so a provider with two tabs open does not grow a third.
     */
    fun tabPlan(
        leftProviderId: String,
        rightProviderId: String,
        openTabs: Map<String, String>
    ): CompareTabPlan = CompareTabPlan(
        left = choiceFor(leftProviderId, openTabs),
        right = choiceFor(rightProviderId, openTabs)
    )

    private fun choiceFor(providerId: String, openTabs: Map<String, String>): CompareTabChoice {
        val existing = openTabs.entries.firstOrNull { entry -> entry.value == providerId }?.key
        return if (existing != null) CompareTabChoice.Reuse(existing) else CompareTabChoice.Open(providerId)
    }

    /** What a side shows after a send that did not carry an answer back. */
    const val NO_ANSWER_READ = "the prompt was sent, and no answer was read back"

    /**
     * r354: the side after one send, from the send's own outcome and the text read back from that tab.
     *
     * A send that failed says why; a send that went through but produced no readable answer says that instead of
     * showing an empty answer as if it were one. Nothing here can leave a side with no text at all.
     */
    fun fromSend(side: CompareSide, outcome: SendOutcome, answer: String?): CompareSide = when (outcome) {
        is SendOutcome.Failed -> failed(side, outcome.reason)
        is SendOutcome.Sent -> {
            val text = answer.orEmpty()
            if (text.isBlank()) failed(side, NO_ANSWER_READ) else answered(side, text)
        }
    }

    /**
     * r397: the side after the wait, from [AnswerWait]'s verdict rather than from one immediate look.
     *
     * The old path had a single sentence for every way an answer could be missing, and it said the model had not
     * answered even when it had. This keeps the verdict's own words, so "answered and unreadable" and "nothing
     * appeared" cannot read the same.
     */
    fun fromVerdict(side: CompareSide, verdict: AnswerWait.Verdict, latencyMs: Long = 0L): CompareSide = when (verdict) {
        is AnswerWait.Verdict.Read -> answered(side, verdict.text, latencyMs)
        else -> failed(side, AnswerWait.sentence(verdict), latencyMs)
    }

    /**
     * Builds a synthesis/judge prompt for a 3rd model (ChatHub / Arena judge pattern) when both sides
     * have answered, carrying the original prompt and both answers verbatim up to a safe cap.
     */
    fun judgePrompt(session: CompareSession, maxPerSideChars: Int = 8_000): String? {
        if (session.left.status != CompareSideStatus.ANSWERED ||
            session.right.status != CompareSideStatus.ANSWERED
        ) {
            return null
        }
        return buildString {
            appendLine("I asked two AI assistants the same prompt and want an objective comparison and synthesis.")
            appendLine()
            appendLine("Prompt:")
            appendLine(session.prompt.trim())
            appendLine()
            appendLine("Answer A (${session.left.providerLabel}):")
            appendLine(session.left.answer.trim().take(maxPerSideChars))
            appendLine()
            appendLine("Answer B (${session.right.providerLabel}):")
            appendLine(session.right.answer.trim().take(maxPerSideChars))
            appendLine()
            append("Compare both answers: point out where they agree, any errors or omissions in either one, and provide the clearest combined final answer.")
        }
    }

    /**
     * r354: one document for a comparison, built with the broadcast machinery that already turns one question
     * and several results into one file (`Broadcast.run`, `data/export/BroadcastRun.kt:136`). No second writer.
     *
     * A side that answered contributes its answer under its own provider heading; a side that failed contributes
     * the reason it gave, in its own section, so the document cannot read as if it had two answers.
     */
    fun document(session: CompareSession, startedAtMs: Long): BroadcastRun {
        val targets = session.sides.map { side ->
            BroadcastTarget(tabId = side.tabId, providerId = side.providerId, providerLabel = side.providerLabel)
        }
        // `sent` is true only for a side that answered: a failed side then reads as FAILED with its own reason,
        // and a side that never ran reads as not sent. Any other mapping would print a failure as an empty answer.
        val results = session.sides.map { side ->
            BroadcastResult(
                tabId = side.tabId,
                sent = side.status == CompareSideStatus.ANSWERED,
                answer = side.answer,
                reason = side.failureReason.ifBlank {
                    if (side.status == CompareSideStatus.WAITING) "this side was not sent" else ""
                }
            )
        }
        return Broadcast.run(
            question = session.prompt,
            targets = targets,
            results = results,
            startedAtMs = startedAtMs
        )
    }
}
