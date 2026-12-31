package com.multiai.browser.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SummarizationMode(
    val displayName: String,
    val description: String
) {
    WEB_TAB_SUMMARIZER(
        displayName = "Cookie-Safe Web-Tab AI (Zero Key)",
        description = "Summarizes strictly using a logged-in AI browser tab in the WebView pool while preserving the active source tab and CookieManager state."
    ),
    EXTERNAL_API(
        displayName = "External AI API (No Cookies)",
        description = "Calls your configured OpenAI-compatible or Gemini REST endpoint with CookieJar.NO_COOKIES. Never uses fake local chopping or silent fallback."
    )
}

enum class LlmProviderFormat(
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String
) {
    OPENAI_COMPATIBLE(
        displayName = "OpenAI-Compatible",
        defaultBaseUrl = "https://api.kilo.ai/api/gateway",
        defaultModel = "kilo/auto"
    ),
    GEMINI_REST(
        displayName = "Google Gemini REST API",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        defaultModel = "gemini-2.5-flash"
    )
}

/**
 * How a transcript is taken out of a provider page.
 *
 * r315: the modes now mean exactly what their names say, and the one place that decides is
 * `CaptureRoute`. ENDPOINT_ONLY reads the provider's own data and, when a provider has no such read,
 * continues as a manual scroll instead of stopping; MANUAL_SCROLL never reads the provider's own data at
 * all. A route that falls back would still be honest here because the saved file's header names the route
 * that produced it, which is what the old "exclusive, never a fallback chain" rule was protecting.
 */
enum class ExtractionMode(
    val displayName: String,
    val description: String
) {
    MANUAL_SCROLL(
        displayName = "Manual scrolling (default)",
        description = "The app never moves the page and never reads the provider's own data. You " +
            "scroll up through the conversation and every turn you pass is written to the file " +
            "immediately, so an eviction or a crash leaves what was captured. Press Save again when " +
            "you reach the top."
    ),
    ENDPOINT_ONLY(
        displayName = "Instant provider endpoint",
        description = "Reads the transcript from the provider's own data in one shot: ChatGPT, " +
            "Claude, DeepSeek, Gemini and Perplexity support it. On a provider with no such read the " +
            "capture continues as a manual scroll instead of stopping, and the saved file says which " +
            "of the two produced it."
    )
}

data class CompressionProviderPreset(
    val id: String,
    val label: String,
    val summarizationMode: SummarizationMode,
    val providerFormat: LlmProviderFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
    val baseUrl: String = "",
    val modelName: String = "",
    /**
     * Whether the provider offers a free tier a user can start on without paying.
     *
     * Data rather than a list of ids in code, because r154's direction is "free-tier providers first" and the
     * screen that enforces it (free-only mode) has to ask the same question the picker does. A list in two
     * places is a list that disagrees with itself, which is what every round in this file has been about.
     */
    val freeTier: Boolean = false,
    /** Where the user gets a key, shown next to the field. Empty for the keyless web-tab mode. */
    val keyUrl: String = ""
)

data class ApiProfile(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String = "",
    val enabled: Boolean = true,
    val providerId: String = "kilo",
    val providerFormat: LlmProviderFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelName: String = ""
) {
    companion object {
        fun fromPreset(preset: CompressionProviderPreset): ApiProfile {
            return ApiProfile(
                name = preset.label,
                providerId = preset.id,
                providerFormat = preset.providerFormat,
                baseUrl = preset.baseUrl,
                modelName = preset.modelName
            )
        }
    }
}

/**
 * One row of the "Add API Profile" menu: either a heading, or a provider a user can pick.
 *
 * Top level rather than inside [CompressionSettings]'s companion: a classifier nested in a companion object is
 * not reachable through the outer class name, and every caller of [CompressionSettings.addProviderMenu] needs
 * to name these two branches.
 */
/**
 * One place a summarization request can be sent, as the failover chain sees it.
 *
 * r157: the app has always sent every request to the one endpoint saved in settings, while the profile list
 * held up to 24 more. A provider that ran out of free quota therefore ended the request, with the next free
 * provider already configured and never tried.
 */
data class ProviderEndpoint(
    val label: String,
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val providerFormat: LlmProviderFormat
)

sealed interface PresetMenuEntry {
    data class Heading(val text: String) : PresetMenuEntry
    data class Provider(val preset: CompressionProviderPreset) : PresetMenuEntry
}

