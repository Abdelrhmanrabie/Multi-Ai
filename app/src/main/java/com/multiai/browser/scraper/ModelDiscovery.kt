package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject

/**
 * What a provider says it can run, and which model the app will actually send.
 *
 * Why this file exists: [SupportedModelsResult] was declared in `CompressionService` and never produced.
 * The settings screen's "Fetch Supported Models" button therefore echoed the configured string back —
 * `BrowserViewModel.fetchSupportedModels` said so in its own comment — so a model a provider shipped after
 * the app was built could not be discovered from the app at all.
 *
 * Shape taken from two references, both read at the symbols named here:
 * - OmniRoute `src/lib/providerModels/bulkModelSync.ts:15` `canBulkSyncProvider` decides per provider
 *   whether asking for a list makes sense (a provider whose models are curated, or which has no listing
 *   endpoint, is not asked), and `src/lib/providerModels/autoModelSyncTrigger.ts:115`
 *   `triggerAutoModelSync` is the call site that runs discovery outside the request path.
 * - OmniAndroid `proxy/ModelSyncManager.kt:65` `syncModelsForAccount` returns `:26`
 *   `AccountModelSyncResult` instead of throwing, derives the listing URL with `:809`
 *   `deriveModelsUrlFromBase`, parses with `:669` `parseDiscoveredModelsRaw` and quotes the provider's own
 *   words with `:876` `extractErrorSnippet`. The catalog types it fills are
 *   `data/catalog/ProviderCatalogModels.kt:98` `ProviderDefinition` and `:254` `ProviderModelSpec`.
 *
 * What is deliberately *not* taken from either reference: replacing the model the user typed. Discovery
 * here reports, it does not rewrite a saved setting — [resolve] keeps the configured id and says in one
 * line why the list is not being used, so a provider that cannot list models is visible rather than silent.
 */
object ModelDiscovery {

    /**
     * The list as the provider sent it, the model that would be sent, and one line a person can read.
     *
     * [fromProvider] is false whenever the answer came from the fallback path, so a caller can tell "the
     * provider listed these" from "we kept what was configured" without parsing [message].
     */
    data class ModelResolution(
        val models: List<String>,
        val usedModel: String,
        val fromProvider: Boolean,
        val message: String
    )

    /**
     * `GET /models` on an OpenAI-compatible endpoint.
     *
     * Accepts `{"data":[{"id":…}]}` (the OpenAI shape), `{"models":[…]}` (several gateways answer this
     * way) and a bare `[{…}]` array: a gateway that answers in any of those shapes is still answering.
     * Blank ids are dropped and repeats are collapsed case-insensitively, because a picker that shows the
     * same id twice looks like a bug even when the provider sent it twice.
     */
    fun parseOpenAiModelList(rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val entries: List<JSONObject> = runCatching {
            if (trimmed.startsWith("[")) {
                val array = JSONArray(trimmed)
                (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            } else {
                val root = JSONObject(trimmed)
                val array = root.optJSONArray("data") ?: root.optJSONArray("models")
                if (array == null) {
                    emptyList()
                } else {
                    (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                }
            }
        }.getOrDefault(emptyList())
        return dedupe(
            entries.mapNotNull { entry ->
                entry.optString("id")
                    .ifBlank { entry.optString("name") }
                    .trim()
                    .takeIf { it.isNotEmpty() }
            }
        )
    }

    /**
     * `GET /v1beta/models` on the Gemini REST API.
     *
     * Gemini wraps ids as `models/<id>` and lists models that cannot answer a chat request at all
     * (embeddings), so the prefix is stripped and an entry whose `supportedGenerationMethods` is present
     * and lacks `generateContent` is dropped. An entry that omits the field is kept: refusing to show a
     * model because a field was missing would hide real models from the picker.
     */
    fun parseGeminiModelList(rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val entries: List<JSONObject> = runCatching {
            val array = JSONObject(trimmed).optJSONArray("models") ?: JSONArray()
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        }.getOrDefault(emptyList())
        return dedupe(
            entries.mapNotNull { entry ->
                val methods = entry.optJSONArray("supportedGenerationMethods")
                if (methods != null) {
                    var canGenerate = false
                    for (index in 0 until methods.length()) {
                        if (methods.optString(index).equals("generateContent", ignoreCase = true)) {
                            canGenerate = true
                        }
                    }
                    if (!canGenerate) return@mapNotNull null
                }
                entry.optString("name")
                    .removePrefix("models/")
                    .trim()
                    .takeIf { it.isNotEmpty() }
            }
        )
    }

    /**
     * Turns a provider answer into the model the app would send, plus the line the settings screen shows.
     *
     * The three honest outcomes, and why each is written the way it is:
     * - the provider listed models and the configured id is one of them: report the count, keep the id;
     * - the provider listed models and the configured id is not one of them: keep the typed id and say so.
     *   Silently switching to the first entry would be the same class of bug as the Settings Save that
     *   reset fields the user never touched (r237);
     * - the provider could not list (or listed nothing): keep the configured id, or the preset's model when
     *   nothing is configured, and say in one line what the provider said.
     */
    fun resolve(
        result: SupportedModelsResult,
        configuredModel: String,
        fallbackModel: String
    ): ModelResolution {
        val configured = configuredModel.trim()
        val fallback = fallbackModel.trim()
        return when (result) {
            is SupportedModelsResult.Success -> {
                val models = result.models
                val configuredIsListed = configured.isNotEmpty() &&
                    models.any { it.equals(configured, ignoreCase = true) }
                val used = when {
                    configured.isNotEmpty() -> configured
                    models.isNotEmpty() -> models.first()
                    else -> fallback
                }
                val message = when {
                    models.isEmpty() -> keeping(used, "the provider listed no models")
                    configured.isEmpty() -> models.size.toString() +
                        " models listed; no model is set, so \"" + used + "\" would be sent."
                    configuredIsListed -> models.size.toString() +
                        " models listed; \"" + used + "\" is one of them."
                    else -> models.size.toString() +
                        " models listed; \"" + configured + "\" is not among them, so it is kept as typed."
                }
                ModelResolution(
                    models = models,
                    usedModel = used,
                    fromProvider = models.isNotEmpty(),
                    message = message
                )
            }
            is SupportedModelsResult.Error -> {
                val kept = if (configured.isNotEmpty()) configured else fallback
                ModelResolution(
                    models = emptyList(),
                    usedModel = kept,
                    fromProvider = false,
                    message = keeping(kept, result.message)
                )
            }
        }
    }

    /** The one line the settings screen shows when the list is not being used. Never multi-line. */
    private fun keeping(kept: String, reason: String): String {
        val cleanedReason = reason.replace("\n", " ").replace("\r", " ").trim()
        return if (kept.isEmpty()) {
            "Model list unavailable ($cleanedReason)."
        } else {
            "Model list unavailable ($cleanedReason); keeping \"$kept\"."
        }
    }

    private fun dedupe(models: List<String>): List<String> {
        val seen = HashSet<String>()
        val unique = ArrayList<String>(models.size)
        for (model in models) {
            if (seen.add(model.lowercase())) {
                unique.add(model)
            }
        }
        return unique
    }
}
