package com.multiai.browser.scraper

/**
 * What went wrong with a provider request, as a value a caller can branch on.
 *
 * The six names the reference uses are here unchanged: OmniRoute `open-sse/config/errorConfig.ts:6`
 * `ConfiguredErrorReason` = `auth_error | quota_exhausted | rate_limit_exceeded | model_capacity |
 * server_error | unknown`. Three are added because this app already distinguishes them in its own code
 * before any mapping existed — a context overflow (r146's split-and-retry), an unsupported parameter (the
 * `max_completion_tokens` fallback) and a plain timeout — and folding them into `unknown` would throw away
 * the only information the caller has.
 */
enum class LlmFailureKind {
    QUOTA_EXHAUSTED,
    RATE_LIMITED,
    AUTH_ERROR,
    NOT_FOUND,
    BAD_REQUEST,
    SERVER_ERROR,
    TIMEOUT,
    CONTEXT_OVERFLOW,
    UNSUPPORTED_PARAMETER,
    UNKNOWN
}

/**
 * One failure, typed.
 *
 * [code] is the reference's client-facing code (`ERROR_TYPES[status].code`), [message] its default sentence,
 * and [userSentence] what this app shows — which for the statuses it already handled is the exact sentence
 * it showed before this round. That is the point of the split: a caller can branch on [kind] without any
 * visible text changing.
 */
data class LlmFailure(
    val kind: LlmFailureKind,
    val status: Int?,
    val code: String,
    val message: String,
    val userSentence: String,
    val retryAfterMs: Long? = null
)

/**
 * HTTP status to typed failure, and the sentences this app already shows for each kind.
 *
 * Reference: OmniRoute `open-sse/config/errorConfig.ts:26` `ERROR_TYPES` (status -> type/code), `:43`
 * `DEFAULT_ERROR_MESSAGES` (status -> sentence), `:207` `getErrorInfo`, and `:6` `ConfiguredErrorReason` for
 * the kinds. The two app-specific detections that need the body — context overflow and the
 * `max_completion_tokens` fallback — stay where they are in [CompressionService], because they read the
 * response text and this table deliberately reads only the status.
 */
object LlmErrorMap {

    /** status -> kind, following the reference's six reasons and the three this app adds. */
    fun kindForStatus(status: Int): LlmFailureKind = when (status) {
        401 -> LlmFailureKind.AUTH_ERROR
        402, 403 -> LlmFailureKind.QUOTA_EXHAUSTED
        404, 406, 410 -> LlmFailureKind.NOT_FOUND
        408 -> LlmFailureKind.TIMEOUT
        413 -> LlmFailureKind.CONTEXT_OVERFLOW
        429 -> LlmFailureKind.RATE_LIMITED
        in 500..599 -> LlmFailureKind.SERVER_ERROR
        in 400..499 -> LlmFailureKind.BAD_REQUEST
        else -> LlmFailureKind.UNKNOWN
    }

    /** status -> the reference's client-facing code. Unknown statuses say so rather than guessing. */
    fun codeForStatus(status: Int): String = when (status) {
        400 -> "bad_request"
        401 -> "invalid_api_key"
        402 -> "payment_required"
        403 -> "permission_denied"
        404 -> "model_not_found"
        406 -> "model_not_supported"
        408 -> "request_timeout"
        410 -> "model_shutdown"
        413 -> "context_length_exceeded"
        429 -> "rate_limit_exceeded"
        499 -> "client_disconnected"
        500 -> "internal_server_error"
        502 -> "bad_gateway"
        503 -> "service_unavailable"
        504 -> "gateway_timeout"
        else -> "unknown"
    }

    /** status -> the reference's default sentence, verbatim from `DEFAULT_ERROR_MESSAGES`. */
    fun defaultMessageForStatus(status: Int): String = when (status) {
        400 -> "Bad request"
        401 -> "Invalid API key provided"
        402 -> "Payment required"
        403 -> "Permission denied"
        404 -> "Model not found"
        406 -> "Model not supported"
        410 -> "Model has been shut down"
        408 -> "The provider took too long to answer"
        413 -> "The conversation is longer than the provider allows"
        429 -> "Rate limit exceeded"
        499 -> "Client disconnected"
        500 -> "Internal server error"
        502 -> "Bad gateway - upstream provider error"
        503 -> "Service temporarily unavailable"
        504 -> "Gateway timeout"
        else -> "The provider refused the request"
    }

    /**
     * The headline this app puts in front of a refusal.
     *
     * These two strings are the ones `testConnection` has shown since r161 and they are kept byte for byte:
     * a mapping round that quietly rewrote a sentence the user already knows would be a change he did not
     * ask for. Every other kind has no headline, exactly as before.
     */
    fun headline(kind: LlmFailureKind): String = when (kind) {
        LlmFailureKind.QUOTA_EXHAUSTED -> "This provider is out of quota. "
        LlmFailureKind.RATE_LIMITED -> "This provider is rate limiting. "
        else -> ""
    }

    fun forStatus(status: Int, retryAfterMs: Long? = null): LlmFailure {
        val kind = kindForStatus(status)
        return LlmFailure(
            kind = kind,
            status = status,
            code = codeForStatus(status),
            message = defaultMessageForStatus(status),
            userSentence = headline(kind) + defaultMessageForStatus(status),
            retryAfterMs = retryAfterMs
        )
    }

    /** A failure with no status: a socket that never answered, or a body that was not what was promised. */
    fun withoutStatus(message: String, kind: LlmFailureKind = LlmFailureKind.UNKNOWN): LlmFailure =
        LlmFailure(
            kind = kind,
            status = null,
            code = "unknown",
            message = message,
            userSentence = message
        )
}
