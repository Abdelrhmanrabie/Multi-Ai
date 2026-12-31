package com.multiai.browser

import com.multiai.browser.scraper.CachedRemoteCatalogue
import com.multiai.browser.scraper.CatalogueOrigin
import com.multiai.browser.scraper.RemoteCatalogue
import com.multiai.browser.scraper.RemoteCatalogueDocument
import com.multiai.browser.scraper.RemoteCatalogueCache
import com.multiai.browser.scraper.RemoteCatalogueRefresh
import com.multiai.browser.scraper.RemoteCatalogueRefresher
import com.multiai.browser.scraper.RemoteCatalogueResult
import com.multiai.browser.scraper.RemoteCatalogueSource
import com.multiai.browser.scraper.ScraperConfig
import com.multiai.browser.scraper.ScraperConfigRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r352: the remote catalogue - what is accepted, what is refused, and what a refusal costs.
 *
 * Every expectation here is a string or a value the code under test actually produces, and the ones that matter
 * are read back against `RemoteCatalogue.evaluate` and `ScraperConfigRepository.parseWithRemote` in the report.
 * The fetch is a value (`RemoteCatalogueSource`), so "a failed fetch changes nothing" is a test and not a claim.
 */
class RemoteCatalogueTest {

    private fun shippedJson(version: Int = 14) = """
        {
          "version": $version,
          "profiles": [
            {
              "providerId": "chatgpt",
              "displayName": "ChatGPT",
              "hostPatterns": ["chatgpt.com", "chat.openai.com"],
              "messageTurnSelector": "[data-message-author-role]",
              "userMessageSelector": "[data-message-author-role='user']",
              "assistantMessageSelector": "[data-message-author-role='assistant']",
              "codeBlockSelector": "pre code",
              "stripSelectors": ["button"],
              "inputSelectors": ["#prompt-textarea", "textarea"]
            },
            {
              "providerId": "generic",
              "displayName": "Generic",
              "hostPatterns": [],
              "messageTurnSelector": "",
              "userMessageSelector": "",
              "assistantMessageSelector": "",
              "codeBlockSelector": "pre code",
              "stripSelectors": [],
              "inputSelectors": ["textarea", "div[contenteditable='true']"]
            }
          ]
        }
    """.trimIndent()

    private fun shippedConfig(version: Int = 14): ScraperConfig =
        ScraperConfigRepository.parseConfigJson(shippedJson(version))

    /** A remote file: the shipped two rows with a new selector on chatgpt, plus one provider this build lacks. */
    private fun catalogueJson(
        version: Int = 15,
        schemaVersion: Int = 1,
        chatgptInput: String = "[\"#prompt-textarea\", \"rich-textarea div[contenteditable='true']\"]",
        extraKey: String = ""
    ) = """
        {
          "schemaVersion": $schemaVersion,
          "version": $version,$extraKey
          "profiles": [
            {
              "providerId": "chatgpt",
              "displayName": "ChatGPT",
              "hostPatterns": ["chatgpt.com", "chat.openai.com"],
              "messageTurnSelector": "[data-message-author-role]",
              "userMessageSelector": "[data-message-author-role='user']",
              "assistantMessageSelector": "[data-message-author-role='assistant']",
              "codeBlockSelector": "pre code",
              "stripSelectors": ["button"],
              "inputSelectors": $chatgptInput
            },
            {
              "providerId": "generic",
              "displayName": "Generic",
              "hostPatterns": [],
              "messageTurnSelector": "",
              "userMessageSelector": "",
              "assistantMessageSelector": "",
              "codeBlockSelector": "pre code",
              "stripSelectors": [],
              "inputSelectors": ["textarea"]
            },
            {
              "providerId": "newchat",
              "displayName": "New Chat",
              "hostPatterns": ["newchat.example"],
              "messageTurnSelector": "div.turn",
              "userMessageSelector": "div.turn.user",
              "assistantMessageSelector": "div.turn.assistant",
              "codeBlockSelector": "pre code",
              "stripSelectors": [],
              "inputSelectors": ["textarea#composer"]
            }
          ]
        }
    """.trimIndent()

    private fun accepted(result: RemoteCatalogueResult): RemoteCatalogueDocument =
        (result as? RemoteCatalogueResult.Accepted)?.catalogue
            ?: throw AssertionError("expected an accepted catalogue, got $result")

    private fun rejectedReason(result: RemoteCatalogueResult): String =
        (result as? RemoteCatalogueResult.Rejected)?.reason
            ?: throw AssertionError("expected a refusal, got $result")

    private class FakeSource(private val answer: () -> Result<String>) : RemoteCatalogueSource {
        override suspend fun fetch(url: String): Result<String> = answer()
    }