data class CompressionSettings(
    val summarizationMode: SummarizationMode = SummarizationMode.WEB_TAB_SUMMARIZER,
    val summarizerTabId: String = DEFAULT_SUMMARIZER_TAB_ID,
    val extractionMode: ExtractionMode = ExtractionMode.MANUAL_SCROLL,
    val providerFormat: LlmProviderFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
    val baseUrl: String = LlmProviderFormat.OPENAI_COMPATIBLE.defaultBaseUrl,
    val apiKey: String = "",
    val modelName: String = LlmProviderFormat.OPENAI_COMPATIBLE.defaultModel,
    val chunkSizeChars: Int = DEFAULT_CHUNK_SIZE_CHARS,
    val targetBudgetChars: Int = DEFAULT_TARGET_BUDGET_CHARS,
    val autoContinueSameProvider: Boolean = true,
    /** r156: when on, a request to a provider that is not free is refused before it is sent. */
    val freeOnlyMode: Boolean = false,
    /**
     * R04b: whether a request may declare tools to the provider. Off by default, and off is the old body.
     *
     * Some gateways answer 400 to a `tools` field they do not know, so this is not a preference to default
     * on: with it off the request is exactly what the app sent before tools existed.
     */
    val toolCallingEnabled: Boolean = false,
    /**
     * R06: whether the message the app types into a provider's web page carries the in-page tool protocol.
     *
     * Off by default, and off is the old message: with it off the app types exactly the bytes it typed
     * before this switch existed. On is not silent - the preamble goes into the composer in front of the
     * user's own text, so he reads it there before he presses send.
     */
    val inPageToolsEnabled: Boolean = false,
    /**
     * R06c: whether a tool result may carry the full address of the source chat instead of just its origin.
     *
     * Off by default, and off is the safe answer: a chat's address is a conversation identifier, and a result
     * typed into another provider's page would hand that provider an identifier for a conversation it has
     * nothing to do with. Turning this on says the user wants that anyway.
     */
    val inPageToolFullUrlEnabled: Boolean = false,
    /**
     * R05: the remote MCP server to connect to. Empty means none, and none changes nothing.
     *
     * A URL and a transport rather than a server list: this round connects to one server, and a list with no
     * install flow behind it would be a screen that cannot do what it looks like it does.
     */
    val mcpServerUrl: String = "",
    /** R05: "streamable-http" or "sse". Anything else is read as streamable-http. */
    val mcpTransport: String = "streamable-http",
    val verbatimTailTurns: Int = DEFAULT_VERBATIM_TAIL_TURNS,
    val apiProfiles: List<ApiProfile> = emptyList()
) {
    companion object {
        const val DEFAULT_SUMMARIZER_TAB_ID = "deepseek-1"
        const val DEFAULT_CHUNK_SIZE_CHARS = 12_000
        const val MIN_CHUNK_SIZE_CHARS = 2_000
        const val MAX_CHUNK_SIZE_CHARS = 100_000
        const val DEFAULT_TARGET_BUDGET_CHARS = 18_000
        const val MIN_TARGET_BUDGET_CHARS = 4_000
        const val MAX_TARGET_BUDGET_CHARS = 60_000
        const val DEFAULT_VERBATIM_TAIL_TURNS = 6
        const val MIN_VERBATIM_TAIL_TURNS = 2
        const val MAX_VERBATIM_TAIL_TURNS = 12
        const val MAX_API_PROFILES = 24

        fun presetById(id: String): CompressionProviderPreset? {
            return PRESETS.firstOrNull { it.id == id }
        }

        val PRESETS = listOf(
            // ---- free tier first: a user who will not pay starts here ------------------------------
            CompressionProviderPreset(
                id = "gemini-free",
                label = "Google Gemini Free API",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                modelName = "gemini-2.5-flash",
                freeTier = true,
                keyUrl = "https://aistudio.google.com/apikey"
            ),
            CompressionProviderPreset(
                id = "groq",
                label = "Groq Free API",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.groq.com/openai/v1",
                modelName = "llama-3.3-70b-versatile",
                freeTier = true,
                keyUrl = "https://console.groq.com/keys"
            ),
            CompressionProviderPreset(
                id = "cerebras",
                label = "Cerebras (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.cerebras.ai/v1",
                modelName = "llama-3.3-70b",
                freeTier = true,
                keyUrl = "https://cloud.cerebras.ai/"
            ),
            CompressionProviderPreset(
                id = "openrouter",
                label = "OpenRouter Free Models",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://openrouter.ai/api/v1",
                modelName = "deepseek/deepseek-r1:free",
                freeTier = true,
                keyUrl = "https://openrouter.ai/keys"
            ),
            CompressionProviderPreset(
                id = "mistral",
                label = "Mistral (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.mistral.ai/v1",
                modelName = "mistral-small-latest",
                freeTier = true,
                keyUrl = "https://console.mistral.ai/api-keys"
            ),
            CompressionProviderPreset(
                id = "github-models",
                label = "GitHub Models (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://models.github.ai/inference",
                modelName = "openai/gpt-4o-mini",
                freeTier = true,
                keyUrl = "https://github.com/settings/tokens"
            ),
            CompressionProviderPreset(
                id = "sambanova",
                label = "SambaNova (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.sambanova.ai/v1",
                modelName = "Meta-Llama-3.3-70B-Instruct",
                freeTier = true,
                keyUrl = "https://cloud.sambanova.ai/apis"
            ),
            // r179: four more free tiers, taken from OmniRoute's own free-model catalog and provider registry
            // (nebius, huggingface, scaleway, hyperbolic all appear in freeTierProviders.ts). The base URLs are
            // the registry's, minus the /chat/completions suffix this build appends itself.
            CompressionProviderPreset(
                id = "nebius",
                label = "Nebius AI Studio (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.tokenfactory.nebius.com/v1",
                modelName = "meta-llama/Llama-3.3-70B-Instruct",
                freeTier = true,
                keyUrl = "https://studio.nebius.com/"
            ),
            CompressionProviderPreset(
                id = "huggingface",
                label = "Hugging Face Inference (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://router.huggingface.co/v1",
                modelName = "meta-llama/llama-3.1-8b-instruct",
                freeTier = true,
                keyUrl = "https://huggingface.co/settings/tokens"
            ),
            CompressionProviderPreset(
                id = "scaleway",
                label = "Scaleway Generative APIs (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.scaleway.ai/v1",
                modelName = "llama-3.1-8b-instruct",
                freeTier = true,
                keyUrl = "https://console.scaleway.com/"
            ),
            CompressionProviderPreset(
                id = "hyperbolic",
                label = "Hyperbolic (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.hyperbolic.xyz/v1",
                modelName = "deepseek-ai/DeepSeek-V3",
                freeTier = true,
                keyUrl = "https://app.hyperbolic.xyz/"
            ),
            // r180: Cloudflare Workers AI, the last name on his free-tier list. Its endpoint embeds the
            // account id, which this app has no field for, so the preset ships as a template: the user pastes
            // their account id over `{account_id}` in the base URL. Until they do, `failoverChain` skips it
            // rather than sending a request to a host that cannot exist.
            CompressionProviderPreset(
                id = "cloudflare-ai",
                label = "Cloudflare Workers AI (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1",
                modelName = "@cf/meta/llama-3.1-8b-instruct",
                freeTier = true,
                keyUrl = "https://dash.cloudflare.com/profile/api-tokens"
            ),
            CompressionProviderPreset(
                id = "glm",
                label = "Z.ai GLM (free tier)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.z.ai/api/paas/v4",
                modelName = "glm-4.5-flash",
                freeTier = true,
                keyUrl = "https://z.ai/manage-apikey/apikey-list"
            ),
            CompressionProviderPreset(
                id = "qwen",
                label = "Qwen / DashScope (free quota)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1",
                modelName = "qwen-plus",
                freeTier = true,
                keyUrl = "https://bailian.console.alibabacloud.com/"
            ),
            CompressionProviderPreset(
                id = "together-free",
                label = "Together AI (free models)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.together.xyz/v1",
                modelName = "meta-llama/Llama-3.3-70B-Instruct-Turbo-Free",
                freeTier = true,
                keyUrl = "https://api.together.ai/settings/api-keys"
            ),
            CompressionProviderPreset(
                id = "ollama",
                label = "Ollama on this device (free)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "http://127.0.0.1:11434/v1",
                modelName = "llama3.2",
                freeTier = true,
                keyUrl = "https://ollama.com/download"
            ),
            CompressionProviderPreset(
                id = "lmstudio",
                label = "LM Studio on your network (free)",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "http://127.0.0.1:1234/v1",
                modelName = "local-model",
                freeTier = true,
                keyUrl = "https://lmstudio.ai/"
            ),
            // ---- paid -------------------------------------------------------------------------------
            CompressionProviderPreset(
                id = "kilo",
                label = "Kilo AI",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.kilo.ai/api/gateway",
                modelName = "kilo/auto",
                keyUrl = "https://kilo.ai/"
            ),
            CompressionProviderPreset(
                id = "openai",
                label = "OpenAI",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.openai.com/v1",
                modelName = "gpt-4o-mini",
                keyUrl = "https://platform.openai.com/api-keys"
            ),
            CompressionProviderPreset(
                id = "anthropic",
                label = "Anthropic",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.anthropic.com/v1",
                modelName = "claude-3-5-haiku-latest",
                keyUrl = "https://console.anthropic.com/settings/keys"
            ),
            CompressionProviderPreset(
                id = "deepseek",
                label = "DeepSeek",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.deepseek.com/v1",
                modelName = "deepseek-chat",
                keyUrl = "https://platform.deepseek.com/api_keys"
            ),
            CompressionProviderPreset(
                id = "xai",
                label = "xAI Grok",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.x.ai/v1",
                modelName = "grok-3-mini",
                keyUrl = "https://console.x.ai/"
            ),
            CompressionProviderPreset(
                id = "nvidia",
                label = "NVIDIA NIM",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://integrate.api.nvidia.com/v1",
                modelName = "meta/llama-3.1-70b-instruct",
                keyUrl = "https://build.nvidia.com/"
            ),
            CompressionProviderPreset(
                id = "perplexity",
                label = "Perplexity",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.perplexity.ai",
                modelName = "sonar",
                keyUrl = "https://www.perplexity.ai/settings/api"
            ),
            CompressionProviderPreset(
                id = "moonshot",
                label = "Moonshot Kimi",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.moonshot.ai/v1",
                modelName = "moonshot-v1-8k",
                keyUrl = "https://platform.moonshot.ai/console/api-keys"
            ),
            CompressionProviderPreset(
                id = "deepinfra",
                label = "DeepInfra",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.deepinfra.com/v1/openai",
                modelName = "meta-llama/Llama-3.3-70B-Instruct",
                keyUrl = "https://deepinfra.com/dash/api_keys"
            ),
            CompressionProviderPreset(
                id = "fireworks",
                label = "Fireworks AI",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.fireworks.ai/inference/v1",
                modelName = "accounts/fireworks/models/llama-v3p3-70b-instruct",
                keyUrl = "https://fireworks.ai/account/api-keys"
            ),
            CompressionProviderPreset(
                id = "cohere",
                label = "Cohere",
                summarizationMode = SummarizationMode.EXTERNAL_API,
                providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://api.cohere.ai/compatibility/v1",
                modelName = "command-r-plus-08-2024",
                keyUrl = "https://dashboard.cohere.com/api-keys"
            ),
            // ---- keyless ---------------------------------------------------------------------------
            CompressionProviderPreset(
                id = "web-tab",
                label = "Cookie-Safe Web-Tab AI",
                summarizationMode = SummarizationMode.WEB_TAB_SUMMARIZER
            )
        )

        /** The presets a user who will not pay can start on. */
        val FREE_PRESETS = PRESETS.filter { it.freeTier }

        /** The host of a base URL, lowercased, or "" when it does not parse. */
        fun hostOf(baseUrl: String): String =
            runCatching { java.net.URI(baseUrl.trim().trimEnd('/')).host.orEmpty() }.getOrDefault("").lowercase()

        /**
         * r185: whether a host is the phone itself rather than somewhere a request could be billed.
         *
         * One rule, two callers: free-only mode allows these outright, and the failover chain keeps one even with
         * no key. They used to be two copies of the same list, which is a bug waiting for the first host added to
         * only one of them.
         *
         * `10.0.2.2` is not decoration: it is how an emulator reaches a server on the developer's own machine, and
         * an Ollama or LM Studio listening there costs nothing. Refusing it in free-only mode would block the exact
         * setup the mode exists for. The whole `127.0.0.0/8` range is loopback, not just `.0.1`.
         */
        fun isOnDeviceHost(host: String): Boolean {
            val h = host.trim().lowercase()
            if (h.isEmpty()) return false
            return h == "localhost" || h == "::1" || h == "[::1]" || h == "10.0.2.2" ||
                h.startsWith("127.") || h.endsWith(".local") || h.endsWith(".localhost")
        }

        /**
         * Why a request to [baseUrl] must not be sent while free-only mode is on, or null when it may be.
         *
         * r156: the mode is a promise about money, so it is decided in one place and answered before the
         * request leaves the app. Three things are allowed: anything on the device or the loopback (Ollama and
         * LM Studio cost nothing and are the point of the mode), a preset this build marks `freeTier`, and
         * anything at all when the mode is off. A base URL that matches no preset is refused rather than
         * allowed, because a custom endpoint is an unknown price and the mode exists to stop the unknown.
         */
        /**
         * r334: the rule free-only mode actually applies, as the sentence the switch shows.
         *
         * The switch used to say "refuses a provider that is not free", which is one of the three rules
         * [freeOnlyRefusal] applies and not the surprising one: an endpoint that matches no preset is refused
         * too, because its price is unknown. The sentence lives next to the rule so the two cannot drift, and a
         * test asserts both.
         */
        fun freeOnlyRuleSentence(): String =
            "Refuses to send a request to a provider that is not free: a model on this device (localhost, " +
                "127.x, 10.0.2.2, .local) is always allowed, a preset marked free tier is allowed, and an " +
                "endpoint that matches no preset is refused because its price is unknown."

        fun freeOnlyRefusal(baseUrl: String, freeOnly: Boolean): String? {
            if (!freeOnly) return null
            val trimmed = baseUrl.trim().trimEnd('/')
            // A blank base URL is the more specific error and is reported before this one is asked.
            if (trimmed.isBlank()) return null
            val host = hostOf(trimmed)
            if (isOnDeviceHost(host)) return null
            val preset = PRESETS.firstOrNull {
                it.baseUrl.trim().trimEnd('/').equals(trimmed, ignoreCase = true)
            }
            if (preset != null && preset.freeTier) return null
            val name = preset?.label ?: host.ifBlank { trimmed }
            return "Free-only mode is on, and " + name + " is not a free provider. Pick a free provider in " +
                "Settings, or turn free-only mode off to send this request."
        }


        /**
         * r181: whether a configured endpoint is still an unfinished template — a base URL with `{placeholder}`.
         *
         * `failoverChain` skips these (r180), so a user whose only provider is an unfilled Cloudflare template gets
         * an empty chain. Without this the message they read is "add a provider", when they have one and what it
         * needs is one value pasted into it.
         */
        fun hasUnfinishedPlaceholder(settings: CompressionSettings): Boolean {
            val urls = buildList {
                add(settings.baseUrl)
                settings.apiProfiles.filter { it.enabled }.forEach { add(it.baseUrl) }
            }
            return urls.any { url -> url.contains("{") || url.contains("}") }
        }

        /**
         * r178: how many configured providers free-only mode keeps out of the chain.
         *
         * The chain silently omits them, which is right for the request and wrong for the message the user reads
         * when everything fails: "every provider refused" is not true if a paid one was never asked.
         */
        fun freeOnlySkippedCount(settings: CompressionSettings): Int {
            if (!settings.freeOnlyMode) return 0
            val candidates = buildList {
                add(settings.baseUrl)
                settings.apiProfiles.filter { it.enabled }.forEach { add(it.baseUrl) }
            }
            return candidates.count { freeOnlyRefusal(it, settings.freeOnlyMode) != null }
        }

        /**
         * The endpoints a request may be sent to, in the order they will be tried.
         *
         * The active endpoint comes first — the one the user is looking at in Settings — then every enabled
         * profile **in the order they are listed**. r188: this comment said "in priority order" and there is no
         * priority field on [ApiProfile]; the order a user sees in Settings is the order a request walks, which is
         * the truth worth writing down. An endpoint is offered once: a profile that repeats the active one adds
         * nothing, and two profiles on the same base URL and model are the same place to send a request.
         * Nothing that free-only mode refuses is offered, and a keyed endpoint with no key is skipped rather
         * than tried and refused (a local one needs no key, so it is kept).
         */
        fun failoverChain(settings: CompressionSettings): List<ProviderEndpoint> {
            val seen = mutableSetOf<String>()
            fun keyOf(baseUrl: String, model: String) = baseUrl.trim().trimEnd('/').lowercase() + "|" + model.trim().lowercase()
            val chain = mutableListOf<ProviderEndpoint>()
            fun offer(endpoint: ProviderEndpoint) {
                val base = endpoint.baseUrl.trim()
                if (base.isBlank()) return
                // r180: a base URL that still carries a `{placeholder}` was never finished by the user. Sending to
                // it would be a request to a host that does not exist, so it is skipped exactly like a keyless
                // remote endpoint — the provider stays configured and starts working the moment the placeholder is
                // filled in.
                if (base.contains("{") || base.contains("}")) return
                if (freeOnlyRefusal(base, settings.freeOnlyMode) != null) return
                // r185: the same rule free-only mode asks, not a second copy of the host list. These two used to
                // be written out twice, and a host added to one would have been silently missing from the other.
                if (endpoint.apiKey.isBlank() && !isOnDeviceHost(hostOf(base))) return
                if (!seen.add(keyOf(base, endpoint.modelName))) return
                chain += endpoint
            }
            val activePreset = PRESETS.firstOrNull {
                it.baseUrl.trim().trimEnd('/').equals(settings.baseUrl.trim().trimEnd('/'), ignoreCase = true)
            }
            offer(
                ProviderEndpoint(
                    label = activePreset?.label ?: settings.baseUrl.trim().trimEnd('/'),
                    baseUrl = settings.baseUrl,
                    apiKey = settings.apiKey,
                    modelName = settings.modelName,
                    providerFormat = settings.providerFormat
                )
            )
            settings.apiProfiles.filter { it.enabled }.forEach { profile ->
                val preset = presetById(profile.providerId)
                offer(
                    ProviderEndpoint(
                        label = profile.name.ifBlank { preset?.label ?: profile.baseUrl },
                        baseUrl = profile.baseUrl,
                        apiKey = profile.apiKey,
                        modelName = profile.modelName,
                        providerFormat = profile.providerFormat
                    )
                )
            }
            return chain
        }
        /**
         * The menu a user chooses a provider from, grouped by whether they can start on it without paying.
         *
         * r155: the free-tier flag added in r154 is only worth having if the screen a user meets first asks it.
         * The order inside each group is [PRESETS] order, and the keyless web-tab mode stays last in both modes
         * because it is the one option that needs no key at all, so free-only mode must not hide it.
         */
        fun addProviderMenu(freeOnly: Boolean = false): List<PresetMenuEntry> {
            val free = PRESETS.filter { it.freeTier }
            val paid = PRESETS.filter { !it.freeTier && it.summarizationMode == SummarizationMode.EXTERNAL_API }
            val keyless = PRESETS.filter { it.summarizationMode != SummarizationMode.EXTERNAL_API }
            return buildList {
                add(PresetMenuEntry.Heading("Free to start \u00b7 no card needed"))
                free.forEach { add(PresetMenuEntry.Provider(it)) }
                if (!freeOnly) {
                    add(PresetMenuEntry.Heading("Paid \u00b7 needs a funded key"))
                    paid.forEach { add(PresetMenuEntry.Provider(it)) }
                }
                keyless.forEach { add(PresetMenuEntry.Provider(it)) }
            }
        }
    }
}

