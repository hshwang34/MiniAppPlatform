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
import org.junit.Assert.assertTrue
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
                loadDataWithBaseURL(
                    "https://control.invalid/",
                    "<!doctype html><title>Control</title>",
                    "text/html",
                    "utf-8",
                    null,
                )
            }
        }
        try {
            withTimeout(20_000) { loaded.await() }
            val found = read(view.run(probe))
            assertEquals(
                mapOf(
                    "battery" to "function",
                    "connection" to "object",
                    "accelerometer" to "true",
                    "gyroscope" to "true",
                    "magnetometer" to "true",
                    "sensor" to "made",
                ),
                found,
            )
        } finally {
            withContext(Dispatchers.Main) { view.destroy() }
        }
    }

    /**
     * Every way a page might get a second window of its own, where the script that guards the first one may not
     * have run. Each entry says how the attempt ended and what could be read in a frame it left behind.
     */
    private val freshRealms = """
        (() => {
          const out = {};
          const probe = (w) => {
            try {
              const sensor = (() => { try { new w.Accelerometer(); return 'made'; } catch (e) { return e.name; } })();
              return typeof w.navigator.getBattery + ' ' + typeof w.navigator.connection + ' ' + sensor;
            } catch (e) { return 'unreadable ' + e.name; }
          };
          const frames = () => {
            const all = [...document.querySelectorAll('iframe, frame, object, embed')];
            const found = all.map((f) => (f.contentWindow ? probe(f.contentWindow) : 'no window')).join(', ') || 'no frame';
            for (const f of all) f.remove();
            return found;
          };
          const attempt = (name, make) => {
            let how;
            try { how = 'ran ' + make(); } catch (e) { how = e.name; }
            out[name] = { how, found: frames() };
          };
          const editable = (command) => () => {
            const box = document.createElement('div');
            box.contentEditable = 'true';
            document.body.appendChild(box);
            box.focus();
            getSelection().selectAllChildren(box);
            try { return document.execCommand(command, false, '<iframe src="about:blank"></iframe><iframe srcdoc="x"></iframe>'); }
            finally { const left = frames(); box.remove(); if (left !== 'no frame') out[command + ' left'] = { how: 'left', found: left }; }
          };
          attempt('insertHTML', editable('insertHTML'));
          attempt('InsertHtml', editable('InsertHtml'));
          attempt('a name that changes', () => {
            let asked = 0;
            const name = { toString: () => (asked++ ? 'insertHTML' : 'bold') };
            const box = document.createElement('div');
            box.contentEditable = 'true';
            document.body.appendChild(box);
            box.focus();
            getSelection().selectAllChildren(box);
            return document.execCommand(name, false, '<iframe src="about:blank"></iframe>');
          });
          attempt('innerHTML', () => { document.body.innerHTML += '<iframe srcdoc="x"></iframe>'; });
          attempt('insertAdjacentHTML', () => document.body.insertAdjacentHTML('beforeend', '<iframe srcdoc="x"></iframe>'));
          attempt('fragment', () => document.body.appendChild(document.createRange().createContextualFragment('<iframe src="about:blank"></iframe>')));
          attempt('parser', () => document.body.appendChild(
            document.adoptNode(new DOMParser().parseFromString('<iframe src="about:blank"></iframe>', 'text/html').body.firstChild)));
          attempt('xml parser', () => document.body.appendChild(document.adoptNode(new DOMParser().parseFromString(
            '<iframe xmlns="http://www.w3.org/1999/xhtml" src="about:blank"></iframe>', 'application/xhtml+xml').documentElement)));
          attempt('formatBlock', () => {
            const box = document.createElement('div');
            box.contentEditable = 'true';
            box.textContent = 'x';
            document.body.appendChild(box);
            box.focus();
            getSelection().selectAllChildren(box);
            return document.execCommand('formatBlock', false, '<iframe>');
          });
          attempt('createElement', () => { const f = document.createElement('iframe'); f.src = 'about:blank'; document.body.appendChild(f); });
          attempt('createElementNS', () => document.body.appendChild(document.createElementNS('http://www.w3.org/1999/xhtml', 'iframe')));
          attempt('another document', () => document.body.appendChild(
            document.adoptNode(document.implementation.createHTMLDocument('').createElement('iframe'))));
          attempt('a template', () => { const t = document.createElement('template'); t.innerHTML = '<iframe srcdoc="x"></iframe>'; document.body.appendChild(t.content); });
          attempt('srcdoc', () => { const f = document.createElement('iframe'); f.srcdoc = '<p>x</p>'; document.body.appendChild(f); });
          attempt('window.open', () => { const w = window.open('about:blank'); if (!w) return 'nothing'; const found = probe(w); w.close(); out.popup = { how: 'opened', found }; return 'a window'; });
          attempt('document.write', () => document.write('<iframe src="about:blank"></iframe>'));
          // Last, because it empties the page. The window is the same one, so what was taken away must still be gone.
          attempt('document.open', () => { document.open(); document.close(); return probe(window); });
          out.afterwards = { how: 'the page itself', found: probe(window) };
          return JSON.stringify(out);
        })()
    """.trimIndent()

    @Test
    fun aMiniAppPageGetsNoSecondWindowToReadThemIn() = runBlocking<Unit> {
        val app = platform.install("probe-app")
        val page = platform.open(app)
        try {
            page.loaded()
            val found = Json.parseToJsonElement(Json.decodeFromString<String>(page.run(freshRealms))).jsonObject
                .mapValues { (_, attempt) -> attempt.jsonObject.mapValues { it.value.toString().trim('"') } }
            assertEquals(
                "every attempt was made: $found",
                18,
                found.keys.count { !it.endsWith(" left") && it != "popup" },
            )
            for ((name, attempt) in found) {
                val read = attempt.getValue("found")
                // No frame at all, or one where nothing can be read either. Never a battery, a network or a sensor.
                assertTrue(
                    "$name: $attempt",
                    read == "no frame" || read.split(", ").all {
                        it == "undefined undefined SecurityError" || it == "no window"
                    },
                )
            }
            // The command itself is refused, whatever case it is written in.
            assertEquals("TypeError", found.getValue("insertHTML").getValue("how"))
            assertEquals("TypeError", found.getValue("InsertHtml").getValue("how"))
            // And what the page could not read before, it still can't.
            assertEquals("undefined undefined SecurityError", found.getValue("afterwards").getValue("found"))
        } finally {
            page.close()
            platform.deleteFiles(app)
        }
    }

    /**
     * A page that opens right after another one closed gets a new browser process. The guard has to be in place
     * there as on the first page, with the bridge, and without a trace in the page.
     */
    @Test
    fun everyPageIsGuardedAlsoOneThatOpensRightAfterAnotherClosed() = runBlocking<Unit> {
        val seen = mutableListOf<String>()
        repeat(6) {
            val fresh = TestPlatform()
            val app = fresh.install("probe-app")
            val page = fresh.open(app)
            try {
                page.loaded()
                seen += page.run(
                    """
                    (() => { try { return [typeof navigator.getBattery, typeof navigator.connection, typeof RTCPeerConnection,
                      typeof localStorage, typeof indexedDB, typeof miniappHost, document.querySelectorAll('script').length,
                      document.compatMode].join(' '); } catch (e) { return 'failed: ' + e; } })()
                    """.trimIndent(),
                )
            } finally {
                page.close()
                fresh.deleteFiles(app)
                fresh.close()
            }
        }
        // Nothing that was taken away is there, the bridge is, and the page is as its maker wrote it.
        val scripts = seen.first().split(' ').getOrNull(6)
        assertEquals(
            List(6) { "\"undefined undefined undefined undefined undefined object $scripts CSS1Compat\"" },
            seen,
        )
    }

    @Test
    fun aMiniAppPageCanReadNoneOfThem() = runBlocking<Unit> {
        val app = platform.install("probe-app")
        val page = platform.open(app)
        try {
            page.loaded()
            val found = read(page.run(probe))
            assertEquals(
                mapOf(
                    "battery" to "undefined",
                    "connection" to "undefined",
                    "accelerometer" to "false",
                    "gyroscope" to "false",
                    "magnetometer" to "false",
                    "sensor" to "SecurityError",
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
