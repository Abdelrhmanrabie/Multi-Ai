package com.multiai.browser

import com.multiai.browser.scraper.McpInstallPlan
import com.multiai.browser.scraper.McpMarketCatalog
import com.multiai.browser.scraper.McpMarketEntry
import com.multiai.browser.scraper.McpMarketInstall
import com.multiai.browser.scraper.McpMarketLine
import com.multiai.browser.scraper.McpTransportKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * R05b: the marketplace document and the install decision, without a network.
 *
 * The catalog is data from outside the app, so the tests are about what a bad document does (a skipped
 * entry, a named error) and what an install writes (a URL and a transport, nothing else). The one thing
 * these tests deliberately do not do is prove the fetch: that is four lines over OkHttp and it needs a
 * server, exactly like the MCP transports.
 *
 * Every test would have failed before this round: none of these types existed.
 */
class McpMarketTest {

    private val catalogUrl = "https://market.example.com/servers.json"

    private fun remoteEntry(
        id: String = "search",
        name: String = "Search server",
        endpoint: String? = "https://search.example.com/mcp",
        connectionType: String = McpMarketEntry.CONNECTION_STREAMABLE_HTTP
    ) = McpMarketEntry(
        id = id,
        name = name,
        type = McpMarketEntry.TYPE_REMOTE,
        endpoint = endpoint,
        connectionType = connectionType
    )

    @Test
    fun aListIsParsedInBothDocumentShapesAndAnEntryKeepsItsFields() {
        val wrapped = """
            {"servers":[
              {"id":"search","name":"Search server","description":"Searches","author":"acme",
               "version":"1.2","repoUrl":"https://github.com/acme/search",
               "type":"remote","endpoint":"https://search.example.com/mcp","connectionType":"sse"}
            ]}
        """.trimIndent()
        val bare = """[{"id":"wiki","name":"Wiki","type":"remote","endpoint":"https://wiki.example.com/mcp"}]"""

        val fromObject = McpMarketCatalog.parse(wrapped)
        assertEquals(1, fromObject.size)
        assertEquals("search", fromObject[0].id)
        assertEquals("acme", fromObject[0].author)
        assertEquals("1.2", fromObject[0].version)
        assertTrue(fromObject[0].isRemote)
        assertEquals(McpTransportKind.SSE, fromObject[0].transport)

        val fromArray = McpMarketCatalog.parse(bare)
        assertEquals(1, fromArray.size)
        assertEquals(McpTransportKind.STREAMABLE_HTTP, fromArray[0].transport)
    }

    @Test
    fun anEntryWithNoIdOrNoNameIsSkippedRatherThanGuessed() {
        val raw = """{"servers":[
            {"id":"","name":"No id"},
            {"id":"no-name"},
            {"id":"ok","name":"Kept"}
        ]}"""

        val entries = McpMarketCatalog.parse(raw)

        assertEquals(1, entries.size)
        assertEquals("ok", entries[0].id)
    }

    @Test
    fun aDocumentThatIsNotAListIsAnErrorTheScreenCanShow() {
        try {
            McpMarketCatalog.parse("hello")
            fail("text that is not JSON must not parse as an empty list")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("must be an array of servers"))
        }
        try {
            McpMarketCatalog.parse("{}")
            fail("an object with no servers array must say so")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("no \"servers\" array"))
        }
    }

    @Test
    fun aRemoteEntryInstallsAsAUrlAndATransportAndNothingElse() {
        val plan = McpMarketInstall.plan(remoteEntry(connectionType = McpMarketEntry.CONNECTION_SSE))

        assertTrue(plan is McpInstallPlan.Installable)
        val config = (plan as McpInstallPlan.Installable).config
        assertEquals("https://search.example.com/mcp", config.url)
        assertEquals(McpTransportKind.SSE, config.transport)
        assertEquals("Search server", config.name)
    }

    @Test
    fun aRemoteEntryWithNoEndpointOrABadSchemeIsRefusedByName() {
        val missing = McpMarketInstall.plan(remoteEntry(endpoint = null))
        assertTrue(missing is McpInstallPlan.Refused)
        assertTrue((missing as McpInstallPlan.Refused).reason.contains("no endpoint"))

        val badScheme = McpMarketInstall.plan(remoteEntry(endpoint = "ftp://search.example.com/mcp"))
        assertTrue(badScheme is McpInstallPlan.Refused)
        assertTrue((badScheme as McpInstallPlan.Refused).reason.contains("http or https"))
    }

    @Test
    fun aLocalEntryIsRefusedWithTheStdioSentenceRatherThanInstalled() {
        val local = McpMarketEntry(id = "pkg", name = "Local package", type = McpMarketEntry.TYPE_LOCAL)

        val plan = McpMarketInstall.plan(local)

        assertTrue(plan is McpInstallPlan.Refused)
        assertTrue((plan as McpInstallPlan.Refused).reason.contains("not supported in this build yet"))
        assertTrue(plan.reason.contains("native library"))
    }

    @Test
    fun theLineNamesWhereTheEntryCameFromAndWhatItMayDo() {
        val line = McpMarketLine.describe(remoteEntry(), catalogUrl)

        assertTrue(line.contains("Search server"))
        assertTrue(line.contains("https://search.example.com/mcp"))
        assertTrue(line.contains("from market.example.com"))
        assertTrue(line.contains("waits for your approval"))
        assertFalse(line.contains("\n"))

        val localLine = McpMarketLine.describe(
            McpMarketEntry(id = "pkg", name = "Local package", type = McpMarketEntry.TYPE_LOCAL),
            catalogUrl
        )
        assertTrue(localLine.contains("not supported in this build yet"))
    }

    @Test
    fun anInstalledEntryIsRecognisedByItsUrlEvenWithATrailingSlash() {
        assertTrue(McpMarketInstall.isInstalled("https://search.example.com/mcp/", remoteEntry()))
        assertFalse(McpMarketInstall.isInstalled("https://other.example.com/mcp", remoteEntry()))
        assertFalse(McpMarketInstall.isInstalled("", remoteEntry()))
    }
}