/**
 * Persists real AI summarization preferences (Cookie-Safe Web-Tab AI or External AI API
 * with CookieJar.NO_COOKIES) in [EncryptedSharedPreferences] backed by Android Keystore [MasterKey].
 */
class CompressionSettingsRepository(appContext: Context) {

    private val encryptedPrefs: SharedPreferences? = createEncryptedPrefsOrNull(appContext)
    private val fallbackPrefs: SharedPreferences =
        appContext.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
    private val prefs: SharedPreferences = encryptedPrefs ?: fallbackPrefs

    /**
     * False when the Android Keystore is unavailable (seen after some backup restores and on a few
     * OEM builds). The API key is then held in memory for this session only and never written to
     * disk, rather than being quietly written in the clear.
     */
    val secureStorageAvailable: Boolean get() = encryptedPrefs != null

    @Volatile
    private var inMemoryApiKey: String = ""

    private val _settings = MutableStateFlow(
        runCatching { readFromPrefs() }.getOrDefault(CompressionSettings())
    )
    val settings: StateFlow<CompressionSettings> = _settings.asStateFlow()

    fun getCurrent(): CompressionSettings = _settings.value

    fun saveSettings(updated: CompressionSettings) {
        val sanitized = sanitizeSettings(updated)

        val keyForDisk = if (encryptedPrefs != null) {
            sanitized.apiKey
        } else {
            inMemoryApiKey = sanitized.apiKey
            ""
        }

        prefs.edit()
            .putString(KEY_SUMMARIZATION_MODE, sanitized.summarizationMode.name)
            .putString(KEY_SUMMARIZER_TAB_ID, sanitized.summarizerTabId)
            .putString(KEY_EXTRACTION_MODE, sanitized.extractionMode.name)
            .putString(KEY_PROVIDER_FORMAT, sanitized.providerFormat.name)
            .putString(KEY_BASE_URL, sanitized.baseUrl)
            .putString(KEY_API_KEY, keyForDisk)
            .putString(KEY_MODEL_NAME, sanitized.modelName)
            .putInt(KEY_CHUNK_SIZE, sanitized.chunkSizeChars)
            .putInt(KEY_TARGET_BUDGET_CHARS, sanitized.targetBudgetChars)
            .putBoolean(KEY_AUTO_CONTINUE_SAME_PROVIDER, sanitized.autoContinueSameProvider)
            .putBoolean(KEY_FREE_ONLY_MODE, sanitized.freeOnlyMode)
            .putBoolean(KEY_TOOL_CALLING_ENABLED, sanitized.toolCallingEnabled)
            .putBoolean(KEY_IN_PAGE_TOOLS_ENABLED, sanitized.inPageToolsEnabled)
            .putBoolean(KEY_IN_PAGE_TOOL_FULL_URL_ENABLED, sanitized.inPageToolFullUrlEnabled)
            .putString(KEY_MCP_SERVER_URL, sanitized.mcpServerUrl)
            .putString(KEY_MCP_TRANSPORT, sanitized.mcpTransport)
            .putInt(KEY_VERBATIM_TAIL_TURNS, sanitized.verbatimTailTurns)
            .putString(KEY_API_PROFILES, serializeApiProfiles(sanitized.apiProfiles))
            .apply()

        _settings.value = sanitized
    }

