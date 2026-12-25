package dev.miniapp.platform

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a page could read with no permission at all: how the phone moves, its battery and the kind of network. The
 * control proves on the same WebView that the questions asked here would be answered on an ordinary page.
 */
@RunWith(AndroidJUnit4::class)
class PageRulesTest {
    private val platform = TestPlatform()

    @After
    fun close() = platform.close()

    private val probe = """
        JSON.stringify({
          battery: typeof navigator.getBattery,
          connection: typeof navigator.connection,
          accelerometer: document.featurePolicy.allowsFeature('accelerometer'),
          gyroscope: document.featurePolicy.allowsFeature('gyroscope'),
          magnetometer: document.featurePolicy.allowsFeature('magnetometer'),
          sensor: (() => { try { new Accelerometer(); return 'made'; } catch (e) { return e.name; } })(),
        })
    """.trimIndent()

    private fun read(answer: String) = Json.parseToJsonElement(Json.decodeFromString<String>(answer)).jsonObject
        .mapValues { it.value.toString().trim('"') }

    @Test
    fun controlAnOrdinaryPageCanReadTheBatteryTheNetworkAndTheSensors() = runBlocking<Unit> {
        val loaded = CompletableDeferred<Unit>()
        val view = withContext(Dispatchers.Main) {
            WebView(platform.context).apply {
                settings.javaScriptEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        loaded.complete(Unit)
                    }
                }
                // A secure address, as a mini-app's page has. Some of these exist only there.
                loadDataWithBaseURL("https://control.invalid/", "<!doctype html><title>Control</title>", "text/html", "utf-8", null)
            }
        }
        try {
            withTimeout(20_000) { loaded.await() }
            val found = read(view.run(probe))
            assertEquals(
                mapOf(
                    "battery" to "function", "connection" to "object", "accelerometer" to "true", "gyroscope" to "true",
                    "magnetometer" to "true", "sensor" to "made",
                ),
                found,
            )
        } finally {
            withContext(Dispatchers.Main) { view.destroy() }
        }
    }

    @Test
    fun aMiniAppPageCanReadNoneOfThem() = runBlocking<Unit> {
        val app = platform.install("probe-app")
        val page = platform.open(app)
        try {
            withTimeout(20_000) { while (page.run("document.readyState") != "\"complete\"") kotlinx.coroutines.delay(50) }
            val found = read(page.run(probe))
            assertEquals(
                mapOf(
                    "battery" to "undefined", "connection" to "undefined", "accelerometer" to "false", "gyroscope" to "false",
                    "magnetometer" to "false", "sensor" to "SecurityError",
                ),
                found,
            )
            // An app can't put them back either.
            val back = page.run(
                """
                (() => {
                  try { Object.defineProperty(Navigator.prototype, 'connection', { value: 1 }); } catch (e) {}
                  try { navigator.getBattery = () => 1; } catch (e) {}
                  return typeof navigator.getBattery + ' ' + typeof navigator.connection;
                })()
                """.trimIndent(),
            )
            assertEquals("\"undefined undefined\"", back)
        } finally {
            page.close()
            platform.deleteFiles(app)
        }
    }
}
