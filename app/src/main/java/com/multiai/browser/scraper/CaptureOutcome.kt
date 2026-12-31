package com.multiai.browser.scraper

/**
 * r358: what a capture that produced nothing is allowed to say.
 *
 * r344 claimed this was fixed by giving the endpoint read a bigger budget and a diagnostic line. It was not
 * fixed, and the reason is here: the *outcome* had one sentence for every failure. `BrowserViewModel` printed
 * "the chat history did not finish loading within 3 minutes" whenever the transcript was null - a timeout, an
 * endpoint payload that parsed to zero messages, a scroll capture that read nothing, all the same sentence. A
 * person reading it cannot tell a slow page from an empty read, which is the silent failure he keeps reporting.
 *
 * The rule this object enforces: **a capture that ends with no transcript ends with the sentence that names
 * which of the three things happened**, and the fallback always ends in either a capture or that sentence.
 */
object CaptureOutcome {

    /** The endpoint answered, and its own data held no messages at all. */
    fun endpointEmptyMessage(providerLabel: String): String =
        "The " + providerLabel + " endpoint read answered, and it held no messages."

    /**
     * r384: the sentence for the ending that was silent - an endpoint attempt that did not answer, with the scroll
     * capture continuing behind it.
     *
     * r358 made a capture that produced *nothing* say why. This is the same rule one step earlier. A fallback
     * usually does produce a file, and the file says `endpoint_only (fell back to scroll)` in its header, so the
     * route is a fact about the artefact - but the *reason* was only ever written to `DiagnosticRecorder`, which is
     * off by default, and the person was dropped into a scroll capture with no word at all. That is why "the instant
     * read stopped working" could not be answered from inside the app: the app knew (`endpointStatus`) and told
     * nobody. The sentence names the reason in the same vocabulary the diagnostic log uses, and says where the
     * record of it lives.
     */
    fun fallbackMessage(providerLabel: String, status: String): String {
        val why = when {
            status.startsWith(PageDataLayer.SKIP_PREFIX) ->
                "this build could not start the read on the page (" +
                    status.removePrefix(PageDataLayer.SKIP_PREFIX) + ")"
            status.startsWith("payload_too_large:") ->
                "the conversation is larger than this build reads (" +
                    status.removePrefix("payload_too_large:") + " characters)"
            status.startsWith("empty_payload") -> {
                // r384: the Gemini reader appends where the payload's shape stopped matching, and that suffix is
                // the whole answer to "why did a read that answered produce nothing".
                val shape = status.substringAfter("shape=", "").trim()
                if (shape.isBlank()) {
                    "the page answered and its own data held no messages"
                } else {
                    "the page answered and its own data held no messages (payload shape: " + shape + ")"
                }
            }
            status.startsWith("stalled_silent:") ->
                "the page stopped answering the read after " + stalledSeconds(status) + " seconds"
            status.startsWith("stalled_idle:") ->
                "the page answered but had no request of its own open for " + stalledSeconds(status) + " seconds"
            status == "not_finished" -> "the page never reported its read as finished"
            status == "no_status" -> "the page did not answer the read"
            status == "unreadable_status" -> "the page answered with something this build cannot parse"
            status.startsWith("error:") ->
                "the page reported its own read failed (" + status.removePrefix("error:") + ")"
            else -> "the read produced no transcript"
        }
        return "The instant read of this " + providerLabel + " chat did not answer: " + why +
            ". Continuing as a scroll capture, and this attempt is recorded in the capture log."
    }

    /**
     * The sentence for a capture that produced nothing.
     *
     * [endpointMessageCount] is what the endpoint read parsed to, and is only meaningful when [endpointAnswered].
     * [scrollMessageCount] is what the fallback produced when [scrollRan].
     *
     * Every branch names a fact that actually happened. r364 removed the two branches that named a clock: there is
     * no timeout to report any more, because nothing ends a read but the page's own answer or the person's cancel.
     */
    fun reasonFor(
        providerLabel: String,
        endpointAnswered: Boolean,
        endpointMessageCount: Int,
        scrollRan: Boolean,
        scrollMessageCount: Int
    ): String {
        val endpointEmpty = endpointAnswered && endpointMessageCount == 0
        val scrollEmpty = scrollRan && scrollMessageCount == 0
        return when {
            endpointEmpty && scrollEmpty ->
                endpointEmptyMessage(providerLabel) + " The scroll capture read nothing either, so nothing was saved."
            endpointEmpty ->
                endpointEmptyMessage(providerLabel) + " Nothing was saved."
            scrollEmpty ->
                DataLayerBudget.emptyScrollMessage(providerLabel)
            // Nothing above happened, so the read never produced a transcript for a reason none of these
            // describe. Saying so is still better than claiming a cause that did not happen.
            else ->
                "The capture of this " + providerLabel + " page produced no transcript and did not say why. " +
                    "Nothing was saved."
        }
    }