    fun resetDefaults() {
        saveSettings(CompressionSettings())
    }

    private fun readFromPrefs(): CompressionSettings {
        val modeName = prefs.getString(
            KEY_SUMMARIZATION_MODE,
            SummarizationMode.WEB_TAB_SUMMARIZER.name
        )
        val parsedMode = SummarizationMode.entries.firstOrNull { it.name == modeName }
            ?: SummarizationMode.WEB_TAB_SUMMARIZER
        val summarizerTabId = prefs.getString(
            KEY_SUMMARIZER_TAB_ID,
            CompressionSettings.DEFAULT_SUMMARIZER_TAB_ID
        ).orEmpty().ifBlank { CompressionSettings.DEFAULT_SUMMARIZER_TAB_ID }

        val extractionModeName = prefs.getString(
            KEY_EXTRACTION_MODE,
            ExtractionMode.MANUAL_SCROLL.name
        )
        val extractionMode = ExtractionMode.entries.firstOrNull { it.name == extractionModeName }
            ?: ExtractionMode.MANUAL_SCROLL

        val formatName = prefs.getString(KEY_PROVIDER_FORMAT, LlmProviderFormat.OPENAI_COMPATIBLE.name)
        val format = LlmProviderFormat.entries.firstOrNull { it.name == formatName }
            ?: LlmProviderFormat.OPENAI_COMPATIBLE
        val baseUrl = prefs.getString(KEY_BASE_URL, format.defaultBaseUrl).orEmpty()
            .ifBlank { format.defaultBaseUrl }
        val apiKey = if (encryptedPrefs != null) {
            prefs.getString(KEY_API_KEY, "").orEmpty()
        } else {
            inMemoryApiKey
        }
        val modelName = prefs.getString(KEY_MODEL_NAME, format.defaultModel).orEmpty()
            .ifBlank { format.defaultModel }
        val chunkSize = prefs.getInt(KEY_CHUNK_SIZE, CompressionSettings.DEFAULT_CHUNK_SIZE_CHARS)
        val targetBudgetChars = prefs.getInt(
            KEY_TARGET_BUDGET_CHARS,
            CompressionSettings.DEFAULT_TARGET_BUDGET_CHARS
        )
        val autoContinueSameProvider = prefs.getBoolean(KEY_AUTO_CONTINUE_SAME_PROVIDER, true)
        val freeOnlyMode = prefs.getBoolean(KEY_FREE_ONLY_MODE, false)
        val toolCallingEnabled = prefs.getBoolean(KEY_TOOL_CALLING_ENABLED, false)
        val inPageToolsEnabled = prefs.getBoolean(KEY_IN_PAGE_TOOLS_ENABLED, false)
        val inPageToolFullUrlEnabled = prefs.getBoolean(KEY_IN_PAGE_TOOL_FULL_URL_ENABLED, false)
        val mcpServerUrl = prefs.getString(KEY_MCP_SERVER_URL, "").orEmpty()
        val mcpTransport = prefs.getString(KEY_MCP_TRANSPORT, "streamable-http").orEmpty()
        val verbatimTailTurns = prefs.getInt(
            KEY_VERBATIM_TAIL_TURNS,
            CompressionSettings.DEFAULT_VERBATIM_TAIL_TURNS
        )
        val apiProfiles = deserializeApiProfiles(prefs.getString(KEY_API_PROFILES, null))

        return sanitizeSettings(
            CompressionSettings(
                summarizationMode = parsedMode,
                summarizerTabId = summarizerTabId,
                extractionMode = extractionMode,
                providerFormat = format,
                baseUrl = baseUrl,
                apiKey = apiKey,
                modelName = modelName,
                chunkSizeChars = chunkSize,
                targetBudgetChars = targetBudgetChars,
                autoContinueSameProvider = autoContinueSameProvider,
                freeOnlyMode = freeOnlyMode,
                toolCallingEnabled = toolCallingEnabled,
                inPageToolsEnabled = inPageToolsEnabled,
                inPageToolFullUrlEnabled = inPageToolFullUrlEnabled,
                mcpServerUrl = mcpServerUrl,
                mcpTransport = mcpTransport,
                verbatimTailTurns = verbatimTailTurns,
                apiProfiles = apiProfiles
            )
        )
    }