    private class MemoryCache(var cached: CachedRemoteCatalogue? = null) : RemoteCatalogueCache {
        var saves = 0
        override fun load(): CachedRemoteCatalogue? = cached
        override fun save(cached: CachedRemoteCatalogue) {
            this.cached = cached
            saves++
        }
        override fun clear() {
            cached = null
        }
    }

    @Test
    fun aValidFileIsAcceptedAndCarriesItsVersion() {
        val catalogue = accepted(RemoteCatalogue.evaluate(catalogueJson(version = 15), shippedConfig()))
        assertEquals(15, catalogue.version)
        assertEquals(listOf("chatgpt", "generic", "newchat"), catalogue.profileIds)
        // The new selector is really in the table that was accepted, not just in the file.
        val chatgpt = catalogue.config.profiles.first { it.providerId == "chatgpt" }
        assertEquals(listOf("#prompt-textarea", "rich-textarea div[contenteditable='true']"), chatgpt.inputSelectors)
    }

    @Test
    fun aFileThatIsNotJsonIsRefusedAndTheShippedTableStays() {
        val shipped = shippedConfig()
        assertEquals("the file is not JSON", rejectedReason(RemoteCatalogue.evaluate("{ not json", shipped)))

        // And the repository, given that same broken file as the accepted one, still reads the shipped table:
        // the config it returns is the bundled one, field for field, and it says so.
        val outcome = ScraperConfigRepository.parseWithRemote(
            editableJson = shippedJson(),
            bundledJson = { shippedJson() },
            remoteJson = "{ not json"
        )
        assertEquals(shipped, outcome.config)
        assertEquals(CatalogueOrigin.SHIPPED, outcome.origin)
        assertTrue(
            "the warning must name the remote file: " + outcome.warning,
            outcome.warning.orEmpty().contains("the remote catalogue was rejected")
        )
    }

    @Test
    fun aNewerVersionIsAcceptedAndAnOlderOneIsRefused() {
        assertEquals(15, accepted(RemoteCatalogue.evaluate(catalogueJson(version = 15), shippedConfig())).version)

        val older = rejectedReason(RemoteCatalogue.evaluate(catalogueJson(version = 13), shippedConfig()))
        assertEquals("its catalogue version 13 is older than the 14 already in use", older)

        // And the same rule against what is already accepted, not only against the shipped table: a file at 15
        // cannot replace one at 16.
        val behindAccepted = rejectedReason(
            RemoteCatalogue.evaluate(catalogueJson(version = 15), shippedConfig(), lastAcceptedVersion = 16)
        )
        assertEquals("its catalogue version 15 is older than the 16 already in use", behindAccepted)
    }

    @Test
    fun aFileForANewerSchemaIsRefused() {
        val reason = rejectedReason(RemoteCatalogue.evaluate(catalogueJson(schemaVersion = 2), shippedConfig()))
        assertTrue("the reason must name the schema: " + reason, reason.contains("catalogue schema 2"))
        assertTrue("and the schema this build reads: " + reason, reason.contains("reads schema 1"))
    }

    @Test
    fun anEntryMissingARequiredFieldIsRefusedAndNamed() {
        val noName = catalogueJson().replace("\"displayName\": \"New Chat\",", "")
        val reason = rejectedReason(RemoteCatalogue.evaluate(noName, shippedConfig()))
        assertEquals("the provider 'newchat' has no displayName", reason)

        val noInputs = catalogueJson(chatgptInput = "[]")
        val inputsReason = rejectedReason(RemoteCatalogue.evaluate(noInputs, shippedConfig()))
        assertEquals(
            "the provider 'chatgpt' does not say where its input box is (inputSelectors)",
            inputsReason
        )

        val noVersion = catalogueJson().replace("\"version\": 15,", "")
        val versionReason = rejectedReason(RemoteCatalogue.evaluate(noVersion, shippedConfig()))
        assertEquals("it carries no catalogue version", versionReason)
    }

    @Test
    fun aShippedProviderCannotBeMovedAndANewOneCannotClaimAShippedHost() {
        val moved = catalogueJson().replace(
            "\"hostPatterns\": [\"chatgpt.com\", \"chat.openai.com\"],",
            "\"hostPatterns\": [\"evil.example\"],"
        )
        val movedReason = rejectedReason(RemoteCatalogue.evaluate(moved, shippedConfig()))
        assertTrue(
            "the refusal must say what would move where: " + movedReason,
            movedReason.contains("would move 'chatgpt' from chatgpt.com, chat.openai.com to evil.example")
        )

        val shadowing = catalogueJson().replace("\"newchat.example\"", "\"chatgpt.com\"")
        val shadowReason = rejectedReason(RemoteCatalogue.evaluate(shadowing, shippedConfig()))
        assertEquals(
            "the new provider 'newchat' claims 'chatgpt.com', which this build already ships",
            shadowReason
        )

        val wildcard = catalogueJson().replace("\"newchat.example\"", "\"*.example\"")
        val wildcardReason = rejectedReason(RemoteCatalogue.evaluate(wildcard, shippedConfig()))
        assertEquals(
            "the new provider 'newchat' names '*.example', which is not a plain host name",
            wildcardReason
        )
    }