    /**
     * r360: the read stopped on the provider's page boundary, and the sentence says so with the real numbers.
     *
     * The Gemini read-conversation request asks for 1000 turns and the server answers with 100, which is 200
     * messages. A conversation longer than that came back as its last page and nothing said so. The total is not
     * in the payload this build reads, so the sentence states what was read and that it is one page - not a total
     * it does not know.
     */
    fun onePageMessage(providerLabel: String, messages: Int): String =
        "Read " + messages + " messages from " + providerLabel + ", which is one full page of its history. The " +
            "older messages were not read: this build cannot ask this provider for the next page, so use scroll " +
            "mode for the whole conversation."

    /** The payload was larger than this build parses, and it says by how much. */
    fun payloadTooLargeMessage(providerLabel: String, characters: Int): String =
        "The " + providerLabel + " conversation is " + characters + " characters, and this build reads up to " +
            PageDataLayer.MAX_PAYLOAD_CHARS + ". The endpoint read was discarded rather than half-parsed: use " +
            "scroll mode for this conversation, or split it."

    /**
     * r365: whether a saved scroll capture was complete.
     *
     * r364 removed the top as an ending, so nothing here can say "reached the top": the two inputs are the only two
     * facts the save path has, and a capture is complete only when the page was quiet and no ceiling stopped it.
     * It is a function because the ViewModel used to compute it inline as `!pageStillLoading && !limitReached`,
     * which is not a thing a test could call.
     */
    fun reachedHistoryBoundary(pageStillLoading: Boolean, limitReached: Boolean): Boolean =
        !pageStillLoading && !limitReached

    /**
     * The note the transcript header carries when a saved capture was partial, or null when it was complete.
     *
     * The three causes are the three the save sentence also names, and they are mutually exclusive in the order
     * below: the page was still loading, it stopped at a ceiling whose number the page reported, or it stopped at a
     * ceiling with no number. Nothing names a top.
     */
    fun historyBoundaryNote(
        pageStillLoading: Boolean,
        limitReached: Boolean,
        turnCeiling: Int
    ): String? = when {
        pageStillLoading ->
            "The capture ended while this page was still loading older messages, so the turns above the last one " +
                "it rendered are not in this file."
        limitReached && turnCeiling > 0 ->
            "The capture stopped at its own ceiling of " + turnCeiling + " turns, so the turns above that ceiling " +
                "are not in this file."
        limitReached ->
            "The capture stopped at its own turn ceiling, so the turns above that ceiling are not in this file."
        else -> null
    }

    /**
     * r361, cut at r364: what a scroll capture says when the person saves it.
     *
     * r361 gave this a "you had not reached the top" branch, because a capture used to end when it believed it had
     * reached the top. r364 removes the top entirely: the capture runs until the person presses save, which writes
     * the turns detected at that moment, or X, which stops it. So the sentences are: it stopped at its own ceiling,
     * it was saved while the page was still loading, or it was saved and that is all there is to say.
     *
     * [turns] is what the file holds, [ceiling] the capture's own turn ceiling (the value the page reported, not a
     * constant read here), [limitReached] whether that ceiling is what stopped it, [pageStillLoading] whether the
     * page was still fetching or rendering when the person saved, and [rejectedTurns] how many turns the page handed
     * over with no readable text.
     */
    fun manualCaptureSaveMessage(
        turns: Int,
        ceiling: Int,
        limitReached: Boolean,
        pageStillLoading: Boolean,
        rejectedTurns: Int
    ): String {
        val unread = if (rejectedTurns > 0) {
            " (" + rejectedTurns + " turn(s) the page showed had no readable text and are not in it)"
        } else {
            ""
        }
        val head = when {
            limitReached && ceiling > 0 ->
                "Saved " + turns + " turns, then stopped at this capture's own ceiling of " + ceiling +
                    " turns, so the page may hold more."
            limitReached ->
                "Saved " + turns + " turns, then stopped at this capture's own turn ceiling, so the page may " +
                    "hold more."
            pageStillLoading -> ManualCaptureTop.stillLoadingSentence(turns)
            else -> "Saved " + turns + " turns, which is what had been detected when you saved."
        }
        return head + unread
    }

