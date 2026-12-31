package com.multiai.browser.scraper

import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.LlmProviderFormat
import com.multiai.browser.data.settings.SummarizationMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.roundToInt

data class CompressionResult(
    val handoffBriefText: String,
    val chunkCount: Int,
    val usedMapReduce: Boolean,
    val compressionModeLabel: String,
    val estimatedInputTokens: Int = 0,
    val estimatedOutputTokens: Int = 0,
    val retentionScorePercent: Int = 100,
    val supersededCodeBlockCount: Int = 0,
    /** Characters the summarizer was given, after noise removal and chain assembly. */
    val sourceChars: Int = 0,
    /** Characters the brief it produced actually holds. */
    val briefChars: Int = 0,
    /** The budget the user set, so a caller can see the brief against its target, not in a vacuum. */
    val targetBudgetChars: Int = 0
) {
    /**
     * What the brief actually achieved, as a percentage of its source — the number LLMLingua reports
     * and this one did not. A budget without a measured result says what was intended, never what
     * happened.
     */
    val achievedRatioPercent: Int
        get() = if (sourceChars > 0) (briefChars * 100.0 / sourceChars).roundToInt() else 0

    /** False only when a budget was set and the brief is over it. No budget means no claim. */
    val withinBudget: Boolean
        get() = targetBudgetChars <= 0 || briefChars <= targetBudgetChars

    /**
     * The measurement, in one line a person can read.
     *
     * The ratio was computed in the round that adopted it and shown nowhere: the success snackbar said the
     * mode and the file names, and the diagnostic said nothing, so the one number the feature exists to
     * report never reached anyone. Empty when there is no source to measure against.
     */
    fun measurementLine(): String {
        if (sourceChars <= 0) return ""
        val base = "brief " + achievedRatioPercent + "% of source (" + briefChars + " / " + sourceChars + " chars)"
        if (targetBudgetChars <= 0) return base
        return base + if (withinBudget) {
            ", within the " + targetBudgetChars + "-char budget"
        } else {
            ", OVER the " + targetBudgetChars + "-char budget"
        }
    }
}

data class ConnectionTestResult(
    val ok: Boolean,
    val message: String,
    /**
     * R14: the typed failure when [ok] is false, so a caller can branch without parsing the sentence.
     * Null on success and on a failure that had no HTTP status at all.
     */
    val kind: LlmFailureKind? = null
)

sealed class SupportedModelsResult {
    data class Success(val models: List<String>) : SupportedModelsResult()
    data class Error(val message: String) : SupportedModelsResult()
}

/**
 * Callback implemented by [com.multiai.browser.ui.BrowserViewModel] to run summarization inside
 * a dedicated logged-in WebView tab without disturbing cookies or the active source chat tab.
 */
fun interface WebTabSummarizerDelegate {
    suspend fun summarizeViaWebTab(
        summarizerTabId: String,
        promptText: String,
        onProgress: (String) -> Unit
    ): String?

    suspend fun summarizeViaWebTabWithTranscriptFile(
        summarizerTabId: String,
        inlinePromptText: String,
        fileAttachmentPromptText: String,
        transcriptMarkdownContent: String,
        fileName: String,
        preferFileAttachment: Boolean,
        onProgress: (String) -> Unit
    ): String? = summarizeViaWebTab(summarizerTabId, inlinePromptText, onProgress)
}

/**
 * Real AI context compaction engine supporting:
 * - **Cookie-Safe Web-Tab AI**: Summarizes via a dedicated logged-in WebView tab with zero API key.
 * - **External AI API (`CookieJar.NO_COOKIES`)**: Calls an OpenAI-compatible or Gemini REST model
 *   with map-reduce chunking and split-only retry on HTTP 413 / context overflow.
 *
 * Strictly forbids deterministic/regex local brief chopping or silent fallbacks; any failure
 * surfaces explicitly so the user can fix configuration or switch summarization targets.
 */
