package dev.miniapp.platform

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.assistant.PhoneEvent
import dev.miniapp.assistant.PhoneStep
import dev.miniapp.harness.AgentTool
import dev.miniapp.harness.ModelRequest
import dev.miniapp.harness.Prompts
import dev.miniapp.harness.Turn
import dev.miniapp.harness.search.InMemoryVectors
import dev.miniapp.harness.search.Kind
import dev.miniapp.phonemodel.ModelState
import dev.miniapp.phonemodel.PhoneModels
import dev.miniapp.platform.assistant.PhoneAssistant
import dev.miniapp.platform.assistant.PhoneSearch
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real model files, skipped where they aren't on the phone. `phone-agent/android/push-models.sh` copies them into the
 * test build. Gradle's connected tests remove the app and its files, so run these with `adb shell am instrument`.
 */
@RunWith(AndroidJUnit4::class)
class PhoneModelTest {
    private val platform = TestPlatform()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val models = PhoneModels(platform.context, scope)

    @After
    fun close() {
        models.letGo()
        platform.close()
    }

    private fun needsAssistant() =
        assumeTrue("The model isn't on this phone", models.assistant.state() == ModelState.READY)

    private suspend fun <T> timed(what: String, block: suspend () -> T): T {
        val started = SystemClock.elapsedRealtime()
        return block().also { Log.i("PhoneModelTest", "$what: ${SystemClock.elapsedRealtime() - started} ms") }
    }

    @Test
    fun aTypedRequestIsSavedAndCanBeUndone() = runBlocking {
        needsAssistant()
        val app = platform.install("quick-log")
        platform.allow(app, read = true, change = true)
        val notices = mutableListOf<String>()
        val assistant = PhoneAssistant(
            platform.gateway,
            models.assistant,
            scope,
            isLocked = { false },
            notice = { request, _ -> notices += request },
            undone = { },
            clock = PhoneClock,
            search = { PhoneSearch(it, InMemoryVectors(), platform.gateway, models.search, scope) },
        )
        suspend fun ask(words: String): List<PhoneEvent> {
            val events = Channel<PhoneEvent>(Channel.UNLIMITED)
            assistant.ask(words, words) { events.trySend(it) }
            val all = mutableListOf<PhoneEvent>()
            timed(words) { withTimeout(600_000) { do all += events.receive() while (!all.last().isLast) } }
            Log.i("PhoneModelTest", "$words -> ${all.last()}")
            return all
        }
        timed("Loading") { models.assistant.load() }
        val answer = ask("Add tea to Quick Log with the value 2").last()
        assertEquals(answer.toString(), PhoneStep.ANSWERED, answer.step)
        assertTrue(answer.toString(), answer.changed && !answer.failed)
        val request = notices.last()
        assertEquals(1, platform.gateway.savedBy(request).size)
        platform.gateway.undoRequest(request)
        assertEquals(0, platform.gateway.savedBy(request).size)
        platform.deleteFiles(app)
    }

    /**
     * On the laptop every prompt got an engine of its own, because LFM3 may carry something from one conversation into
     * the next. On the phone that would be too slow. If this fails, [PhoneModels] needs `newEngineForEachPrompt`.
     */
    @Test
    fun oneEngineAnswersLikeANewOneForEachPrompt() = runBlocking {
        needsAssistant()
        val tool = AgentTool(
            "walks/add-walk",
            "Walks",
            "Saves a new walk.",
            Json.parseToJsonElement(
                """{"type":"object","properties":{"place":{"type":"string"},"km":{"type":"number"}},"required":["place","km"]}""",
            ).jsonObject,
            changes = true,
        )
        fun prompt(said: String, think: Boolean) = Prompts.of(
            ModelRequest(listOf(Turn.Person(said)), listOf(tool), emptyList(), null, think),
            "Today is Wednesday, 16 December 2026, and it is 20:45. The time zone is UTC.",
        )
        val prompts = listOf(
            prompt("I walked 5 km at the lake", think = false),
            prompt("Which walks can you save?", think = false),
            prompt("I walked 5 km at the lake", think = true),
            prompt("I walked 5 km at the lake", think = false),
        )
        val shared = prompts.map { timed("Shared engine") { models.assistant.generate(it) } }
        models.letGo()
        val alone = PhoneModels(platform.context, scope, newEngineForEachPrompt = true)
        val fresh = prompts.map { timed("New engine") { alone.assistant.generate(it) } }
        alone.letGo()
        shared.zip(fresh).forEach { (one, other) -> Log.i("PhoneModelTest", "Shared: $one\nNew: $other") }
        assertEquals(fresh, shared)
    }

    @Test
    fun theSearchModelPutsLikeNextToLike() = runBlocking {
        timed("Loading the search model") { models.search.prepare() }
        val model = models.search.loaded
        assumeTrue("The search model isn't on this phone, or there is no memory for it", model != null)
        val asked = timed("One request") { model!!.embed(listOf("how far did I run"), Kind.QUERY) }.single()
        val (runs, recipes) = timed("Two documents") {
            model!!.embed(
                listOf("Running log: distance and time of each run", "Recipes: ingredients and steps"),
                Kind.DOCUMENT,
            )
        }
        fun close(a: FloatArray, b: FloatArray): Double {
            fun dot(x: FloatArray, y: FloatArray) = x.indices.sumOf { x[it].toDouble() * y[it] }
            return dot(a, b) / sqrt(dot(a, a) * dot(b, b))
        }
        assertEquals(1024, asked.size)
        assertTrue(close(asked, runs) > close(asked, recipes))
        assertTrue(abs(close(asked, asked) - 1) < 1e-6)
    }
}