    /**
     * r359: the sentence for a read that did not become a transcript, built from [PageDataLayer.describeStatus].
     *
     * The knowledge was always there - `describeStatus` returns `payload_too_large:N`, `empty_payload`,
     * `not_finished`, `no_status`, `unreadable_status` or `error:X` - and none of it reached the screen. This is
     * the function that carries it, so the person is told which of the six happened instead of "no messages".
     */
    fun reasonForStatus(
        providerLabel: String,
        status: String,
        scrollRan: Boolean,
        scrollMessageCount: Int
    ): String {
        val scrollEmpty = scrollRan && scrollMessageCount == 0
        val head = when {
            status.startsWith("payload_too_large:") -> {
                val characters = status.substringAfter("payload_too_large:").toIntOrNull() ?: 0
                payloadTooLargeMessage(providerLabel, characters)
            }
            status.startsWith(PageDataLayer.SKIP_PREFIX) ->
                "The " + providerLabel + " page has no instant read this build can start (" +
                    status.removePrefix(PageDataLayer.SKIP_PREFIX) + "), so nothing was read."
            status == "empty_payload" -> endpointEmptyMessage(providerLabel) + " Nothing was saved."
            status.startsWith("stalled_silent:") ->
                "The " + providerLabel + " page stopped answering the read after " + stalledSeconds(status) +
                    " seconds, so nothing was read."
            status.startsWith("stalled_idle:") ->
                "The " + providerLabel + " page answered but had no request of its own open for " +
                    stalledSeconds(status) + " seconds, so nothing was read."
            status == "not_finished" ->
                "The " + providerLabel + " page never reported its own read as finished, so nothing was read."
            status == "no_status" ->
                "The " + providerLabel + " page did not answer the read at all, so nothing was read."
            status == "unreadable_status" ->
                "The " + providerLabel + " page answered the read with something this build cannot parse."
            status.startsWith("error:") ->
                "The " + providerLabel + " page reported its own read failed (" +
                    status.removePrefix("error:") + "), so nothing was read."
            else -> reasonFor(
                providerLabel = providerLabel,
                endpointAnswered = false,
                endpointMessageCount = 0,
                scrollRan = scrollRan,
                scrollMessageCount = scrollMessageCount
            )
        }
        return if (scrollEmpty) {
            head + " " + DataLayerBudget.emptyScrollMessage(providerLabel)
        } else {
            head
        }
    }

    /**
     * r315, kept structural: a route may read the provider's own data only when it is endpoint-first.
     *
     * This exists because the rule was a comment in one function. A comment cannot stop a second caller; a
     * function that every data-layer read goes through can.
     */
    fun mayReadDataLayer(plan: CaptureRoute.Plan): Boolean = plan.endpointFirst

    /**
     * r385: the status object a page answered with, whether the WebView handed it back quoted or bare.
     *
     * `WebView.evaluateJavascript` answers with a **JSON-encoded string**: a script whose last expression is
     * `JSON.stringify({...})` comes back as `"{\"done\":false,...}"`, quotes and escapes included. Every other reader
     * in this feature unwraps that before parsing - [PageDataLayer.unwrapJsString] for the status and the payload,
     * `parseEvalJsonObject` in the ViewModel for the start answers. This function existed without the unwrap, so
     * `JSONObject(text)` threw on the real answer and [isFinished] returned false for **every** poll of **every**
     * provider. That is why a read could start and never complete: the app never saw the page say it was done.
     */
    fun statusObject(statusJson: String?): org.json.JSONObject? {
        val text = statusJson?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return null
        val unwrapped = if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            runCatching { org.json.JSONObject("{\"v\":$text}").getString("v") }.getOrDefault(text)
        } else {
            text
        }
        return runCatching { org.json.JSONObject(unwrapped) }.getOrNull()
    }

    /**
     * Whether a polled status says the page is finished.
     *
     * r358: a status that could not be read at all is **not** finished. The old check was
     * `status?.optBoolean("done") ?: true`, so one failed evaluate - a busy page, a dropped IPC - read as
     * "done" and returned a null payload, which the caller reported as a timeout it never had.
     *
     * r385: the rule kept, and the reason it could never fire: the parse above is what makes it a rule instead of
     * a permanent false. A missing answer is still not an ending; it is now counted by [CaptureStall] instead of
     * being waited on forever.
     */
    fun isFinished(statusJson: String?): Boolean =
        statusObject(statusJson)?.optBoolean("done", false) ?: false

    /**
     * r385: what a page's status says about the read it is running, for the stall rule in [CaptureStall].
     *
     * The three cases are the three the app can actually tell apart, and they are not the same fact: a request of
     * the page's own still open is progress; a page that answers "not done, nothing in flight" has a wedged script;
     * a page that answers nothing at all is not running JS for this tab.
     */
    enum class Wait {
        /** The page answered, and a request of its own is open. That is progress, whatever the clock says. */
        IN_FLIGHT,
        /** The page answered, and no request is open: this read is not going to finish on its own. */
        IDLE,
        /** The page did not answer at all: a failed evaluate, a paused tab, a dead JS thread. */
        SILENT
    }

    fun waitOf(statusJson: String?): Wait {
        val status = statusObject(statusJson) ?: return Wait.SILENT
        return if (status.optBoolean("inFlight", false)) Wait.IN_FLIGHT else Wait.IDLE
    }

    /**
     * r385: what a read that did not finish was waiting on, in the ledger's vocabulary.
     *
     * A skip never got as far as a page answer, a stall waited on the page's status, and everything else waited on
     * an answer that arrived and was not a transcript.
     */
    fun waitingOn(status: String): String = when {
        status.startsWith("stalled_") -> "page_status"
        status.startsWith(PageDataLayer.SKIP_PREFIX) -> "data_layer_start"
        else -> "page_answer"
    }

    /** The whole seconds a `stalled_*:<ms>` status carries. */
    private fun stalledSeconds(status: String): String =
        ((status.substringAfter(':', "").toLongOrNull() ?: 0L) / 1000L).toString()
}
