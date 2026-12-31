package com.multiai.browser

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.multiai.browser.scraper.HandoffInjector
import com.multiai.browser.scraper.ScraperConfigRepository
import com.multiai.browser.scraper.ScraperProfile
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The first test in this project that actually runs the injected JavaScript against a real WebView.
 *
 * The unit tests in `test/` assert that strings appear inside the generated scripts, which passes
 * whether or not the injection works. This one loads a page shaped like a provider composer, runs
 * the real injector, then runs the real verifier and checks that the editor holds the text.
 *
 * Run with: ./gradlew connectedDebugAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class HandoffInjectionInstrumentedTest {

    private lateinit var context: Context
    private var webView: WebView? = null

    /** A minimal stand-in for a provider composer: one contenteditable div, one send button. */
    private val fixtureHtml = """
        <!doctype html>
        <html>
          <head><meta charset="utf-8"><title>Composer fixture</title></head>
          <body>
            <main>
              <div id="prompt-textarea" contenteditable="true" role="textbox" aria-label="Message"></div>
              <button type="submit" id="send-button">Send</button>
            </main>
          </body>
        </html>
    """.trimIndent()

    private val profile: ScraperProfile by lazy {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val json = targetContext.assets.open("scraper_profiles.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        ScraperConfigRepository.parseConfigJson(json).profiles
            .firstOrNull { it.providerId == "chatgpt" }
            ?: error("chatgpt profile missing from scraper_profiles.json")
    }

    @Before
    fun loadFixture() {
        context = ApplicationProvider.getApplicationContext()
        val loaded = CountDownLatch(1)

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = WebView(context)
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.webViewClient = object : android.webkit.WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    loaded.countDown()
                }
            }
            // An https base URL so the page behaves like a provider origin.
            view.loadDataWithBaseURL("https://chatgpt.com/", fixtureHtml, "text/html", "utf-8", null)
            webView = view
        }

        assertTrue("fixture page did not finish loading", loaded.await(30, TimeUnit.SECONDS))
    }

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView?.destroy()
            webView = null
        }
    }

    @Test
    fun injectedPromptIsActuallyReadableInTheEditor() {
        val prompt = "Handoff test prompt: 1 + 1 = ?"
        runScript(HandoffInjector.buildInjectPromptScript(profile, prompt))

        // ProseMirror-style editors apply the value a tick after the input event, which is why the
        // injector has a separate verification pass at all.
        Thread.sleep(700)

        val verification = runScript(HandoffInjector.buildVerifyPromptScript(profile, prompt))
        val json = JSONObject(unwrapJsonString(verification))

        assertTrue(
            "editor did not hold the injected prompt, verifier said: $verification",
            json.optBoolean("present")
        )
        assertTrue(
            "measured length was zero: $verification",
            json.optInt("measuredLength") > 0
        )
    }

    @Test
    fun verifierReportsMissingTextInsteadOfClaimingSuccess() {
        val verification = runScript(
            HandoffInjector.buildVerifyPromptScript(profile, "text that was never injected")
        )
        val json = JSONObject(unwrapJsonString(verification))

        assertTrue(
            "verifier claimed the text was present when it was not: $verification",
            !json.optBoolean("present")
        )
    }

    private fun runScript(script: String): String {
        val result = AtomicReference<String?>(null)
        val done = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView?.evaluateJavascript(script) { value ->
                result.set(value)
                done.countDown()
            }
        }
        assertTrue("evaluateJavascript never called back", done.await(30, TimeUnit.SECONDS))
        return result.get().orEmpty()
    }

    /** evaluateJavascript hands back a JSON string literal wrapping the script's own JSON. */
    private fun unwrapJsonString(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return JSONObject("{\"v\":$trimmed}").getString("v")
        }
        return trimmed
    }
}
