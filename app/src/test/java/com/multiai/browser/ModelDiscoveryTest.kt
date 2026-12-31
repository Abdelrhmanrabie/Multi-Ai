package com.multiai.browser

import com.multiai.browser.scraper.ModelDiscovery
import com.multiai.browser.scraper.SupportedModelsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Model discovery, tested against the shapes a provider actually answers with rather than against the
 * constant that used to be the only "list" the app had.
 *
 * These tests would all have failed before this round: `ModelDiscovery` did not exist, and
 * `BrowserViewModel.fetchSupportedModels` returned `SupportedModelsResult.Success(listOf(configured))` —
 * the configured string echoed back, so a stub response and the constant were indistinguishable.
 *
 * Every JSON string here is a stub in the test, not a recorded response: the point is that the list comes
 * from the body, so a body the provider has not sent yet still exercises the parser.
 */
class ModelDiscoveryTest {

    @Test
    fun theOpenAiListComesFromTheResponseAndNotFromTheConfiguredConstant() {
        val raw = """
            {"object":"list","data":[
              {"id":"acme/model-a","object":"model"},
              {"id":"acme/model-b","object":"model"},
              {"id":"acme/model-a","object":"model"},
              {"id":""}
            ]}
        """.trimIndent()

        val models = ModelDiscovery.parseOpenAiModelList(raw)
        assertEquals(listOf("acme/model-a", "acme/model-b"), models)

        val resolution = ModelDiscovery.resolve(
            result = SupportedModelsResult.Success(models),
            configuredModel = "",
            fallbackModel = "kilo/auto"
        )
        assertEquals("acme/model-a", resolution.usedModel)
        assertNotEquals("kilo/auto", resolution.usedModel)
        assertTrue(resolution.fromProvider)
        assertTrue(resolution.message.contains("2 models listed"))
    }

    @Test
    fun aGatewayThatAnswersWithABareArrayOrAModelsKeyIsStillUnderstood() {
        assertEquals(
            listOf("x/one"),
            ModelDiscovery.parseOpenAiModelList("""[{"id":"x/one"}]""")
        )
        assertEquals(
            listOf("y/two"),
            ModelDiscovery.parseOpenAiModelList("""{"models":[{"id":"y/two"}]}""")
        )
    }

    @Test
    fun geminiIdsAreUnprefixedAndModelsThatCannotChatAreDropped() {
        val raw = """
            {"models":[
              {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent","countTokens"]},
              {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
              {"name":"models/gemini-2.5-pro"}
            ]}
        """.trimIndent()

        assertEquals(
            listOf("gemini-2.5-flash", "gemini-2.5-pro"),
            ModelDiscovery.parseGeminiModelList(raw)
        )
    }

    @Test
    fun aProviderThatCannotListKeepsTheConfiguredModelAndSaysWhyInOneLine() {
        val resolution = ModelDiscovery.resolve(
            result = SupportedModelsResult.Error("Model list refused (HTTP 404): not found"),
            configuredModel = "",
            fallbackModel = "kilo/auto"
        )

        assertEquals("kilo/auto", resolution.usedModel)
        assertFalse(resolution.fromProvider)
        assertTrue(resolution.models.isEmpty())
        assertEquals(
            "Model list unavailable (Model list refused (HTTP 404): not found); keeping \"kilo/auto\".",
            resolution.message
        )
        assertFalse(resolution.message.contains("\n"))
    }

    @Test
    fun aConfiguredModelIsNeverReplacedByTheList() {
        val resolution = ModelDiscovery.resolve(
            result = SupportedModelsResult.Success(listOf("acme/model-a", "acme/model-b")),
            configuredModel = "my-model",
            fallbackModel = "acme/model-a"
        )

        assertEquals("my-model", resolution.usedModel)
        assertTrue(resolution.message.contains("not among them"))
    }

    @Test
    fun anEmptyAnswerIsTreatedAsNoListRatherThanAnEmptyListToShow() {
        val resolution = ModelDiscovery.resolve(
            result = SupportedModelsResult.Success(emptyList()),
            configuredModel = "kilo/auto",
            fallbackModel = "kilo/auto"
        )

        assertEquals("kilo/auto", resolution.usedModel)
        assertFalse(resolution.fromProvider)
        assertEquals(
            "Model list unavailable (the provider listed no models); keeping \"kilo/auto\".",
            resolution.message
        )
    }
}