    private fun sanitizeSettings(updated: CompressionSettings): CompressionSettings {
        return updated.copy(
            summarizerTabId = updated.summarizerTabId.trim()
                .ifBlank { CompressionSettings.DEFAULT_SUMMARIZER_TAB_ID },
            baseUrl = updated.baseUrl.trim().trimEnd('/').ifBlank { updated.providerFormat.defaultBaseUrl },
            apiKey = updated.apiKey.trim(),
            modelName = updated.modelName.trim().ifBlank { updated.providerFormat.defaultModel },
            chunkSizeChars = updated.chunkSizeChars.coerceIn(
                CompressionSettings.MIN_CHUNK_SIZE_CHARS,
                CompressionSettings.MAX_CHUNK_SIZE_CHARS
            ),
            targetBudgetChars = updated.targetBudgetChars.coerceIn(
                CompressionSettings.MIN_TARGET_BUDGET_CHARS,
                CompressionSettings.MAX_TARGET_BUDGET_CHARS
            ),
            verbatimTailTurns = updated.verbatimTailTurns.coerceIn(
                CompressionSettings.MIN_VERBATIM_TAIL_TURNS,
                CompressionSettings.MAX_VERBATIM_TAIL_TURNS
            )
        )
    }

    /**
     * Returns null when secure storage cannot be opened. There is deliberately no plaintext
     * fallback: writing the API key in the clear because the Keystore failed would be a silent
     * downgrade, and a file that is sometimes encrypted and sometimes not is worse than either.
     */
    private fun createEncryptedPrefsOrNull(context: Context): SharedPreferences? {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            ).also { candidate ->
                // Force a read now so a corrupt or unreadable file surfaces here, not later.
                candidate.all
            }
        } catch (e: Exception) {
            android.util.Log.w(
                "CompressionSettings",
                "Encrypted settings unavailable; the API key will not be persisted this session",
                e
            )
            null
        }
    }

    private fun serializeApiProfiles(profiles: List<ApiProfile>): String {
        val jsonArray = org.json.JSONArray()
        profiles.forEach { profile ->
            val jsonObj = org.json.JSONObject()
            jsonObj.put("id", profile.id)
            jsonObj.put("name", profile.name)
            jsonObj.put("enabled", profile.enabled)
            jsonObj.put("providerId", profile.providerId)
            jsonObj.put("providerFormat", profile.providerFormat.name)
            jsonObj.put("baseUrl", profile.baseUrl)
            jsonObj.put("apiKey", profile.apiKey)
            jsonObj.put("modelName", profile.modelName)
            jsonArray.put(jsonObj)
        }
        return jsonArray.toString()
    }

    private fun deserializeApiProfiles(raw: String?): List<ApiProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val jsonArray = org.json.JSONArray(raw)
            val profiles = mutableListOf<ApiProfile>()
            for (i in 0 until jsonArray.length()) {
                val jsonObj = jsonArray.getJSONObject(i)
                val formatName = jsonObj.optString("providerFormat", LlmProviderFormat.OPENAI_COMPATIBLE.name)
                val format = LlmProviderFormat.entries.firstOrNull { it.name == formatName }
                    ?: LlmProviderFormat.OPENAI_COMPATIBLE
                profiles.add(
                    ApiProfile(
                        id = jsonObj.optString("id", java.util.UUID.randomUUID().toString()),
                        name = jsonObj.optString("name", ""),
                        enabled = jsonObj.optBoolean("enabled", true),
                        providerId = jsonObj.optString("providerId", ""),
                        providerFormat = format,
                        baseUrl = jsonObj.optString("baseUrl", ""),
                        apiKey = jsonObj.optString("apiKey", ""),
                        modelName = jsonObj.optString("modelName", "")
                    )
                )
            }
            profiles
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val PREFS_NAME = "compression_settings_encrypted"

        /** Holds every setting except the API key, for when the Keystore is unavailable. */
        private const val FALLBACK_PREFS_NAME = "compression_settings_no_secrets"
        private const val KEY_SUMMARIZATION_MODE = "summarization_mode"
        private const val KEY_SUMMARIZER_TAB_ID = "summarizer_tab_id"
        private const val KEY_EXTRACTION_MODE = "extraction_mode"
        private const val KEY_PROVIDER_FORMAT = "provider_format"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_MODEL_NAME = "model_name"
        private const val KEY_CHUNK_SIZE = "chunk_size_chars"
        private const val KEY_TARGET_BUDGET_CHARS = "target_budget_chars"
        private const val KEY_AUTO_CONTINUE_SAME_PROVIDER = "auto_continue_same_provider"
        private const val KEY_FREE_ONLY_MODE = "free_only_mode"
        private const val KEY_TOOL_CALLING_ENABLED = "tool_calling_enabled"
        private const val KEY_IN_PAGE_TOOLS_ENABLED = "in_page_tools_enabled"
        private const val KEY_IN_PAGE_TOOL_FULL_URL_ENABLED = "in_page_tool_full_url_enabled"
        private const val KEY_MCP_SERVER_URL = "mcp_server_url"
        private const val KEY_MCP_TRANSPORT = "mcp_transport"
        private const val KEY_VERBATIM_TAIL_TURNS = "verbatim_tail_turns"
        private const val KEY_API_PROFILES = "api_profiles"
    }
}