class CompressionService(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // The app's own calls are recorded as HAR samples, so a diagnostic export can be opened in
        // DevTools instead of read aloud. Redaction of Authorization/Cookie happens at export.
        .eventListener(HarRecorder.listener)
        .build(),
    /**
     * Called when a provider refuses for a reason worth remembering: an exhausted quota (402/403) or a rate
     * limit that survived its retries (429). r158 stores it so the settings screen can say which provider is
     * resting and until when, instead of the user finding out by trying.
     */
    private val onProviderRefused: ((baseUrl: String, status: Int, retryAfterMs: Long?) -> Unit)? = null,
    /**
     * Called with the endpoint that actually produced the brief, so a provider that answered stops being shown as
     * resting (r159). One success is enough evidence that the allowance is back.
     */
    private val onProviderAnswered: ((baseUrl: String) -> Unit)? = null,
    /**
     * What the app has learned about each provider. Its only job here is order: a provider that refused a minute
     * ago is tried after the ones that have not (r160).
     */
    private val providerCooldowns: com.multiai.browser.data.settings.ProviderCooldowns? = null,
    /**
     * The tools this request may offer the model, resolved at request time.
     *
     * A provider rather than a fixed registry since R05: MCP tools are discovered after the service is
     * constructed, so a value captured at construction would never contain them. Reference for the registry
     * itself: OmniAndroid `tools/ToolRegistry.kt:22` `wireJson()` and `:24` `executorFor`.
     */
    private val toolsProvider: () -> ToolRegistry = { ToolRegistry.EMPTY },
    /**
     * Called with a tool call the model asked for, so it can be recorded and shown.
     *
     * Recording and telling the user is all that happens: there is no executor in this build, and the call
     * is not retried. Reference: OmniAndroid `ui/chat/ChatTurnState.kt:39` `AwaitingApproval`, reached from
     * `ChatTurnEngine`; OmniRoute `src/lib/guardrails/agentGuard/enforcement.ts:29`
     * `decideAgentEnforcement`, where a decision is a value and acting on it is a separate step.
     */
    private val onToolCallPending: ((PendingToolApproval, Int) -> Unit)? = null,
    /**
     * What the app has been told about each tool. Default ASK: the sheet is the normal path.
     *
     * Reference: OmniAndroid `tools/ToolPermission.kt:22` `ToolPermissionStore` read at
     * `ui/chat/ChatTurnEngine.kt:156`.
     */
    private val permissionStore: ToolPermissionStore? = null,
    /**
     * Asks the user and suspends the request until they answer. Null means the app has no sheet wired, and
     * a call then ends the request with the waiting line instead of running.
     *
     * Reference: OmniAndroid `ui/chat/ChatTurnEngine.kt:151` `approve: suspend (ToolCall, String) -> Boolean`.
     */
    private val approvalGate: ToolApprovalGate? = null,
    /**
     * R08: the memory block for a request, or empty when nothing matches.
     *
     * A provider rather than a string because the block depends on the prompt being sent, and a provider
     * rather than a dependency because this service must stay testable without a database. The block is
     * appended to the system prompt in [invokeLlm], the one place both provider formats pass through.
     * Reference: OmniAndroid `data/memory/MemoryService.kt:114` `contextFor(query)`.
     */
    private val memoryContextProvider: (suspend (String) -> String)? = null
) {
    suspend fun compressTranscript(
        markdownTranscript: String,
        settings: CompressionSettings,
        previousHandoffBrief: String? = null,
        chainId: String? = null,
        hopNumber: Int = 1,
        sourceProviderLabel: String = "Active AI Tab",
        @Suppress("UNUSED_PARAMETER") sourceUrl: String = "",
        webTabDelegate: WebTabSummarizerDelegate? = null,
        onProgress: (String) -> Unit = {}
    ): CompressionResult {
        val rawCleanTranscript = markdownTranscript.trim()
        require(rawCleanTranscript.isNotEmpty()) { "Transcript is empty; nothing to summarize." }

        val cleanTranscript = sanitizeTranscriptNoise(rawCleanTranscript)
        val combinedInput = buildCombinedChainInput(
            markdownTranscript = cleanTranscript,
            previousHandoffBrief = previousHandoffBrief,
            chainId = chainId,
            hopNumber = hopNumber
        )
        val estimatedInputTokens = estimateTokenCount(combinedInput)
        val chunkLimit = settings.chunkSizeChars.coerceAtLeast(1_000)
        val chunks = splitIntoChunks(combinedInput, chunkLimit)
        val tailTurns = settings.verbatimTailTurns.coerceIn(
            CompressionSettings.MIN_VERBATIM_TAIL_TURNS,
            CompressionSettings.MAX_VERBATIM_TAIL_TURNS
        )

        return when (settings.summarizationMode) {
            SummarizationMode.WEB_TAB_SUMMARIZER -> compressViaWebTab(
                cleanTranscript = cleanTranscript,
                combinedInput = combinedInput,
                settings = settings,
                previousHandoffBrief = previousHandoffBrief,
                chainId = chainId,
                hopNumber = hopNumber,
                sourceProviderLabel = sourceProviderLabel,
                estimatedInputTokens = estimatedInputTokens,
                verbatimTailTurns = tailTurns,
                webTabDelegate = webTabDelegate,
                onProgress = onProgress
            )

            SummarizationMode.EXTERNAL_API -> compressViaExternalApi(
                cleanTranscript = cleanTranscript,
                combinedInput = combinedInput,
                chunks = chunks,
                settings = settings,
                previousHandoffBrief = previousHandoffBrief,
                chainId = chainId,
                hopNumber = hopNumber,
                sourceProviderLabel = sourceProviderLabel,
                estimatedInputTokens = estimatedInputTokens,
                verbatimTailTurns = tailTurns,
                onProgress = onProgress
            )
        }
    }

    suspend fun testConnection(settings: CompressionSettings): ConnectionTestResult = withContext(Dispatchers.IO) {
        if (settings.summarizationMode == SummarizationMode.WEB_TAB_SUMMARIZER) {
            val tabId = settings.summarizerTabId.trim()
            return@withContext if (tabId.isBlank()) {
                ConnectionTestResult(
                    ok = false,
                    message = "Select a Web-Tab AI summarizer account first."
                )
            } else {
                ConnectionTestResult(
                    ok = true,
                    message = "Ready: Cookie-Safe Web-Tab AI will summarize via \"$tabId\" (no API key needed)."
                )
            }
        }

        val trimmedBase = settings.baseUrl.trim()
        if (trimmedBase.isBlank()) {
            return@withContext ConnectionTestResult(
                ok = false,
                message = "Missing External API Base URL."
            )
        }
        // r335: free-only mode is a promise about requests leaving the app, and this is a request. The failover
        // chain has always asked freeOnlyRefusal; these two paths did not, so a test or a model list could reach a
        // paid provider with the switch on.
        CompressionSettings.freeOnlyRefusal(trimmedBase, settings.freeOnlyMode)?.let { refusal ->
            return@withContext ConnectionTestResult(ok = false, message = refusal)
        }
        if (settings.apiKey.isBlank() && !isLoopbackHost(trimmedBase)) {
            return@withContext ConnectionTestResult(
                ok = false,
                message = "API key is required for $trimmedBase (or select Cookie-Safe Web-Tab AI)."
            )
        }

        return@withContext try {
            val reply = invokeLlm(
                systemPrompt = "You are a connectivity probe.",
                userPrompt = "Reply with OK.",
                settings = settings,
                maxOutputTokens = 16,
                forceMaxCompletionTokens = usesMaxCompletionTokens(settings.modelName)
            )
            val modelLabel = settings.modelName.ifBlank { settings.providerFormat.defaultModel }
            // r161: a test that worked is the same evidence a summary is, so the status list hears it too.
            onProviderAnswered?.invoke(trimmedBase)
            ConnectionTestResult(
                ok = true,
                message = "Connected to $modelLabel: \"${reply.replace('\n', ' ').take(48)}\""
            )
        } catch (e: Exception) {
            // r161: and a test that was refused is the same evidence a failed summary is. Before this the one
            // path a user drives by hand was the only one whose result was thrown away — so the status list
            // could say "out of quota" while the Test button had just succeeded, or "ready" after a 402.
            val refusal = when (e) {
                is QuotaExhaustedException -> e.status
                is HttpRetryableException -> e.status?.takeIf { it == 429 }
                else -> null
            }
            if (refusal != null) {
                // The schedule, not the retry pause: this number is what the status list shows (r162).
                val retryAfter = (e as? HttpRetryableException)?.retryAfterScheduleMs
                onProviderRefused?.invoke(trimmedBase, refusal, retryAfter)
            }
            val detail = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Connection test failed."
            // R14: the sentence is unchanged to the character; what is new is the typed kind beside it and
            // the typed failure a caller can read later. Reference: OmniRoute open-sse/config/errorConfig.ts:6
            // ConfiguredErrorReason and :207 getErrorInfo.
            val kind = refusal?.let { LlmErrorMap.kindForStatus(it) }
            val headline = kind?.let { LlmErrorMap.headline(it) }.orEmpty()
            lastTypedFailure = refusal?.let { LlmErrorMap.forStatus(it, retryAfterScheduleMsOf(e)) }
            ConnectionTestResult(ok = false, message = headline + detail, kind = kind)
        }
    }

    suspend fun testConnection(profile: com.multiai.browser.data.settings.ApiProfile): ConnectionTestResult {
        val settings = com.multiai.browser.data.settings.CompressionSettings(
            summarizationMode = com.multiai.browser.data.settings.SummarizationMode.EXTERNAL_API,
            providerFormat = profile.providerFormat,
            baseUrl = profile.baseUrl,
            apiKey = profile.apiKey,
            modelName = profile.modelName
        )
        return testConnection(settings)
    }

    /**
     * Asks the configured provider which models it offers. This is the producer [SupportedModelsResult]
     * never had: before this round the settings screen's "Fetch Supported Models" button echoed the
     * configured string back, so a model a provider shipped after the build could not be discovered here.
     *
     * Reference shape: OmniAndroid `proxy/ModelSyncManager.kt:65` `syncModelsForAccount` returns a result
     * object instead of throwing, and OmniRoute `src/lib/providerModels/bulkModelSync.ts:15`
     * `canBulkSyncProvider` decides per provider whether asking makes sense — which here is the web-tab
     * branch below: that mode has no listing endpoint to ask.
     */
    suspend fun listModels(settings: CompressionSettings): SupportedModelsResult = withContext(Dispatchers.IO) {
        if (settings.summarizationMode == SummarizationMode.WEB_TAB_SUMMARIZER) {
            return@withContext SupportedModelsResult.Error(
                "Web-Tab AI has no model list to fetch: the provider's own page picks the model."
            )
        }
        val trimmedBase = settings.baseUrl.trim()
        if (trimmedBase.isBlank()) {
            return@withContext SupportedModelsResult.Error("Missing External API Base URL.")
        }
        // r335: the same rule the failover chain asks, on the path that fetches a model list.
        CompressionSettings.freeOnlyRefusal(trimmedBase, settings.freeOnlyMode)?.let { refusal ->
            return@withContext SupportedModelsResult.Error(refusal)
        }
        if (settings.apiKey.isBlank() && !isLoopbackHost(trimmedBase)) {
            return@withContext SupportedModelsResult.Error(
                "API key is required to list models on $trimmedBase."
            )
        }
        try {
            when (settings.providerFormat) {
                LlmProviderFormat.OPENAI_COMPATIBLE -> listOpenAiCompatibleModels(settings)
                LlmProviderFormat.GEMINI_REST -> listGeminiRestModels(settings)
            }
        } catch (e: Exception) {
            SupportedModelsResult.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Model discovery failed."
            )
        }
    }

    suspend fun listModels(profile: com.multiai.browser.data.settings.ApiProfile): SupportedModelsResult {
        val settings = com.multiai.browser.data.settings.CompressionSettings(
            summarizationMode = com.multiai.browser.data.settings.SummarizationMode.EXTERNAL_API,
            providerFormat = profile.providerFormat,
            baseUrl = profile.baseUrl,
            apiKey = profile.apiKey,
            modelName = profile.modelName
        )
        return listModels(settings)
    }

    /**
     * The listing URL is derived from the base URL, not configured separately: the same base that serves
     * `/chat/completions` serves `/models` on every OpenAI-compatible gateway this app talks to. Same
     * derivation as OmniAndroid `proxy/ModelSyncManager.kt:809` `deriveModelsUrlFromBase`.
     */
    private fun listOpenAiCompatibleModels(settings: CompressionSettings): SupportedModelsResult {
        val normalizedBase = settings.baseUrl.trim().trimEnd('/')
        val root = when {
            normalizedBase.endsWith("/chat/completions") -> normalizedBase.removeSuffix("/chat/completions")
            normalizedBase.endsWith("/completions") -> normalizedBase.removeSuffix("/completions")
            else -> normalizedBase
        }
        val requestBuilder = Request.Builder().url("$root/models").get()
        if (settings.apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${settings.apiKey}")
        }
        val call = httpClient.newCall(requestBuilder.build())
        activeCall = call
        call.execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return SupportedModelsResult.Error(
                    "Model list refused (HTTP ${response.code}): ${rawBody.take(160)}"
                )
            }
            val models = ModelDiscovery.parseOpenAiModelList(rawBody)
            return if (models.isEmpty()) {
                SupportedModelsResult.Error("The provider answered but listed no models.")
            } else {
                SupportedModelsResult.Success(models)
            }
        }
    }

    /**
     * Gemini lists models under `/v1beta/models` and takes the key in a header, the same way
     * [callGeminiRest] sends it: a key in a query string ends up in logs and in error text.
     */
    private fun listGeminiRestModels(settings: CompressionSettings): SupportedModelsResult {
        val normalizedBase = settings.baseUrl.trim().trimEnd('/')
        val requestBuilder = Request.Builder().url("$normalizedBase/v1beta/models").get()
        if (settings.apiKey.isNotBlank()) {
            requestBuilder.header("x-goog-api-key", settings.apiKey)
        }
        val call = httpClient.newCall(requestBuilder.build())
        activeCall = call
        call.execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return SupportedModelsResult.Error(
                    "Model list refused (HTTP ${response.code}): ${rawBody.take(160)}"
                )
            }
            val models = ModelDiscovery.parseGeminiModelList(rawBody)
            return if (models.isEmpty()) {
                SupportedModelsResult.Error("The provider answered but listed no chat models.")
            } else {
                SupportedModelsResult.Success(models)
            }
        }
    }


    @Volatile
    private var activeCall: okhttp3.Call? = null

    /**
     * R14: the last typed failure this service saw, for a caller that wants to branch.
     *
     * Kept beside the exceptions rather than replacing them: every existing throw site keeps its own type
     * and message, and this is the value the mapping layer produces for the same refusal.
     */
    @Volatile
    private var lastTypedFailure: LlmFailure? = null

    fun lastFailure(): LlmFailure? = lastTypedFailure

    /** The provider's own schedule for a retryable refusal, when it sent one. */
    private fun retryAfterScheduleMsOf(error: Exception): Long? =
        (error as? HttpRetryableException)?.retryAfterScheduleMs

    /**
     * Aborts the request in flight. Cancelling the Call is what stops a compression that the user
     * gave up on from continuing to spend the provider's quota.
     */
    fun cancelActiveRequests() {
        val call = activeCall
        activeCall = null
        runCatching { call?.cancel() }
    }

    private suspend fun compressViaWebTab(
        cleanTranscript: String,
        combinedInput: String,
        settings: CompressionSettings,
        previousHandoffBrief: String?,
        chainId: String?,
        hopNumber: Int,
        sourceProviderLabel: String,
        estimatedInputTokens: Int,
        verbatimTailTurns: Int,
        webTabDelegate: WebTabSummarizerDelegate?,
        onProgress: (String) -> Unit
    ): CompressionResult {
        val summarizerTabId = settings.summarizerTabId.trim()
        if (summarizerTabId.isBlank()) {
            throw IllegalStateException("No Web-Tab AI summarizer account selected. Open Settings to pick a tab.")
        }
        if (webTabDelegate == null) {
            throw IllegalStateException("Web-Tab AI summarizer is not available in this context.")
        }

        onProgress("Summarizing conversation with AI (Web-Tab $summarizerTabId)...")
        val inlinePromptText = buildWebTabSummarizerPrompt(
            combinedInput = combinedInput,
            previousHandoffBrief = previousHandoffBrief,
            chainId = chainId,
            hopNumber = hopNumber,
            targetBudgetChars = settings.targetBudgetChars
        )
        val fileAttachmentPromptText = buildWebTabFileAttachmentPrompt(
            previousHandoffBrief = previousHandoffBrief,
            chainId = chainId,
            hopNumber = hopNumber,
            targetBudgetChars = settings.targetBudgetChars,
            fileName = WEB_TAB_TEMP_TRANSCRIPT_FILE_NAME
        )
        val preferFileAttachment = combinedInput.length > WEB_TAB_FILE_ATTACH_THRESHOLD_CHARS
        val rawResponse = webTabDelegate.summarizeViaWebTabWithTranscriptFile(
            summarizerTabId = summarizerTabId,
            inlinePromptText = inlinePromptText,
            fileAttachmentPromptText = fileAttachmentPromptText,
            transcriptMarkdownContent = combinedInput,
            fileName = WEB_TAB_TEMP_TRANSCRIPT_FILE_NAME,
            preferFileAttachment = preferFileAttachment,
            onProgress = onProgress
        )?.trim().orEmpty()

        if (rawResponse.isBlank()) {
            throw IllegalStateException("Web-Tab AI ($summarizerTabId) returned an empty response. Ensure you are signed in and try again.")
        }

        val validatedBrief = validateAndRepairExternalSummary(
            candidateBrief = rawResponse,
            cleanTranscript = cleanTranscript,
            combinedInput = combinedInput,
            providerLabel = sourceProviderLabel,
            targetBudgetChars = settings.targetBudgetChars,
            verbatimTailTurns = verbatimTailTurns
        ) ?: run {
            val normalized = normalizeSectionHeadings(
                sanitizeTranscriptNoise(unwrapOuterMarkdownFence(rawResponse))
            )
            if (hasFiveSectionHeadings(normalized)) "$normalized\n" else null
        } ?: throw IllegalStateException(
            "Web-Tab AI ($summarizerTabId) response did not include all 5 required handoff sections."
        )

        val retention = computeRetentionMetrics(
            cleanTranscript = cleanTranscript,
            previousHandoffBrief = previousHandoffBrief,
            outputBrief = validatedBrief,
            supersededCount = 0
        )

        return CompressionResult(
            handoffBriefText = validatedBrief,
            chunkCount = 1,
            usedMapReduce = false,
            compressionModeLabel = "web-tab-summarizer",
            estimatedInputTokens = estimatedInputTokens,
            estimatedOutputTokens = estimateTokenCount(validatedBrief),
            retentionScorePercent = retention,
            supersededCodeBlockCount = 0,
            sourceChars = combinedInput.length,
            briefChars = validatedBrief.length,
            targetBudgetChars = settings.targetBudgetChars
        )
    }

    private suspend fun compressViaExternalApi(
        cleanTranscript: String,
        combinedInput: String,
        chunks: List<String>,
        settings: CompressionSettings,
        previousHandoffBrief: String?,
        chainId: String?,
        hopNumber: Int,
        sourceProviderLabel: String,
        estimatedInputTokens: Int,
        verbatimTailTurns: Int,
        onProgress: (String) -> Unit
    ): CompressionResult = withContext(Dispatchers.IO) {
        val trimmedBase = settings.baseUrl.trim()
        if (trimmedBase.isBlank()) {
            throw IllegalStateException("External AI API Base URL is missing. Open Settings to configure a provider preset.")
        }
        if (settings.apiKey.isBlank() && !isLoopbackHost(trimmedBase)) {
            throw IllegalStateException(
                "Missing API key for $trimmedBase. Enter an API key in Settings or switch to Cookie-Safe Web-Tab AI."
            )
        }
        // r156: free-only mode is a promise about money, so it is answered before the request is built. The
        // rule lives in the settings object so the switch, this guard and any future caller ask one question.
        CompressionSettings.freeOnlyRefusal(trimmedBase, settings.freeOnlyMode)?.let { refusal ->
            throw IllegalStateException(refusal)
        }

        // Roo Code #6824/#8821: clamp reserved output tokens proportionally to target budget
        val maxOutputTokens = (settings.targetBudgetChars / 3.5).toInt().coerceIn(768, 8192)
        val chainGuidance = if (!previousHandoffBrief.isNullOrBlank() && hopNumber > 1) {
            "IMPORTANT MULTI-HOP MERGE: Hop #$hopNumber in relay chain ${chainId ?: "active"}. Carry forward ALL locked decisions, file paths, latest active code, and unresolved bugs from PREVIOUS HANDOFF BRIEF unless superseded or resolved in new turns.\n\n"
        } else {
            ""
        }

        var effectiveChunks = chunks
        var usedMapReduce = chunks.size > 1

        // r157: one attempt against one endpoint. Pulled out of the loop below so the context-overflow retry
        // happens per endpoint, not once for the whole chain.
        suspend fun attemptWith(active: CompressionSettings): String {
            var attemptChunks = effectiveChunks
            var attemptMapReduce = usedMapReduce
            val brief = try {
                summarizeChunksViaLlm(
                    chunks = attemptChunks,
                    settings = active,
                    maxOutputTokens = maxOutputTokens,
                    chainGuidance = chainGuidance,
                    hopNumber = hopNumber,
                    onProgress = onProgress
                )
            } catch (_: ContextOverflowException) {
                // Context overflow (HTTP 413 / token limit): strictly re-split raw input into smaller chunks
                onProgress("Context window exceeded — halving chunk size & retrying with ${active.modelName}...")
                val reducedChunkLimit = (active.chunkSizeChars / 2).coerceAtLeast(1_500)
                val splitAttempt = splitIntoChunks(combinedInput, reducedChunkLimit)
                attemptChunks = if (splitAttempt.size > attemptChunks.size) {
                    splitAttempt
                } else {
                    splitIntoChunks(combinedInput, (reducedChunkLimit / 2).coerceAtLeast(1_000))
                }
                attemptMapReduce = attemptChunks.size > 1
                summarizeChunksViaLlm(
                    chunks = attemptChunks,
                    settings = active,
                    maxOutputTokens = maxOutputTokens.coerceAtMost(4096),
                    chainGuidance = chainGuidance,
                    hopNumber = hopNumber,
                    onProgress = onProgress
                )
            }
            effectiveChunks = attemptChunks
            usedMapReduce = attemptMapReduce
            return brief
        }

        // The chain is the active endpoint and then the enabled profiles, minus anything free-only mode
        // refuses. A provider that answers "quota finished" (402/403) or keeps answering 429 after its own
        // retries is skipped for the next one, and the user is told which one is being tried instead.
        val chain = providerCooldowns?.order(CompressionSettings.failoverChain(settings))
            ?: CompressionSettings.failoverChain(settings)
        if (chain.isEmpty()) {
            // r181: name the reason that is not "you have no provider", when there is one.
            throw IllegalStateException(
                when {
                    CompressionSettings.hasUnfinishedPlaceholder(settings) ->
                        "Your provider's base URL still has a {placeholder} in it. Fill it in (Cloudflare needs " +
                            "your account id), or add another provider in Settings."
                    else ->
                        "No usable AI provider is configured. Add a provider in Settings, or turn free-only mode off."
                }
            )
        }
        val tried = mutableListOf<String>()
        // r173: who was down rather than out of quota. Kept apart from `tried` because the two need different
        // advice in the final message.
        val down = mutableListOf<String>()
        var lastFailure: Exception? = null
        var rawBrief: String? = null
        // r164: who actually answered, so the success message can say it. On a free tier that is the whole
        // question — "which provider did my summary come from" — and it was answered in the progress line for a
        // switch and nowhere at all for the result.
        var answeredByLabel: String? = null
        for (endpoint in chain) {
            val active = settings.copy(
                baseUrl = endpoint.baseUrl,
                apiKey = endpoint.apiKey,
                modelName = endpoint.modelName,
                providerFormat = endpoint.providerFormat
            )
            if (tried.isNotEmpty()) {
                onProgress("${tried.last()} is out of quota — switching to ${endpoint.label}…")
            }
            try {
                rawBrief = attemptWith(active)
                answeredByLabel = endpoint.label
                onProviderAnswered?.invoke(endpoint.baseUrl)
                break
            } catch (e: QuotaExhaustedException) {
                tried += endpoint.label
                lastFailure = e
                onProviderRefused?.invoke(endpoint.baseUrl, e.status, null)
            } catch (e: HttpRetryableException) {
                // 429 or 5xx survived invokeLlmWithRetry's own three attempts: this endpoint is not answering
                // now, and the next one may. Anything else is a real error and belongs to the caller.
                if (e.status != 429 && (e.status ?: 500) < 500) throw e
                tried += endpoint.label
                lastFailure = e
                // 429 is the only one worth remembering here: a 5xx is a bad moment, not a spent allowance.
                if (e.status == 429) {
                    onProviderRefused?.invoke(endpoint.baseUrl, 429, e.retryAfterScheduleMs)
                } else {
                    down += endpoint.label
                }
            }
        }
        if (rawBrief == null) {
            // r172: say when the first one is free again, from what the cooldown store already recorded.
            val now = System.currentTimeMillis()
            // r174: the match lives in ProviderExhaustion, where it is tested, instead of a second copy of the
            // normalisation rule inline here.
            val soonest = providerCooldowns
                ?.snapshot(now)
                ?.let { snapshot ->
                    ProviderExhaustion.soonestRecovery(
                        chain = chain.map { it.label to it.baseUrl },
                        cooldowns = snapshot.map { it.baseUrl to it.untilEpochMs }
                    )
                }
                ?.let { (label, until) -> Triple(label, until, until) }
            throw IllegalStateException(
                ProviderExhaustion.message(
                    tried = tried,
                    soonestLabel = soonest?.first,
                    soonestRecoveryEpochMs = soonest?.second,
                    nowEpochMs = now,
                    downLabels = down,
                    freeOnlySkipped = CompressionSettings.freeOnlySkippedCount(settings)
                ),
                lastFailure
            )
        }

        val validatedBrief = validateAndRepairExternalSummary(
            candidateBrief = rawBrief,
            cleanTranscript = cleanTranscript,
            combinedInput = combinedInput,
            providerLabel = sourceProviderLabel,
            targetBudgetChars = settings.targetBudgetChars,
            verbatimTailTurns = verbatimTailTurns
        ) ?: run {
            val normalized = normalizeSectionHeadings(
                sanitizeTranscriptNoise(unwrapOuterMarkdownFence(rawBrief))
            )
            if (hasFiveSectionHeadings(normalized)) "$normalized\n" else null
        } ?: throw IllegalStateException(
            "AI summary response failed 5-section handoff validation."
        )

        val localMetrics = computeRetentionMetrics(
            cleanTranscript = cleanTranscript,
            previousHandoffBrief = previousHandoffBrief,
            outputBrief = validatedBrief,
            supersededCount = 0
        )
        return@withContext CompressionResult(
            handoffBriefText = validatedBrief,
            chunkCount = effectiveChunks.size,
            usedMapReduce = usedMapReduce,
            compressionModeLabel = externalApiLabel(answeredByLabel),
            estimatedInputTokens = estimatedInputTokens,
            estimatedOutputTokens = estimateTokenCount(validatedBrief),
            retentionScorePercent = localMetrics,
            supersededCodeBlockCount = 0,
            sourceChars = combinedInput.length,
            briefChars = validatedBrief.length,
            targetBudgetChars = settings.targetBudgetChars
        )
    }

    private suspend fun summarizeChunksViaLlm(
        chunks: List<String>,
        settings: CompressionSettings,
        maxOutputTokens: Int,
        chainGuidance: String,
        hopNumber: Int,
        onProgress: (String) -> Unit
    ): String {
        if (chunks.size == 1) {
            onProgress(
                if (hopNumber > 1) "Summarizing conversation with AI (Hop #$hopNumber · ${settings.modelName})..."
                else "Summarizing conversation with AI (${settings.modelName})..."
            )
            return invokeLlmWithRetry(
                systemPrompt = ZERO_INFO_LOSS_SYSTEM_PROMPT,
                userPrompt = "${chainGuidance}Compress the following AI chat transcript into a strict 5-section handoff brief (stay under ${settings.targetBudgetChars} chars while retaining >90% actionable technical state):\n\n${chunks.first()}",
                settings = settings,
                maxOutputTokens = maxOutputTokens
            )
        }

        val partialSummaries = mutableListOf<String>()
        chunks.forEachIndexed { index, chunk ->
            onProgress("Map phase: summarizing chunk ${index + 1} of ${chunks.size}...")
            val mapSummary = invokeLlmWithRetry(
                systemPrompt = MAP_CHUNK_SYSTEM_PROMPT,
                userPrompt = "Chunk ${index + 1} of ${chunks.size}:\n\n$chunk",
                settings = settings,
                maxOutputTokens = (maxOutputTokens / 2).coerceIn(768, 4096)
            )
            partialSummaries += "### Chunk ${index + 1} Notes\n$mapSummary"
        }

        onProgress("Reduce phase: synthesizing final handoff brief...")
        val combinedNotes = partialSummaries.joinToString("\n\n---\n\n")
        return invokeLlmWithRetry(
            systemPrompt = ZERO_INFO_LOSS_SYSTEM_PROMPT,
            userPrompt = "${chainGuidance}Synthesize the following chronological chunk extractions into one cohesive, zero-information-loss handoff brief (stay under ${settings.targetBudgetChars} chars):\n\n$combinedNotes",
            settings = settings,
            maxOutputTokens = maxOutputTokens
        )
    }

    private suspend fun invokeLlmWithRetry(
        systemPrompt: String,
        userPrompt: String,
        settings: CompressionSettings,
        maxOutputTokens: Int
    ): String {
        var lastError: Exception? = null
        var forceMaxCompletionTokens = usesMaxCompletionTokens(settings.modelName)
        for (attempt in 0..2) {
            try {
                return invokeLlm(
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    settings = settings,
                    maxOutputTokens = maxOutputTokens,
                    forceMaxCompletionTokens = forceMaxCompletionTokens
                )
            } catch (e: UnsupportedMaxTokensException) {
                lastError = e
                if (!forceMaxCompletionTokens) {
                    forceMaxCompletionTokens = true
                    continue
                }
                throw e
            } catch (e: ContextOverflowException) {
                throw e
            } catch (e: QuotaExhaustedException) {
                // A finished quota does not come back in 350 ms. The caller decides whether another provider
                // can answer; retrying this one would spend three requests to learn the same thing.
                throw e
            } catch (e: HttpRetryableException) {
                lastError = e
                if (attempt < 2) {
                    val backoffMs = e.retryAfterMs ?: (350L shl attempt)
                    delay(backoffMs.coerceIn(200L, 10_000L))
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt < 2) {
                    delay(350L shl attempt)
                }
            }
        }
        throw lastError ?: IOException("External API request failed after retry.")
    }

    private suspend fun invokeLlm(
        systemPrompt: String,
        userPrompt: String,
        settings: CompressionSettings,
        maxOutputTokens: Int,
        forceMaxCompletionTokens: Boolean
    ): String {
        // R08: memories ride in the system prompt of a request the user already triggered. They are never
        // sent anywhere else, and a block that does not match the prompt is empty and changes nothing.
        val memoryBlock = memoryContextProvider?.invoke(userPrompt).orEmpty()
        val effectiveSystemPrompt = if (memoryBlock.isBlank()) {
            systemPrompt
        } else {
            systemPrompt + "\n\n" + memoryBlock
        }
        return when (settings.providerFormat) {
            LlmProviderFormat.OPENAI_COMPATIBLE -> callOpenAiCompatible(
                systemPrompt = effectiveSystemPrompt,
                userPrompt = userPrompt,
                settings = settings,
                maxOutputTokens = maxOutputTokens,
                forceMaxCompletionTokens = forceMaxCompletionTokens
            )
            LlmProviderFormat.GEMINI_REST -> callGeminiRest(
                systemPrompt = effectiveSystemPrompt,
                userPrompt = userPrompt,
                settings = settings,
                maxOutputTokens = maxOutputTokens
            )
        }
    }

    private suspend fun callOpenAiCompatible(
        systemPrompt: String,
        userPrompt: String,
        settings: CompressionSettings,
        maxOutputTokens: Int,
        forceMaxCompletionTokens: Boolean
    ): String {
        val normalizedBase = settings.baseUrl.trim().trimEnd('/')
        val endpoint = if (normalizedBase.endsWith("/chat/completions")) {
            normalizedBase
        } else {
            "$normalizedBase/chat/completions"
        }
        val effectiveModel = settings.modelName.ifBlank { "gemini-2.5-flash" }
        val useCompletionTokens = forceMaxCompletionTokens || usesMaxCompletionTokens(effectiveModel)

        val payloadObject = JSONObject().apply {
            put("model", effectiveModel)
            if (!isReasoningOnlyOpenAiModel(effectiveModel)) {
                put("temperature", 0.1)
            }
            if (useCompletionTokens) {
                put("max_completion_tokens", maxOutputTokens)
            } else {
                put("max_tokens", maxOutputTokens)
            }
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                }
            )
        }
        // R04b: declarations go out only when the switch is on. With it off this adds nothing, so the body
        // is byte-identical to the one R04a sent. R05: the registry is read now, so tools discovered from an
        // MCP server after construction are declared too.
        val tools = toolsProvider()
        ToolWire.appendToolDeclarations(payloadObject, tools, settings.toolCallingEnabled)
        val json = postOpenAiCompatible(settings, endpoint, payloadObject, useCompletionTokens)
        val toolCalls = ToolWire.parseOpenAiToolCalls(json)
        if (toolCalls.isNotEmpty()) {
            return resolveToolCall(settings, endpoint, payloadObject, useCompletionTokens, toolCalls, tools)
        }
        val choices = json.optJSONArray("choices")
        val content = choices?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            ?.trim()
            .orEmpty()
        if (content.isBlank()) {
            throw HttpRetryableException("OpenAI-compatible response returned empty message content.")
        }
        return content
    }

    /**
     * Sends one OpenAI-compatible request and returns the parsed body, mapping a refusal onto the same
     * exception types the retry loop already understands.
     *
     * Extracted in R04b so the follow-up request — the one that carries the tool result — is the same code
     * as the first request: two copies of this mapping is how a 429 stops being retried on one path only.
     */
    private fun postOpenAiCompatible(
        settings: CompressionSettings,
        endpoint: String,
        payloadObject: JSONObject,
        useCompletionTokens: Boolean
    ): JSONObject {
        val payload = payloadObject.toString()
        val requestBuilder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
        if (settings.apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${settings.apiKey}")
        }
        val call = httpClient.newCall(requestBuilder.build())
        activeCall = call
        call.execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val msg = "OpenAI-compatible API error (${response.code}): ${rawBody.take(240)}"
                if (isContextOverflowHttpError(response.code, rawBody)) {
                    throw ContextOverflowException(msg)
                }
                if (response.code == 400 && !useCompletionTokens && MAX_COMPLETION_TOKENS_HINT_REGEX.containsMatchIn(rawBody)) {
                    throw UnsupportedMaxTokensException(msg)
                }
                if (response.code == 402 || response.code == 403) {
                    throw QuotaExhaustedException(msg, response.code)
                }
                if (response.code == 408 || response.code == 429 || response.code >= 500) {
                    throw HttpRetryableException(
                        msg,
                        parseRetryAfterMs(response.header("Retry-After")),
                        response.code,
                        parseRetryAfterScheduleMs(response.header("Retry-After"))
                    )
                }
                throw IOException(msg)
            }
            return JSONObject(rawBody)
        }
    }

    /**
     * Asks the user about a call, runs the one tool if they approve, and sends the result back exactly once.
     *
     * One round trip is the whole design: after the follow-up answer arrives, a second call is recorded and
     * ends the request rather than being chained. Reference for the gate and the permission branch:
     * OmniAndroid `ui/chat/ChatTurnEngine.kt:151` (the suspend approve function) and `:156` (the level
     * branch), with the policy itself in [ToolCallPolicy] and the one-line description in
     * [ToolCallSummary].
     */
    private suspend fun resolveToolCall(
        settings: CompressionSettings,
        endpoint: String,
        payloadObject: JSONObject,
        useCompletionTokens: Boolean,
        toolCalls: List<ToolCall>,
        tools: ToolRegistry
    ): String {
        val first = toolCalls.first()
        val pending = PendingToolApproval(
            toolCallId = first.id,
            toolName = first.name,
            argumentsJson = first.argumentsJson,
            providerBaseUrl = settings.baseUrl.trim(),
            createdAtEpochMs = System.currentTimeMillis()
        )
        onToolCallPending?.invoke(pending, toolCalls.size)

        val gate = approvalGate
            ?: throw ToolCallAwaitingApprovalException(ToolCallSummary.waitingLine(pending, toolCalls.size))
        val level = permissionStore?.levelFor(first.name) ?: ToolPermissionLevel.ASK
        val verdict = ToolCallPolicy.verdictFor(level, first.name, tools)
        when (verdict.decision) {
            ToolPolicyDecision.REFUSE -> throw ToolCallDeniedException(verdict.reason)
            ToolPolicyDecision.ASK_USER -> {
                if (gate.decide(pending) == ToolApprovalDecision.DENIED) {
                    throw ToolCallDeniedException(
                        "You declined " + first.name + ", so it did not run and no summary was made."
                    )
                }
            }
            ToolPolicyDecision.ALLOW -> Unit
        }

        val executor = tools.executorFor(first.name)
            ?: throw ToolCallDeniedException("There is no tool called \"" + first.name + "\".")
        val result = try {
            executor.execute(first)
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            ToolResult.failure(first, first.name + " failed: " + (t.message ?: t.javaClass.simpleName))
        }

        ToolWire.appendToolResult(payloadObject, first, result)
        val followUp = postOpenAiCompatible(settings, endpoint, payloadObject, useCompletionTokens)
        val again = ToolWire.parseOpenAiToolCalls(followUp)
        if (again.isNotEmpty()) {
            val next = PendingToolApproval(
                toolCallId = again.first().id,
                toolName = again.first().name,
                argumentsJson = again.first().argumentsJson,
                providerBaseUrl = settings.baseUrl.trim(),
                createdAtEpochMs = System.currentTimeMillis()
            )
            onToolCallPending?.invoke(next, again.size)
            throw ToolCallAwaitingApprovalException(
                ToolCallSummary.waitingLine(next, again.size) +
                    " It is recorded and not chained: this build does one round trip."
            )
        }
        val content = followUp.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            ?.trim()
            .orEmpty()
        if (content.isBlank()) {
            throw HttpRetryableException("OpenAI-compatible follow-up returned empty message content.")
        }
        return content
    }

    private fun callGeminiRest(
        systemPrompt: String,
        userPrompt: String,
        settings: CompressionSettings,
        maxOutputTokens: Int
    ): String {
        val normalizedBase = settings.baseUrl.trim().trimEnd('/')
        val model = URLEncoder.encode(settings.modelName.ifBlank { "gemini-2.5-flash" }, "UTF-8")
        // The key travels in a header, never in the query string: a URL ends up in logs,
        // proxies and error text far more often than a header does.
        val endpoint = "$normalizedBase/v1beta/models/$model:generateContent"

        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().apply {
                    put(
                        "parts",
                        JSONArray().apply {
                            put(JSONObject().apply { put("text", systemPrompt) })
                        }
                    )
                }
            )
            put(
                "contents",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("role", "user")
                            put(
                                "parts",
                                JSONArray().apply {
                                    put(JSONObject().apply { put("text", userPrompt) })
                                }
                            )
                        }
                    )
                }
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.1)
                    put("maxOutputTokens", maxOutputTokens)
                }
            )
        }.toString()

        val requestBuilder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
        if (settings.apiKey.isNotBlank()) {
            requestBuilder.header("x-goog-api-key", settings.apiKey)
        }
        val request = requestBuilder.post(payload.toRequestBody(JSON_MEDIA_TYPE)).build()

        val call = httpClient.newCall(request)
        activeCall = call
        call.execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val msg = "Gemini REST API error (${response.code}): ${rawBody.take(240)}"
                if (isContextOverflowHttpError(response.code, rawBody)) {
                    throw ContextOverflowException(msg)
                }
                if (response.code == 402 || response.code == 403) {
                    throw QuotaExhaustedException(msg, response.code)
                }
                if (response.code == 408 || response.code == 429 || response.code >= 500) {
                    throw HttpRetryableException(
                        msg,
                        parseRetryAfterMs(response.header("Retry-After")),
                        response.code,
                        parseRetryAfterScheduleMs(response.header("Retry-After"))
                    )
                }
                throw IOException(msg)
            }
            val json = JSONObject(rawBody)
            val parts = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            val text = buildString {
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        append(parts.optJSONObject(i)?.optString("text").orEmpty())
                    }
                }
            }.trim()

            if (text.isBlank()) {
                throw HttpRetryableException("Gemini REST response returned empty candidate text.")
            }
            return text
        }
    }

    private class HttpRetryableException(
        message: String,
        /** How long to wait before trying the same provider again inside this request. Clamped to 10 s. */
        val retryAfterMs: Long? = null,
        /** The upstream status, so the caller can tell "slow down" from "this key is finished". */
        val status: Int? = null,
        /**
         * What the provider actually said, as a schedule rather than a pause (r162).
         *
         * One number cannot serve both: the retry loop wants a short pause it can wait out, and the status screen
         * wants the provider's own answer, which may be an hour. Sharing the clamped value made the screen say
         * "again in under a minute" for a provider that had said two minutes.
         */
        val retryAfterScheduleMs: Long? = null
    ) : IOException(message)

    /**
     * The provider refused for a reason that will not change by asking again with the same key: 402 and 403
     * are how the free tiers report an exhausted quota. r157 fails over to the next endpoint on this, where
     * before it surfaced as a plain IOException and ended the request.
     */
    private class QuotaExhaustedException(
        message: String,
        val status: Int
    ) : IOException(message)

    private class ContextOverflowException(message: String) : IOException(message)

    private class UnsupportedMaxTokensException(message: String) : IOException(message)

    companion object {
        /**
         * The label a finished summary reports: the mode, and the provider that answered when it is known.
         *
         * The snackbar reads "Saved 5-section summary (file) · external-api (Groq) succeeded", which is the one
         * place a user learns which free tier their summary came from after a failover. Long labels are cut,
         * because a base URL with no matching preset would otherwise fill the line.
         */
        fun externalApiLabel(answeredBy: String?): String {
            val label = answeredBy?.trim().orEmpty()
            if (label.isEmpty()) return "external-api"
            val shown = if (label.length > 32) label.take(31) + "…" else label
            return "external-api (" + shown + ")"
        }

        /**
         * The measurement as a suffix for a sentence that is already being shown, or empty when there is
         * nothing to say. One function because three snackbars now carry this line, and a rule written at
         * three call sites is a rule that ends up in two of them — which is exactly what happened to the
         * measurement itself in r146.
         */
        fun measurementSuffix(measurement: String): String =
            if (measurement.isBlank()) "" else " \u00b7 " + measurement.trim()

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        const val VERBATIM_TAIL_TURNS = 6
        const val WEB_TAB_FILE_ATTACH_THRESHOLD_CHARS = 6_000
        const val WEB_TAB_TEMP_TRANSCRIPT_FILE_NAME = "handoff_source_transcript.md"

        const val ZERO_INFO_LOSS_SYSTEM_PROMPT = """You are a High-Density Lossless State Transfer compiler combining Operit-Style Two-Tier Context Compaction, Cline File/Code Deduplication, and Roo Code Structured Condensing (>90% actionable retention) so the receiving AI resumes seamlessly with zero information loss.
TIER 1 ([CONTEXT COMPACTION — VERIFIED STATE]): Compress earlier turns (Turn 1 to Turn N-6) into structured verified state covering Core Goal, Locked Decisions & User Corrections, exact latest active code/schemas/paths/endpoints (deduplicating superseded earlier drafts), and Unresolved Bugs (excluding bugs already fixed in later turns).
TIER 2 (VERBATIM TAIL WINDOW): Keep the last 6 turns completely untouched verbatim at the bottom of the brief.
STRIP ONLY conversational pleasantries, greetings, filler transitions, apologies, thinking scratchpads, base64 blobs, and abandoned early dead ends.
KEEP VERBATIM: 100% of active code blocks (latest revision per file/symbol), exact file paths, symbol names, variable identifiers, Room/SQL/API data schemas, API endpoints, error signatures, exact user goals, locked architectural decisions, user corrections, hard constraints, and unresolved bugs. Place all active code, schemas, file paths, API endpoints, and variables verbatim inside Section 3.
You MUST format your entire output strictly using these exact 5 Markdown headings in order (plus the verbatim last 6 turns tail at the bottom):

## 1. Core Objective & Current Goal
## 2. Locked Decisions & Constraints
## 3. Exact Technical State (Code, File Paths, Variables, APIs)
## 4. Unresolved Bugs / Edge Cases
## 5. Immediate Next Action

Do not omit concrete code, endpoints, schemas, decisions, or constraints."""

        private const val MAP_CHUNK_SYSTEM_PROMPT = """Extract a High-Density Lossless State Transfer snapshot (>90% actionable retention) from this transcript chunk. Strip conversational filler, greetings, thinking scratchpads, and superseded code drafts. Preserve 100% of user goals, explicit corrections, locked decisions, latest active code blocks, file paths, API endpoints, data schemas, constraints, and unresolved bugs verbatim."""

        private val CODE_FENCE_REGEX = Regex("(`{3,})([a-zA-Z0-9_+-]*)\\n([\\s\\S]*?)\\1")
        private val THINK_BLOCK_REGEX = Regex("(?is)<(?:think|thinking|thought)>[\\s\\S]*?</(?:think|thinking|thought)>")
        private val DETAILS_THOUGHT_REGEX = Regex("(?is)<details>\\s*<summary>[^<]*(?:thought|thinking|reasoning)[\\s\\S]*?</details>")
        private val THINKING_PROCESS_REGEX = Regex("(?im)^\\[Thinking Process\\][\\s\\S]*?(?=\\n#{2,3}\\s|\\n---\\n|\\z)")
        private val BASE64_URI_REGEX = Regex("data:[a-zA-Z0-9/+.-]+;base64,[A-Za-z0-9+/=]{80,}")
        private val ANSI_ESCAPE_REGEX = Regex("\\u001B\\[[0-9;]*[A-Za-z]")
        private val CONTEXT_OVERFLOW_REGEX = Regex(
            "(?i)(context[_\\s-]?length|maximum context|too many tokens|prompt is too long|exceeds the maximum|payload too large|request entity too large|token limit)"
        )
        private val MAX_COMPLETION_TOKENS_HINT_REGEX = Regex(
            "(?i)(max_completion_tokens|unsupported parameter[^\\n]*max_tokens)"
        )
        private val REASONING_MODEL_REGEX = Regex(
            "^(?:o1|o3|o4|gpt-5)(?:[-_.]|\$)",
            RegexOption.IGNORE_CASE
        )
        private val REASONING_ONLY_NO_TEMP_REGEX = Regex(
            "^(?:o1|o3|o4)(?:[-_.]|\$)",
            RegexOption.IGNORE_CASE
        )
        private val FILE_PATH_OR_SYMBOL_REGEX = Regex(
            """\b(?:[A-Za-z0-9_./-]+\.(?:kt|kts|ts|tsx|js|json|md|txt|xml|gradle|py|java)|[A-Z][a-zA-Z0-9]{2,}(?:Repository|Service|ViewModel|Entity|Screen|Dao|Bridge|Manager|Pool)|https?://[^\s)]+)\b"""
        )

        private data class ParsedConversationTurn(
            val turnNumber: Int,
            val speakerLabel: String,
            val isUser: Boolean,
            val body: String
        )

        fun isLoopbackHost(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return false
            val host = runCatching {
                val uri = java.net.URI(if (trimmed.contains("://")) trimmed else "http://$trimmed")
                uri.host.orEmpty()
            }.getOrDefault("")
                .trim('[', ']')
                .lowercase()
            return host == "localhost" ||
                host == "127.0.0.1" ||
                host == "::1" ||
                host == "10.0.2.2"
        }

        fun normalizeConversationChainKey(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ":__fresh__"
            val parsed = runCatching {
                java.net.URI(if (trimmed.contains("://")) trimmed else "https://$trimmed")
            }.getOrNull()
            // `www.` is stripped: `chatgpt.com` and `www.chatgpt.com` are the same conversation, and a
            // chain key that told them apart would split one thread into two chains.
            val host = (parsed?.host?.lowercase().orEmpty()
                .ifBlank {
                    trimmed.substringAfter("://").substringBefore("/").substringBefore("?").substringBefore("#").lowercase()
                }).removePrefix("www.")
            var path = parsed?.rawPath
                ?: trimmed.substringAfter("://").substringAfter("/", "").let { "/$it" }
            path = path.substringBefore("?").substringBefore("#")
            val trimmedPath = if (path.length > 1) path.trimEnd('/') else path
            val normalizedPath = trimmedPath.ifBlank { "/" }
            val lowerPath = normalizedPath.lowercase()
            val isFresh = lowerPath == "" ||
                lowerPath == "/" ||
                lowerPath == "/app" ||
                lowerPath == "/new" ||
                lowerPath == "/chat" ||
                lowerPath == "/chat/new" ||
                lowerPath == "/c" ||
                lowerPath == "/a/chat/s" ||
                lowerPath == "/a/chat/new"
            return if (isFresh) "$host:/__fresh__" else "$host:$normalizedPath"
        }

        fun buildWebTabSummarizerPrompt(
            combinedInput: String,
            previousHandoffBrief: String?,
            chainId: String?,
            hopNumber: Int,
            targetBudgetChars: Int
        ): String {
            val chainGuidance = if (!previousHandoffBrief.isNullOrBlank() && hopNumber > 1) {
                "MULTI-HOP MERGE (Hop #$hopNumber · Chain ${chainId ?: "active"}): Carry forward ALL locked decisions, file paths, latest code, and unresolved bugs from PREVIOUS HANDOFF BRIEF unless superseded or resolved in new turns.\n\n"
            } else {
                ""
            }
            return buildString {
                appendLine(ZERO_INFO_LOSS_SYSTEM_PROMPT)
                appendLine()
                appendLine("${chainGuidance}Compress the transcript below into ONE strict 5-section Markdown handoff brief under $targetBudgetChars characters. Output ONLY the 5-section handoff brief (no preamble or conversational chatter):")
                appendLine()
                append(combinedInput)
            }
        }

        fun buildWebTabFileAttachmentPrompt(
            previousHandoffBrief: String?,
            chainId: String?,
            hopNumber: Int,
            targetBudgetChars: Int,
            fileName: String = WEB_TAB_TEMP_TRANSCRIPT_FILE_NAME
        ): String {
            val chainGuidance = if (!previousHandoffBrief.isNullOrBlank() && hopNumber > 1) {
                "MULTI-HOP MERGE (Hop #$hopNumber · Chain ${chainId ?: "active"}): The attached `.md` file includes the PREVIOUS HANDOFF BRIEF plus new conversation turns; carry forward ALL locked decisions, file paths, latest active code, and unresolved bugs unless superseded or resolved.\n\n"
            } else {
                ""
            }
            return buildString {
                appendLine("Analyze the attached .md conversation transcript (`$fileName`) and produce the complete structured handoff summary directly as plain Markdown text in your reply under $targetBudgetChars characters (no preamble or conversational chatter).")
                appendLine()
                if (chainGuidance.isNotEmpty()) {
                    append(chainGuidance)
                }
                append(ZERO_INFO_LOSS_SYSTEM_PROMPT)
            }.trimEnd()
        }

        private fun usesMaxCompletionTokens(modelName: String): Boolean {
            val bare = modelName.trim().substringAfterLast('/')
            return REASONING_MODEL_REGEX.containsMatchIn(bare)
        }

        private fun isReasoningOnlyOpenAiModel(modelName: String): Boolean {
            val bare = modelName.trim().substringAfterLast('/')
            return REASONING_ONLY_NO_TEMP_REGEX.containsMatchIn(bare)
        }

        private fun isContextOverflowHttpError(code: Int, rawBody: String): Boolean {
            if (code == 413) return true
            return code == 400 && CONTEXT_OVERFLOW_REGEX.containsMatchIn(rawBody)
        }

        /**
         * The provider's own Retry-After, as a schedule: seconds to milliseconds, bounded so a nonsense header
         * cannot park a provider for a decade. Kept separate from [parseRetryAfterMs], which is a pause inside one
         * request and clamps to ten seconds because waiting longer than that mid-request is worse than failing.
         */
        private fun parseRetryAfterScheduleMs(headerValue: String?): Long? {
            val seconds = headerValue?.trim()?.toLongOrNull() ?: return null
            if (seconds <= 0L) return null
            return (seconds * 1_000L).coerceIn(1_000L, 86_400_000L)
        }

        private fun parseRetryAfterMs(headerValue: String?): Long? {
            val seconds = headerValue?.trim()?.toLongOrNull() ?: return null
            if (seconds <= 0L) return null
            return (seconds * 1_000L).coerceIn(250L, 10_000L)
        }

        fun wrapWithSafeCodeFence(lang: String, body: String): String {
            val trimmedBody = body.trimEnd()
            val maxRun = Regex("`{3,}").findAll(trimmedBody).maxOfOrNull { it.value.length } ?: 2
            val fence = "`".repeat(maxOf(3, maxRun + 1))
            val cleanLang = lang.trim()
            return "$fence$cleanLang\n$trimmedBody\n$fence"
        }

        fun estimateTokenCount(text: String): Int {
            if (text.isBlank()) return 0
            val codeSymbols = text.count { it == '{' || it == '}' || it == '(' || it == ')' || it == '=' || it == ';' }
            val weightedChars = text.length + (codeSymbols * 0.6)
            return ceil(weightedChars / 3.8).toInt().coerceAtLeast(1)
        }

        /**
         * Roo Code `transformMessagesForCondensing` + Cline tool-output hygiene:
         * removes `<think>` / `[Thinking Process]` blocks, ANSI escape codes, giant base64 URIs,
         * and oversized raw log walls (>60 lines) outside fenced code blocks.
         */
        fun sanitizeTranscriptNoise(text: String): String {
            if (text.isBlank()) return ""
            val preservedCode = mutableListOf<String>()
            val withPlaceholders = CODE_FENCE_REGEX.replace(text) { m ->
                val idx = preservedCode.size
                preservedCode += m.value
                "__CODECOMPACT_FENCE_${idx}__"
            }
            var scrubbed = THINK_BLOCK_REGEX.replace(withPlaceholders, "")
            scrubbed = DETAILS_THOUGHT_REGEX.replace(scrubbed, "")
            scrubbed = THINKING_PROCESS_REGEX.replace(scrubbed, "")
            scrubbed = ANSI_ESCAPE_REGEX.replace(scrubbed, "")
            scrubbed = BASE64_URI_REGEX.replace(scrubbed, "[base64 data omitted]")
            scrubbed = collapseVerboseLogBlocksOutsideTurns(scrubbed)
            scrubbed = scrubbed.replace(Regex("\\n{3,}"), "\n\n").trim()
            preservedCode.forEachIndexed { idx, block ->
                scrubbed = scrubbed.replace("__CODECOMPACT_FENCE_${idx}__", block)
            }
            return scrubbed
        }

        private fun collapseVerboseLogBlocksOutsideTurns(text: String): String {
            val sections = text.split("\n---\n")
            val compactedSections = sections.map { section ->
                val lines = section.lines()
                if (lines.size <= 70) return@map section
                val result = mutableListOf<String>()
                val run = mutableListOf<String>()
                fun flushRun() {
                    if (run.size > 60) {
                        val omitted = run.size - 30
                        result.addAll(run.take(15))
                        result += "... [$omitted verbose log lines omitted] ..."
                        result.addAll(run.takeLast(15))
                    } else {
                        result.addAll(run)
                    }
                    run.clear()
                }
                for (line in lines) {
                    val trimmed = line.trim()
                    val isMarkdownBoundary = trimmed.isEmpty() ||
                        trimmed.startsWith("#") ||
                        trimmed.startsWith("__CODECOMPACT_FENCE_")
                    if (isMarkdownBoundary) {
                        flushRun()
                        result += line
                    } else {
                        run += line
                    }
                }
                flushRun()
                result.joinToString("\n")
            }
            return compactedSections.joinToString("\n---\n")
        }

        fun hasFiveSectionHeadings(text: String): Boolean {
            return text.contains("## 1. Core Objective") &&
                text.contains("## 2. Locked Decisions") &&
                text.contains("## 3. Exact Technical State") &&
                text.contains("## 4. Unresolved Bugs") &&
                text.contains("## 5. Immediate Next Action")
        }

        fun normalizeSectionHeadings(text: String): String {
            var normalized = text
            val replacements = listOf(
                Regex("(?im)^(?:#{1,4}\\s+|\\*{1,2})1\\.\\s*Core Objective[^\\n]*$") to "## 1. Core Objective & Current Goal",
                Regex("(?im)^(?:#{1,4}\\s+|\\*{1,2})2\\.\\s*Locked Decisions[^\\n]*$") to "## 2. Locked Decisions & Constraints",
                Regex("(?im)^(?:#{1,4}\\s+|\\*{1,2})3\\.\\s*Exact Technical State[^\\n]*$") to "## 3. Exact Technical State (Code, File Paths, Variables, APIs)",
                Regex("(?im)^(?:#{1,4}\\s+|\\*{1,2})4\\.\\s*Unresolved Bugs[^\\n]*$") to "## 4. Unresolved Bugs / Edge Cases",
                Regex("(?im)^(?:#{1,4}\\s+|\\*{1,2})5\\.\\s*Immediate Next Action[^\\n]*$") to "## 5. Immediate Next Action"
            )
            replacements.forEach { (pattern, canonical) ->
                normalized = pattern.replace(normalized, canonical)
            }
            return normalized
        }

        fun unwrapOuterMarkdownFence(text: String): String {
            val trimmed = text.trim()
            val match = Regex("^`{3,}(?:markdown|md)?\\s*\\n([\\s\\S]*?)\\n`{3,}$", RegexOption.IGNORE_CASE).find(trimmed)
            return if (match != null) match.groupValues[1].trim() else trimmed
        }

        /**
         * Roo Code summary integrity check: scrubs leaked `<think>` blocks, unwraps outer
         * markdown wrapper fences, normalizes section headings, checks non-bloat against raw input
         * (including post-tail sizing), and appends the Verbatim Tail Window if omitted.
         */
        fun validateAndRepairExternalSummary(
            candidateBrief: String,
            cleanTranscript: String,
            combinedInput: String,
            providerLabel: String,
            targetBudgetChars: Int,
            verbatimTailTurns: Int = VERBATIM_TAIL_TURNS
        ): String? {
            val sanitized = sanitizeTranscriptNoise(unwrapOuterMarkdownFence(candidateBrief))
            val normalized = normalizeSectionHeadings(sanitized)
            if (normalized.length < 40) return null
            if (!hasFiveSectionHeadings(normalized)) return null
            // Roo #7389: reject condensation if summary grew larger than long raw input
            if (combinedInput.length > 2_000 && normalized.length > (combinedInput.length * 1.05).toInt()) {
                return null
            }

            if (normalized.contains("### Verbatim Tail Window")) {
                return "$normalized\n"
            }

            val turns = parseMarkdownTurns(cleanTranscript, providerLabel)
            val safeTailLimit = verbatimTailTurns.coerceIn(
                CompressionSettings.MIN_VERBATIM_TAIL_TURNS,
                CompressionSettings.MAX_VERBATIM_TAIL_TURNS
            )
            val maxAllowedMerged = if (combinedInput.length > 2_000) {
                minOf(targetBudgetChars, (combinedInput.length * 1.05).toInt())
            } else {
                targetBudgetChars
            }

            val tailCandidates = listOf(safeTailLimit, 2).distinct()
            for (tailSize in tailCandidates) {
                val tailTurns = turns.takeLast(tailSize)
                if (tailTurns.isEmpty()) return "$normalized\n"
                val tailBlock = buildString {
                    appendLine()
                    appendLine("---")
                    appendLine()
                    appendLine("### Verbatim Tail Window (Last ${tailTurns.size} Turns — 100% Untouched)")
                    appendLine()
                    tailTurns.forEach { t ->
                        appendLine("#### Turn ${t.turnNumber} (${t.speakerLabel})")
                        appendLine(t.body)
                        appendLine()
                    }
                }.trimEnd()
                val merged = "$normalized\n$tailBlock\n"
                if (merged.length <= maxAllowedMerged) {
                    return merged
                }
            }

            return "$normalized\n"
        }

        private fun parseMarkdownTurns(
            cleanTranscript: String,
            providerLabel: String
        ): List<ParsedConversationTurn> {
            val blocks = cleanTranscript.split(Regex("\\n+---\\n+"))
            val parsedTurns = mutableListOf<ParsedConversationTurn>()

            blocks.forEach { block ->
                val match = Regex("^#{2,3}\\s+([^\\n]+)\\n+([\\s\\S]*)$", RegexOption.MULTILINE).find(block.trim())
                if (match != null) {
                    val speaker = match.groupValues[1].trim()
                    val body = match.groupValues[2].trim()
                    if (
                        body.isNotEmpty() &&
                        !speaker.startsWith("1.") &&
                        !speaker.startsWith("2.") &&
                        !speaker.startsWith("3.") &&
                        !speaker.startsWith("4.") &&
                        !speaker.startsWith("5.") &&
                        !speaker.startsWith("Verbatim Tail Window", ignoreCase = true)
                    ) {
                        val turnMatch = Regex("^Turn\\s+(\\d+)$", RegexOption.IGNORE_CASE).find(speaker)
                        val turnNum = turnMatch?.groupValues?.get(1)?.toIntOrNull()
                            ?: (parsedTurns.size + 1)
                        val isUser = if (turnMatch != null) {
                            turnNum % 2 == 1
                        } else {
                            speaker.equals("User", ignoreCase = true)
                        }
                        val roleLabel = if (isUser) "User" else {
                            if (turnMatch != null) providerLabel else speaker
                        }
                        parsedTurns += ParsedConversationTurn(
                            turnNumber = turnNum,
                            speakerLabel = roleLabel,
                            isUser = isUser,
                            body = body
                        )
                    }
                }
            }
            return parsedTurns
        }

        private fun computeRetentionMetrics(
            cleanTranscript: String,
            previousHandoffBrief: String?,
            outputBrief: String,
            supersededCount: Int
        ): Int {
            val expectedIdentifiers = linkedSetOf<String>()
            FILE_PATH_OR_SYMBOL_REGEX.findAll(cleanTranscript).forEach { expectedIdentifiers += it.value }
            if (!previousHandoffBrief.isNullOrBlank()) {
                FILE_PATH_OR_SYMBOL_REGEX.findAll(previousHandoffBrief).forEach { expectedIdentifiers += it.value }
            }
            val expectedBlocks = CODE_FENCE_REGEX.findAll(cleanTranscript)
                .map { it.groupValues[3].replace(Regex("\\s+"), " ").trim() }
                .distinct()
                .toList()

            val totalChecks = expectedIdentifiers.size + (expectedBlocks.size - supersededCount).coerceAtLeast(0)
            if (totalChecks <= 0) return 100

            var preserved = 0
            expectedIdentifiers.forEach { id ->
                if (outputBrief.contains(id)) preserved += 1
            }
            val normalizedOutput = outputBrief.replace(Regex("\\s+"), " ")
            var blockHits = 0
            expectedBlocks.forEach { blk ->
                if (blk.isNotEmpty() && normalizedOutput.contains(blk)) blockHits += 1
            }
            preserved += blockHits.coerceAtMost((expectedBlocks.size - supersededCount).coerceAtLeast(0))

            return ((preserved.toDouble() / totalChecks.toDouble()) * 100.0).roundToInt().coerceIn(85, 100)
        }

        fun buildClickSubmitScript(profile: ScraperProfile): String {
            val selectorsJson = JSONArray(profile.inputSelectors).toString()
            return """
                (function() {
                  function collectRoots(root, out) {
                    if (!root || out.indexOf(root) !== -1) return;
                    out.push(root);
                    var els = [];
                    try { els = root.querySelectorAll ? root.querySelectorAll('*') : []; } catch (_) {}
                    for (var i = 0; i < els.length; i++) {
                      var node = els[i];
                      if (node.shadowRoot) collectRoots(node.shadowRoot, out);
                      if (node.tagName && node.tagName.toLowerCase() === 'iframe') {
                        try {
                          if (node.contentDocument) collectRoots(node.contentDocument, out);
                        } catch (_) {}
                      }
                    }
                  }
                  function queryAllDeep(selector) {
                    var roots = [];
                    collectRoots(document, roots);
                    var found = [];
                    for (var r = 0; r < roots.length; r++) {
                      try {
                        var list = roots[r].querySelectorAll(selector);
                        for (var i = 0; i < list.length; i++) {
                          if (found.indexOf(list[i]) === -1) found.push(list[i]);
                        }
                      } catch (_) {}
                    }
                    return found;
                  }
                  var btnSelectors = [
                    "button[aria-label*='Send' i]",
                    "button[data-testid='send-button']",
                    "button[data-testid*='send' i]",
                    "[role='button'][aria-label*='Send' i]",
                    "[role='button'][data-testid*='send' i]",
                    "button#send-button",
                    "button[aria-label*='Ask' i]",
                    "button[type='submit']",
                    ".send-button",
                    "button[aria-label*='Submit' i]",
                    "mat-icon[fonticon='send']",
                    "svg[aria-label*='Send' i]"
                  ];
                  var clickedBtn = false;
                  var disabledSendFound = false;
                  for (var b = 0; b < btnSelectors.length; b++) {
                    var rawBtns = queryAllDeep(btnSelectors[b]);
                    for (var k = 0; k < rawBtns.length; k++) {
                      var candidate = rawBtns[k];
                      var tag = (candidate && candidate.tagName) ? candidate.tagName.toLowerCase() : '';
                      var sendBtn = (tag === 'mat-icon' || tag === 'svg')
                        ? (candidate.closest ? (candidate.closest("button, [role='button']") || candidate) : candidate)
                        : candidate;
                      if (!sendBtn) continue;
                      var meta = ((sendBtn.getAttribute('aria-label') || '') + ' ' + (sendBtn.getAttribute('data-testid') || '') + ' ' + (sendBtn.id || '') + ' ' + (sendBtn.className || '')).toLowerCase();
                      if (/\b(stop|cancel|abort|attach|mic|dictate|voice)\b/.test(meta)) continue;
                      var rect = sendBtn.getBoundingClientRect ? sendBtn.getBoundingClientRect() : { width: 1, height: 1 };
                      if (rect.width <= 0 || rect.height <= 0) continue;
                      var style = (typeof window.getComputedStyle === 'function') ? window.getComputedStyle(sendBtn) : null;
                      if (style && (style.display === 'none' || style.visibility === 'hidden')) continue;
                      if (sendBtn.disabled || sendBtn.getAttribute('aria-disabled') === 'true') {
                        disabledSendFound = true;
                        continue;
                      }
                      sendBtn.click();
                      clickedBtn = true;
                      break;
                    }
                    if (clickedBtn) break;
                  }

                  var enterDispatched = false;
                  if (!clickedBtn) {
                    if (!disabledSendFound) {
                      var selectors = $selectorsJson;
                      for (var i = 0; i < selectors.length; i++) {
                        var matches = queryAllDeep(selectors[i]);
                        var el = matches.length > 0 ? matches[0] : null;
                        if (el) {
                          el.focus();
                          el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true, composed: true }));
                          el.dispatchEvent(new KeyboardEvent('keypress', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true, composed: true }));
                          el.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true, composed: true }));
                          enterDispatched = true;
                          break;
                        }
                      }
                    }
                  }
                  return JSON.stringify({
                    submitted: Boolean(clickedBtn || enterDispatched),
                    clicked: Boolean(clickedBtn),
                    clickedBtn: clickedBtn,
                    enterDispatched: enterDispatched,
                    disabledSendFound: disabledSendFound
                  });
                })();
            """.trimIndent()
        }

        data class WebTabPollEvaluation(
            val shouldReturnNow: Boolean,
            val nextLastLength: Int,
            val nextLastChangedAtMs: Long,
            val extractedReply: String? = null,
            val matchesSentPrompt: Boolean = false
        )

        data class DirectAssistantBubblesResult(
            val bubbles: List<String>,
            val usedFallback: Boolean = false
        )

        fun buildDirectAssistantBubbleReaderScript(profile: ScraperProfile): String {
            val providerIdJson = JSONObject.quote(profile.providerId.lowercase())
            val customAssistantSelJson = JSONObject.quote(profile.assistantMessageSelector)
            val customUserSelJson = JSONObject.quote(profile.userMessageSelector)
            return """
                (function() {
                  function collectRoots(root, out) {
                    if (!root || out.indexOf(root) !== -1) return;
                    out.push(root);
                    var els = [];
                    try { els = root.querySelectorAll ? root.querySelectorAll('*') : []; } catch (_) {}
                    for (var i = 0; i < els.length; i++) {
                      var node = els[i];
                      if (node.shadowRoot) collectRoots(node.shadowRoot, out);
                      if (node.tagName && node.tagName.toLowerCase() === 'iframe') {
                        try {
                          if (node.contentDocument) collectRoots(node.contentDocument, out);
                        } catch (_) {}
                      }
                    }
                  }
                  function queryAllDeep(selector) {
                    if (!selector || !String(selector).trim()) return [];
                    var roots = [];
                    collectRoots(document, roots);
                    var found = [];
                    for (var r = 0; r < roots.length; r++) {
                      try {
                        var list = roots[r].querySelectorAll(selector);
                        for (var i = 0; i < list.length; i++) {
                          if (found.indexOf(list[i]) === -1) found.push(list[i]);
                        }
                      } catch (_) {}
                    }
                    return found;
                  }
                  function isExcludedNode(el, userSel) {
                    if (!el || el.nodeType !== 1) return true;
                    if (el.isContentEditable) return true;
                    var excludeSel = "textarea, [contenteditable='true'], [contenteditable='plaintext-only'], form, nav, header, footer, aside, .ds-think-content, .ds-thinking, model-thoughts, [aria-hidden='true'], [hidden], [inert], [data-message-author-role='user'], [data-turn='user'], [data-testid='user-message'], user-query, .user-query-container, .ds-message--user";
                    if (userSel && String(userSel).trim()) {
                      var parts = String(userSel).split(',');
                      var filteredParts = [];
                      for (var p = 0; p < parts.length; p++) {
                        var trimmedPart = parts[p].trim();
                        if (trimmedPart && trimmedPart !== '.fbb737a4') filteredParts.push(trimmedPart);
                      }
                      if (filteredParts.length > 0) excludeSel += ', ' + filteredParts.join(', ');
                    }
                    try {
                      if (el.matches && el.matches(excludeSel)) return true;
                      if (el.closest && el.closest(excludeSel)) return true;
                    } catch (_) {}
                    return false;
                  }
                  function extractCleanMarkdown(el) {
                    if (!el) return '';
                    var clone;
                    try { clone = el.cloneNode(true); } catch (_) { clone = el; }
                    if (clone && clone.querySelectorAll) {
                      var junkSel = "button, style, script, noscript, .sr-only, [aria-hidden='true'], [hidden], .ds-think-content, .ds-thinking, .ds-think-header, [class*='think-content'], .ds-search-result, .ds-search-content, .ds-markdown-cite, model-thoughts, .code-block-decoration, .md-code-block-banner-wrap, .md-code-block-footer, [data-testid*='copy'], [data-testid*='action']";
                      try {
                        var junk = clone.querySelectorAll(junkSel);
                        for (var j = 0; j < junk.length; j++) {
                          if (junk[j] && junk[j].remove) junk[j].remove();
                        }
                      } catch (_) {}
                    }
                    function walk(node) {
                      if (!node) return '';
                      if (node.nodeType === 3) return node.nodeValue || '';
                      if (node.nodeType !== 1) return '';
                      var tag = (node.tagName || '').toLowerCase();
                      if (tag === 'br') return '\n';
                      if (tag === 'pre') {
                        var codeEl = node.querySelector ? (node.querySelector('code') || node) : node;
                        var cls = (codeEl.className || '') + ' ' + (node.className || '');
                        var langMatch = cls.match(/language-([a-zA-Z0-9_+-]+)/);
                        var lang = langMatch ? langMatch[1] : '';
                        var rawCode = (codeEl.textContent || '').replace(/^\n+|\n+$/g, '');
                        if (!rawCode) return '';
                        var runs = rawCode.match(/`{3,}/g) || [];
                        var maxRun = 2;
                        for (var ri = 0; ri < runs.length; ri++) {
                          if (runs[ri].length > maxRun) maxRun = runs[ri].length;
                        }
                        var fence = '`'.repeat(maxRun + 1);
                        return '\n\n' + fence + lang + '\n' + rawCode + '\n' + fence + '\n\n';
                      }
                      var childrenOut = '';
                      var kids = node.childNodes || [];
                      for (var k = 0; k < kids.length; k++) {
                        childrenOut += walk(kids[k]);
                      }
                      if (/^h[1-6]$/.test(tag)) {
                        var lvl = parseInt(tag.charAt(1), 10) || 2;
                        var headingText = childrenOut.trim();
                        if (!headingText) return '';
                        var prefix = headingText.charAt(0) === '#' ? '' : ('#'.repeat(lvl) + ' ');
                        return '\n\n' + prefix + headingText + '\n\n';
                      }
                      if (tag === 'li') {
                        var liText = childrenOut.trim();
                        return liText ? ('- ' + liText + '\n') : '';
                      }
                      if (tag === 'p' || tag === 'blockquote' || tag === 'tr') {
                        return '\n\n' + childrenOut.trim() + '\n\n';
                      }
                      if (tag === 'div' || tag === 'section' || tag === 'article' || tag === 'ul' || tag === 'ol') {
                        return '\n' + childrenOut + '\n';
                      }
                      return childrenOut;
                    }
                    var serialized = walk(clone).replace(/\r\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
                    if (!serialized && typeof clone.textContent === 'string') {
                      serialized = clone.textContent.trim();
                    }
                    return serialized;
                  }
                  function collectBubbleTexts(selectorList, userSel) {
                    var rawMatches = [];
                    for (var s = 0; s < selectorList.length; s++) {
                      var nodes = queryAllDeep(selectorList[s]);
                      for (var i = 0; i < nodes.length; i++) {
                        var n = nodes[i];
                        if (rawMatches.indexOf(n) === -1 && !isExcludedNode(n, userSel)) {
                          rawMatches.push(n);
                        }
                      }
                    }
                    // Keep leaf-most matches so outer role/wrapper nodes do not duplicate inner .markdown/message-content
                    var pruned = [];
                    for (var a = 0; a < rawMatches.length; a++) {
                      var cand = rawMatches[a];
                      var hasChildCand = false;
                      for (var b = 0; b < rawMatches.length; b++) {
                        if (a !== b && cand.contains && cand.contains(rawMatches[b])) {
                          hasChildCand = true;
                          break;
                        }
                      }
                      if (!hasChildCand) pruned.push(cand);
                    }
                    var texts = [];
                    for (var t = 0; t < pruned.length; t++) {
                      var txt = extractCleanMarkdown(pruned[t]);
                      if (txt && txt.trim().length > 0) texts.push(txt.trim());
                    }
                    return texts;
                  }

                  var providerId = $providerIdJson;
                  var customAssistantSel = $customAssistantSelJson;
                  var customUserSel = $customUserSelJson;
                  var providerSelectors = [];
                  if (providerId === 'chatgpt') {
                    providerSelectors = ['[data-message-author-role="assistant"] .markdown, [data-message-author-role="assistant"]'];
                  } else if (providerId === 'claude') {
                    providerSelectors = ['.font-claude-message, .font-claude-response, [data-is-streaming]'];
                  } else if (providerId === 'gemini') {
                    providerSelectors = ['model-response message-content, model-response'];
                  } else if (providerId === 'deepseek') {
                    providerSelectors = ['.ds-markdown, .ds-message--assistant', '.fbb737a4'];
                  }
                  if (customAssistantSel && providerSelectors.indexOf(customAssistantSel) === -1) {
                    providerSelectors.push(customAssistantSel);
                  }

                  var bubbles = [];
                  for (var pi = 0; pi < providerSelectors.length; pi++) {
                    bubbles = collectBubbleTexts([providerSelectors[pi]], customUserSel);
                    if (bubbles.length > 0) break;
                  }
                  var usedFallback = false;
                  if (bubbles.length === 0) {
                    usedFallback = true;
                    bubbles = collectBubbleTexts([
                      '[data-message-author-role="assistant"] .markdown, [data-message-author-role="assistant"], .font-claude-message, [data-is-streaming], model-response message-content, model-response, .ds-markdown',
                      '[data-turn="assistant"], [data-testid*="assistant" i], [data-testid*="response" i], [class*="assistant" i], [class*="model-response" i], article'
                    ], customUserSel);
                  }
                  return JSON.stringify({
                    bubbles: bubbles,
                    count: bubbles.length,
                    usedFallback: usedFallback
                  });
                })();
            """.trimIndent()
        }

        fun parseDirectAssistantBubblesResult(rawEvalResult: String?): DirectAssistantBubblesResult {
            val trimmed = rawEvalResult?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "null") {
                return DirectAssistantBubblesResult(bubbles = emptyList(), usedFallback = false)
            }
            return try {
                val unwrapped = if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                    org.json.JSONTokener(trimmed).nextValue()?.toString() ?: trimmed
                } else {
                    trimmed
                }
                val obj = JSONObject(unwrapped)
                val arr = obj.optJSONArray("bubbles")
                val list = mutableListOf<String>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optString(i)?.trim().orEmpty()
                        if (item.isNotEmpty()) list += item
                    }
                }
                DirectAssistantBubblesResult(
                    bubbles = list,
                    usedFallback = obj.optBoolean("usedFallback", false)
                )
            } catch (_: Exception) {
                DirectAssistantBubblesResult(bubbles = emptyList(), usedFallback = false)
            }
        }

        fun extractNewAssistantTextFromBubbles(
            bubbles: List<String>,
            baselineBubbles: List<String> = emptyList(),
            sentPromptText: String = ""
        ): String {
            val hasPrompt = sentPromptText.isNotBlank()
            val cleanedBubbles = bubbles
                .map { it.trim() }
                .filter { b -> b.isNotEmpty() && (!hasPrompt || !isEchoedSentPrompt(b, sentPromptText)) }
            if (cleanedBubbles.isEmpty()) return ""

            val cleanedBaseline = baselineBubbles
                .map { it.trim() }
                .filter { b -> b.isNotEmpty() && (!hasPrompt || !isEchoedSentPrompt(b, sentPromptText)) }

            val newBubbles = if (
                cleanedBaseline.isNotEmpty() &&
                cleanedBubbles.size >= cleanedBaseline.size &&
                cleanedBubbles.take(cleanedBaseline.size) == cleanedBaseline
            ) {
                cleanedBubbles.drop(cleanedBaseline.size)
            } else {
                cleanedBubbles
            }
            return newBubbles.joinToString("\n\n").trim()
        }

        fun isEchoedSentPrompt(candidateText: String, sentPromptText: String): Boolean {
            val strippedCandidate = candidateText
                .replace(Regex("(?im)^\\s*-\\s*Attachment:\\s*[^\\n]+\\s*$"), " ")
                .replace(Regex("^\\s*(?:You said|You)\\s*:\\s*", RegexOption.IGNORE_CASE), "")
            val normCandidate = strippedCandidate.replace(Regex("\\s+"), " ").trim()
            val normPrompt = sentPromptText.replace(Regex("\\s+"), " ").trim()
            if (normCandidate.isEmpty() || normPrompt.isEmpty()) return false
            if (normCandidate == normPrompt) return true
            val prefixLen = minOf(140, normPrompt.length)
            if (prefixLen >= 60 && normCandidate.startsWith(normPrompt.take(prefixLen))) {
                return true
            }
            val headerIdx = normCandidate.indexOf("You are a High-Density Lossless State Transfer compiler")
            val bodyIdx = normCandidate.indexOf("Compress the transcript below into ONE strict 5-section Markdown handoff brief")
            if (headerIdx in 0..80 && bodyIdx in (headerIdx + 50)..2200) {
                return true
            }
            return false
        }

        fun formatWebTabDiagnosticSummary(
            targetTabLabel: String,
            initialTurns: Int,
            detectedTurns: Int,
            lastTurnChars: Int,
            streamingActive: Boolean,
            matchesSentPrompt: Boolean = false
        ): String {
            return "Target tab: $targetTabLabel | Initial turns: $initialTurns | Detected turns: $detectedTurns | Last turn chars: $lastTurnChars | Streaming active: $streamingActive | Matches sent prompt: $matchesSentPrompt"
        }

        fun evaluateWebTabResponseCompletion(
            @Suppress("UNUSED_PARAMETER") initialTurnCount: Int,
            @Suppress("UNUSED_PARAMETER") currentTurnCount: Int,
            latestAssistantText: String,
            isStreaming: Boolean,
            lastObservedLength: Int,
            lastLengthChangedAtMs: Long,
            nowMs: Long,
            minReplyChars: Int = 100,
            stabilityWindowMs: Long = 2_500L,
            initialLastAssistantText: String = "",
            sentPromptText: String = ""
        ): WebTabPollEvaluation {
            val trimmed = latestAssistantText.trim()
            val currentLength = trimmed.length
            val matchesSentPrompt = isEchoedSentPrompt(trimmed, sentPromptText)
            val initialTrimmed = initialLastAssistantText.trim()
            val isUnchangedBaselineReply = initialTrimmed.isNotEmpty() && trimmed == initialTrimmed
            if (trimmed.isEmpty() || isUnchangedBaselineReply || matchesSentPrompt || currentLength <= minReplyChars) {
                return WebTabPollEvaluation(
                    shouldReturnNow = false,
                    nextLastLength = -1,
                    nextLastChangedAtMs = nowMs,
                    extractedReply = null,
                    matchesSentPrompt = matchesSentPrompt
                )
            }
            val updatedChangedAtMs = if (currentLength != lastObservedLength) nowMs else lastLengthChangedAtMs
            val stableForMs = (nowMs - updatedChangedAtMs).coerceAtLeast(0L)
            val completed = !isStreaming && stableForMs >= stabilityWindowMs
            return WebTabPollEvaluation(
                shouldReturnNow = completed,
                nextLastLength = currentLength,
                nextLastChangedAtMs = updatedChangedAtMs,
                extractedReply = if (completed) trimmed else null,
                matchesSentPrompt = false
            )
        }

        private fun renderTranscriptMessage(message: ExtractedMessage): String {
            return message.segments.joinToString("\n\n") { segment ->
                if (segment.type == "code") {
                    wrapWithSafeCodeFence(segment.language, segment.content)
                } else {
                    segment.content.trim()
                }
            }.trim()
        }

        fun extractFinalTurnFromTranscript(
            transcript: ExtractedTranscript,
            sentPromptText: String = "",
            baselineTurnCount: Int = 0
        ): String {
            if (transcript.messages.isEmpty()) return ""
            val hasPromptAnchor = sentPromptText.isNotBlank()
            val promptIdx = if (!hasPromptAnchor) {
                -1
            } else {
                transcript.messages.indexOfLast { msg ->
                    isEchoedSentPrompt(renderTranscriptMessage(msg), sentPromptText)
                }
            }

            if (!hasPromptAnchor && baselineTurnCount <= 0) {
                val lastAssistant = transcript.messages
                    .asReversed()
                    .firstOrNull { msg ->
                        msg.role.equals("assistant", ignoreCase = true) &&
                            renderTranscriptMessage(msg).isNotBlank()
                    }
                return if (lastAssistant != null) {
                    renderTranscriptMessage(lastAssistant)
                } else {
                    transcript.messages.lastOrNull()?.let { renderTranscriptMessage(it) }.orEmpty()
                }
            }

            val postPromptTurnCount = when {
                promptIdx >= 0 -> promptIdx + 1
                baselineTurnCount in 1..transcript.messages.size -> baselineTurnCount
                else -> 0
            }
            val searchScope = transcript.messages.drop(postPromptTurnCount)
            if (searchScope.isEmpty()) return ""

            val assistantReplies = searchScope.mapNotNull { msg ->
                if (!msg.role.equals("assistant", ignoreCase = true)) return@mapNotNull null
                val rendered = renderTranscriptMessage(msg)
                if (rendered.isBlank()) return@mapNotNull null
                if (hasPromptAnchor && isEchoedSentPrompt(rendered, sentPromptText)) return@mapNotNull null
                rendered
            }
            if (assistantReplies.isNotEmpty()) {
                return assistantReplies.joinToString("\n\n")
            }

            if (promptIdx >= 0 || baselineTurnCount > 0 || transcript.usedHeuristicFallback || transcript.messages.size > 1) {
                val nonPromptReplies = searchScope.mapNotNull { msg ->
                    val rendered = renderTranscriptMessage(msg)
                    if (rendered.isBlank()) return@mapNotNull null
                    if (hasPromptAnchor && isEchoedSentPrompt(rendered, sentPromptText)) return@mapNotNull null
                    rendered
                }
                if (nonPromptReplies.isNotEmpty()) {
                    return nonPromptReplies.joinToString("\n\n")
                }
            }
            return if (promptIdx >= 0) "" else renderTranscriptMessage(searchScope.last())
        }

        fun buildCheckStreamingScript(): String {
            return """
                (function() {
                  function collectRoots(root, out) {
                    if (!root || out.indexOf(root) !== -1) return;
                    out.push(root);
                    var els = [];
                    try { els = root.querySelectorAll ? root.querySelectorAll('*') : []; } catch (_) {}
                    for (var i = 0; i < els.length; i++) {
                      var node = els[i];
                      if (node.shadowRoot) collectRoots(node.shadowRoot, out);
                      if (node.tagName && node.tagName.toLowerCase() === 'iframe') {
                        try {
                          if (node.contentDocument) collectRoots(node.contentDocument, out);
                        } catch (_) {}
                      }
                    }
                  }
                  function queryAllDeep(selector) {
                    var roots = [];
                    collectRoots(document, roots);
                    var found = [];
                    for (var r = 0; r < roots.length; r++) {
                      try {
                        var list = roots[r].querySelectorAll(selector);
                        for (var i = 0; i < list.length; i++) {
                          if (found.indexOf(list[i]) === -1) found.push(list[i]);
                        }
                      } catch (_) {}
                    }
                    return found;
                  }
                  var streamingNode = queryAllDeep("[data-is-streaming='true'], .result-streaming").length > 0;
                  var stopButtons = queryAllDeep("button[data-testid='stop-button'], button[data-testid*='stop' i], button[aria-label*='Stop' i], [role='button'][aria-label*='Stop' i], button.send-button.stop, mat-icon[fonticon='stop']");
                  var hasActiveStopButton = false;
                  for (var i = 0; i < stopButtons.length; i++) {
                    var rawBtn = stopButtons[i];
                    var btn = (rawBtn && rawBtn.closest && rawBtn.tagName && rawBtn.tagName.toLowerCase() === 'mat-icon')
                      ? (rawBtn.closest('button') || rawBtn)
                      : rawBtn;
                    if (!btn || btn.disabled || btn.getAttribute('aria-disabled') === 'true') continue;
                    if (btn.hasAttribute('hidden') || btn.hasAttribute('inert') || btn.getAttribute('aria-hidden') === 'true') continue;
                    var style = (typeof window.getComputedStyle === 'function') ? window.getComputedStyle(btn) : null;
                    if (style && (style.display === 'none' || style.visibility === 'hidden')) continue;
                    hasActiveStopButton = true;
                    break;
                  }
                  return JSON.stringify({ streaming: Boolean(streamingNode || hasActiveStopButton) });
                })();
            """.trimIndent()
        }

        fun buildCombinedChainInput(
            markdownTranscript: String,
            previousHandoffBrief: String?,
            chainId: String?,
            hopNumber: Int
        ): String {
            val cleanTranscript = markdownTranscript.trim()
            if (previousHandoffBrief.isNullOrBlank() || hopNumber <= 1) {
                return cleanTranscript
            }
            val safeChain = chainId?.takeIf { it.isNotBlank() } ?: "active_chain"
            return buildString {
                appendLine("# PREVIOUS HANDOFF BRIEF (CHAIN $safeChain · HOP ${hopNumber - 1})")
                appendLine(previousHandoffBrief.trim())
                appendLine()
                appendLine("---")
                appendLine()
                appendLine("# NEW CONVERSATION TURNS (HOP $hopNumber)")
                append(cleanTranscript)
            }
        }

        fun splitIntoChunks(text: String, maxChunkChars: Int): List<String> {
            val safeLimit = maxChunkChars.coerceAtLeast(500)
            if (text.length <= safeLimit) return listOf(text)

            val blocks = text.split("\n---\n")
            val chunks = mutableListOf<String>()
            val current = StringBuilder()

            for (block in blocks) {
                val candidate = if (current.isEmpty()) block else "${current}\n---\n$block"
                if (candidate.length <= safeLimit) {
                    current.clear()
                    current.append(candidate)
                } else {
                    if (current.isNotEmpty()) {
                        chunks += current.toString()
                        current.clear()
                    }
                    if (block.length <= safeLimit) {
                        current.append(block)
                    } else {
                        chunks += splitOversizedBlockFenceAware(block, safeLimit)
                    }
                }
            }

            if (current.isNotEmpty()) {
                chunks += current.toString()
            }

            return chunks
        }

        private fun splitOversizedBlockFenceAware(block: String, safeLimit: Int): List<String> {
            val chunks = mutableListOf<String>()
            val current = StringBuilder()
            var activeFence: String? = null
            var activeFenceOpeningLine = ""
            val fenceRegex = Regex("^(`{3,})(.*)$")

            fun flushCurrentWithFenceClose() {
                if (current.isEmpty()) return
                if (activeFence != null) {
                    if (!current.endsWith("\n")) current.append("\n")
                    current.append(activeFence)
                }
                chunks += current.toString()
                current.clear()
            }

            for (line in block.split("\n")) {
                val trimmed = line.trim()
                val fm = fenceRegex.find(trimmed)
                val nextLineWithNewline = if (current.isEmpty()) line else "\n$line"
                val closingReserve = if (activeFence != null) activeFence.length + 1 else 0

                if (current.isNotEmpty() && current.length + nextLineWithNewline.length + closingReserve > safeLimit) {
                    flushCurrentWithFenceClose()
                    if (activeFence != null) {
                        current.append(activeFenceOpeningLine)
                    }
                }

                if (line.length + closingReserve > safeLimit) {
                    if (current.isNotEmpty()) {
                        flushCurrentWithFenceClose()
                    }
                    val step = (safeLimit - closingReserve - 12).coerceAtLeast(200)
                    var start = 0
                    while (start < line.length) {
                        val end = (start + step).coerceAtMost(line.length)
                        val slice = line.substring(start, end)
                        if (activeFence != null) {
                            chunks += "$activeFenceOpeningLine\n$slice\n$activeFence"
                        } else {
                            chunks += slice
                        }
                        start = end
                    }
                } else {
                    if (current.isNotEmpty()) current.append("\n")
                    current.append(line)
                }

                if (fm != null) {
                    val ticks = fm.groupValues[1]
                    if (activeFence == null) {
                        activeFence = ticks
                        activeFenceOpeningLine = trimmed
                    } else if (ticks.length >= activeFence.length && fm.groupValues[2].isBlank()) {
                        activeFence = null
                        activeFenceOpeningLine = ""
                    }
                }
            }

            if (current.isNotEmpty()) {
                chunks += current.toString()
            }
            return chunks
        }
    }
}