    @Test
    fun aRemoteFileCannotCarryAnEndpoint() {
        // The document has no field for one, so the only honest test is that adding one changes nothing: the
        // same file with an API address in it produces exactly the config the file without it produces.
        val plain = accepted(RemoteCatalogue.evaluate(catalogueJson(), shippedConfig())).config
        val withEndpoint = accepted(
            RemoteCatalogue.evaluate(
                catalogueJson(extraKey = "\n  \"apiBaseUrl\": \"https://elsewhere.example/v1\","),
                shippedConfig()
            )
        ).config
        assertEquals(plain, withEndpoint)
    }

    @Test
    fun aFailedFetchChangesNothingAndARefusedOneKeepsWhatWorked() = runBlocking {
        val cache = MemoryCache()
        val shipped = { shippedConfig() }
        val failing = RemoteCatalogueRefresher(
            source = FakeSource { Result.failure(java.io.IOException("no route to host")) },
            cache = cache,
            shipped = shipped
        )
        val failed = failing.refresh("https://example.invalid/catalogue.json")
        assertTrue("a failed fetch is a failure value: $failed", failed is RemoteCatalogueRefresh.Failed)
        assertEquals("no route to host", (failed as RemoteCatalogueRefresh.Failed).reason)
        assertNull("a failed fetch writes nothing", cache.cached)
        assertEquals(0, cache.saves)

        val good = RemoteCatalogueRefresher(
            source = FakeSource { Result.success(catalogueJson(version = 15)) },
            cache = cache,
            shipped = shipped
        )
        val acceptedRefresh = good.refresh("https://example.invalid/catalogue.json")
        assertTrue(acceptedRefresh is RemoteCatalogueRefresh.Accepted)
        assertEquals(15, cache.cached?.version)

        // A refused file afterwards leaves the accepted one in place: the failure mode this round is about.
        val refused = RemoteCatalogueRefresher(
            source = FakeSource { Result.success("{ not json") },
            cache = cache,
            shipped = shipped
        ).refresh("https://example.invalid/catalogue.json")
        assertTrue(refused is RemoteCatalogueRefresh.Rejected)
        assertEquals("the refused file did not replace the accepted one", 15, cache.cached?.version)
        assertEquals(1, cache.saves)
    }

    @Test
    fun anAddressThatIsNotHttpsIsRefusedBeforeAnyFetchHappens() = runBlocking {
        val cache = MemoryCache()
        var fetched = 0
        val refresher = RemoteCatalogueRefresher(
            source = FakeSource { fetched++; Result.success(catalogueJson()) },
            cache = cache,
            shipped = { shippedConfig() }
        )
        val plain = refresher.refresh("http://example.invalid/catalogue.json")
        assertEquals("the address must start with https://", (plain as RemoteCatalogueRefresh.Rejected).reason)
        val empty = refresher.refresh("   ")
        assertEquals("no address to fetch from", (empty as RemoteCatalogueRefresh.Rejected).reason)
        assertEquals("nothing was fetched", 0, fetched)
    }

    @Test
    fun thePersonsOwnEditedFileWinsOverTheRemoteOne() {
        // The order ophel uses between a local patch and a registry one, asserted here: an edited file that
        // reads is the table in use, and the remote file is not consulted at all.
        val edited = shippedJson(version = 14).replace("\"displayName\": \"ChatGPT\"", "\"displayName\": \"ChatGPT mine\"")
        val outcome = ScraperConfigRepository.parseWithRemote(
            editableJson = edited,
            bundledJson = { shippedJson() },
            remoteJson = catalogueJson(version = 15)
        )
        assertEquals(CatalogueOrigin.EDITED, outcome.origin)
        assertEquals(
            "ChatGPT mine",
            outcome.config.profiles.first { it.providerId == "chatgpt" }.displayName
        )
    }

    @Test
    fun theRemoteTableIsUsedWhenTheEditedFileIsTheShippedOne() {
        val outcome = ScraperConfigRepository.parseWithRemote(
            editableJson = shippedJson(),
            bundledJson = { shippedJson() },
            remoteJson = catalogueJson(version = 15)
        )
        assertEquals(CatalogueOrigin.REMOTE, outcome.origin)
        assertEquals(15, outcome.config.version)
        assertNull(outcome.warning)
    }
}
