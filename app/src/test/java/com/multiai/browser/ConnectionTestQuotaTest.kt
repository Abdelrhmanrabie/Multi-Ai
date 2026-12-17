package com.multiai.browser

import com.multiai.browser.data.settings.CompressionSettings
import com.multiai.browser.data.settings.LlmProviderFormat
import com.multiai.browser.data.settings.ProviderCooldowns
import com.multiai.browser.data.settings.SummarizationMode
import com.multiai.browser.scraper.CompressionService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * The Test button in Settings is a request to a provider like any other.
 *
 * r161: it was the one path a user drives by hand whose result was thrown away, so the provider status list could
 * disagree with the button that had just been pressed.
 *
 * Served by a bare ServerSocket writing HTTP/1.1 by hand: MockWebServer is not on this module's test classpath and
 * cannot be added while the build runs offline, and com.sun.net.httpserver is not in android.jar.
 */
class ConnectionTestQuotaTest {

    private lateinit var socket: ServerSocket
    private var status = 200
    private var body = ""
    private var retryAfter: String? = null
    private var baseUrl = ""

    @Before
    fun setUp() {
        socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        baseUrl = "http://127.0.0.1:${socket.localPort}/v1"
        val localStatus = { status }
        val localBody = { body }
        val localRetry = { retryAfter }
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching {
                    client.use {
                        val reader = it.getInputStream().bufferedReader()
                        var line = reader.readLine()
                        var contentLength = 0
                        while (line != null && line.isNotEmpty()) {
                            if (line.lowercase().startsWith("content-length:")) {
                                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                            line = reader.readLine()
                        }
                        repeat(contentLength) { reader.read() }
                        val payload = localBody().toByteArray()
                        val code = localStatus()
                        val head = buildString {
                            append("HTTP/1.1 $code ").append(if (code in 200..299) "OK" else "Error").append("\r\n")
                            append("Content-Type: application/json\r\n")
                            append("Content-Length: ").append(payload.size).append("\r\n")
                            localRetry()?.let { append("Retry-After: ").append(it).append("\r\n") }
                            append("Connection: close\r\n\r\n")
                        }
                        it.getOutputStream().write(head.toByteArray())
                        it.getOutputStream().write(payload)
                        it.getOutputStream().flush()
                    }
                }
            }
        }
    }

    @After
    fun tearDown() {
        runCatching { socket.close() }
    }

    private fun settings() = CompressionSettings(
        summarizationMode = SummarizationMode.EXTERNAL_API,
        providerFormat = LlmProviderFormat.OPENAI_COMPATIBLE,
        baseUrl = baseUrl,
        apiKey = "test-key",
        modelName = "test-model"
    )

    private fun serviceWith(store: ProviderCooldowns) = CompressionService(
        onProviderRefused = { url, code, retry -> store.record(url, code, retry) },
        onProviderAnswered = { url -> store.recordSuccess(url) }
    )

    @Test
    fun aRefusedTestIsRecordedAndExplained() {
        status = 402
        body = """{"error":"quota exhausted"}"""
        val store = ProviderCooldowns()
        val result = runBlocking { serviceWith(store).testConnection(settings()) }
        assertEquals(false, result.ok)
        assertTrue(
            "the message says what happened, not just the status: ${result.message}",
            result.message.startsWith("This provider is out of quota.")
        )
        assertEquals("the refusal is on the record the status list reads", 402, store.stateOf(baseUrl)!!.status)
    }

    @Test
    fun aWorkingTestClearsAnOldRefusal() {
        // The case that made this round worth doing: the list says "out of quota", the user presses Test, it
        // works, and the list has to stop saying it.
        status = 200
        body = """{"choices":[{"message":{"content":"OK"}}]}"""
        val store = ProviderCooldowns()
        store.record(baseUrl, 402, null)
        val result = runBlocking { serviceWith(store).testConnection(settings()) }
        assertEquals(true, result.ok)
        assertEquals(null, store.stateOf(baseUrl))
    }

    @Test
    fun aRateLimitedTestIsRecordedWithWhatTheProviderSaid() {
        status = 429
        body = """{"error":"slow down"}"""
        retryAfter = "120"
        val store = ProviderCooldowns()
        val result = runBlocking { serviceWith(store).testConnection(settings()) }
        assertEquals(false, result.ok)
        assertTrue(result.message.startsWith("This provider is rate limiting."))
        val record = store.stateOf(baseUrl)!!
        assertEquals(429, record.status)
        // r162: the provider said 120 seconds and the record keeps 120 seconds. It used to keep the retry
        // loop's clamped pause (10 s) instead, so the status list said "again in under a minute" for a provider
        // that had said two.
        assertEquals(120_000L, record.retryAfterMs)
    }

    @Test
    fun aWrongKeyIsNotRecordedAsARefusalOfTheAllowance() {
        // 401 is a bad key, not a spent quota. Recording it would put a provider in the "resting" list for a
        // reason the user can fix in ten seconds.
        status = 401
        body = """{"error":"bad key"}"""
        val store = ProviderCooldowns()
        val result = runBlocking { serviceWith(store).testConnection(settings()) }
        assertEquals(false, result.ok)
        assertEquals(null, store.stateOf(baseUrl))
    }
}
