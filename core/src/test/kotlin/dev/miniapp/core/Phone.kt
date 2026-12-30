package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import dev.miniapp.catalog.StandIn
import dev.miniapp.core.testing.FakeAsker
import dev.miniapp.core.testing.FakeBroker
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.FakeNotifier
import dev.miniapp.core.testing.FakePageLoad
import dev.miniapp.core.testing.FakePhoneBlock
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals

/**
 * The catalog with every block released and own addresses on. Tests use it so that the rules for health and own
 * addresses stay proven while the standard catalog keeps them switched off.
 */
internal val everything: Catalog = Catalog.standard.withEverythingReleased()

internal const val NOON = "2026-07-16T12:00"
internal const val RECORDS = """{"capability":"records","reason":"Keeps your notes."}"""
internal const val WEATHER =
    """{"capability":"block","name":"weather","operations":["forecast","past_days"],"reason":"Shows the weather."}"""
internal const val HEALTH =
    """{"capability":"block","name":"health","operations":["steps","sleep"],"days":30,"reason":"Shows your steps."}"""
internal const val ADDRESS = "https://api.example.org/v1/"
internal const val WEB = """{"capability":"web","addresses":["$ADDRESS"],"reason":"Loads the fixtures."}"""
internal const val FORECAST =
    """{"block":"weather","operation":"forecast","params":{"latitude":52.52,"longitude":13.4,"days":2}}"""
internal const val STEPS =
    """{"block":"health","operation":"steps","params":{"from":"2026-07-10","to":"2026-07-16"}}"""
internal const val SLEEP =
    """{"block":"health","operation":"sleep","params":{"from":"2026-07-10","to":"2026-07-16"}}"""
internal const val FIXTURES = """{"url":"${ADDRESS}fixtures?team=7"}"""

/**
 * A phone with the gateway and a fake for everything outside it. The time zone is UTC, and it is noon on a made-up
 * day. Blocks answer from the stand-ins: the case `ok`, or the one that [cases] names.
 *
 * @param scope runs what goes on after a ticket was given. In a test, `backgroundScope`.
 * @param zone where the phone is. The time in [now] is always UTC.
 * @param wrap for a test that watches the store.
 */
internal class Phone(
    private val scope: CoroutineScope,
    private val catalog: Catalog = everything,
    now: String = NOON,
    private val zone: ZoneId = ZoneOffset.UTC,
    private val files: AppFiles = FakeFiles(),
    report: Report = { _, _ -> },
    wrap: (Store) -> Store = { it },
) {
    val clock = FakeClock(wall = LocalDateTime.parse(now).toInstant(ZoneOffset.UTC).toEpochMilli())
    val store = wrap(InMemoryStore())
    val signer = TestSigner()
    val broker = FakeBroker()
    val health = FakePhoneBlock()
    val location = FakePhoneBlock()
    val notifier = FakeNotifier()
    val asker = FakeAsker()
    val cases = mutableMapOf<String, String>()
    var toolCode: suspend (ToolCall) -> JsonObject = { JsonObject(emptyMap()) }

    private val outside = Outside(
        broker,
        mapOf("health" to health, "location" to location),
        notifier,
        asker,
        scope,
        catalog,
    ) { zone }

    val gateway = Gateway(store, files, { toolCode(it) }, clock, outside = outside, report = report)

    /** The gateway of a process that started again: nothing in memory, and the same store. */
    fun restarted() = Gateway(store, files, { toolCode(it) }, clock, outside = outside)

    /** The gateway of a version of the platform that knows other blocks, over the same store. */
    fun withCatalog(other: Catalog) = Gateway(
        store,
        files,
        { toolCode(it) },
        clock,
        outside = Outside(broker, mapOf("health" to health, "location" to location), notifier, asker, scope, other) {
            zone
        },
    )

    init {
        broker.call = { block, operation, _ -> standIn(block, operation) }
        health.answer = { standIn("health", it.operation) }
        location.answer = { standIn("location", it.operation) }
    }

    fun standIn(block: String, operation: String, case: String = cases["$block.$operation"] ?: StandIn.OK): Reply {
        val day = java.time.Clock.fixed(Instant.ofEpochMilli(clock.wall), ZoneOffset.UTC)
        val found =
            checkNotNull(StandIn.of(block, operation)?.case(case, day)) { "No stand-in $block.$operation $case" }
        return when (found.refusal) {
            null -> Reply.Ok(found.data!!)
            "OFFLINE" -> Reply.Offline
            "LIMIT_REACHED" -> Reply.Limited(found.retryAfterSeconds!!)
            "PHONE_SETTING_OFF" -> Reply.SettingOff
            "PHONE_UNSUPPORTED" -> Reply.Unsupported
            else -> Reply.Failed
        }
    }

    /** @param access what the app asks for, as the entries of the list. */
    suspend fun install(
        vararg access: String,
        versionCode: Int = 1,
        arrival: Arrival = Arrival.MADE_HERE,
        id: String = "dev.miniapp.notes",
        name: String = "Notes",
    ): InstalledApp = installManifest(
        manifestText(id, name, versionCode, access.joinToString(",", "[", "]"), formatVersion = 2),
        arrival,
    )

    suspend fun installManifest(manifest: String, arrival: Arrival = Arrival.MADE_HERE): InstalledApp {
        val reader = PackageReader(listOf(signer.publicKey), catalog)
        return gateway.install(reader.read(TestPackage(manifest).build(signer).inputStream()), arrival)
    }

    suspend fun open(app: InstalledApp) = Page(gateway.openScreen(app.appId))

    suspend fun allow(app: InstalledApp, vararg blocks: String) {
        for (block in blocks) gateway.setBlockAccess(app.appId, block, on = true)
    }

    /** The person says yes on the access screen to sending what the app holds now. */
    suspend fun allowSending(app: InstalledApp) =
        gateway.answerAboutSending(app.appId, Sending.BOTH, gateway.sendingQuestion(app.appId, Grant.WEB))

    suspend fun facts(app: InstalledApp) = store.read { it.facts(app.appId) }
    suspend fun grant(app: InstalledApp, block: String) = store.read { it.grant(app.appId, block) }
    suspend fun log(app: InstalledApp) = store.read { it.requestLog(app.appId) }
}

/** A page on the screen. It counts its requests from 0 again after every load, as a real page does. */
internal class Page(val session: AppSession) {
    private val bridge = ScreenBridge(session)
    var load = FakePageLoad()
        private set
    private var next = 0

    fun reload() {
        load = FakePageLoad()
        next = 0
    }

    suspend fun send(method: String, params: String = "{}"): JsonObject {
        val text = """{"jsonrpc":"2.0","id":${next++},"method":"$method","params":$params}"""
        return json.parseToJsonElement(bridge.onMessage(text, load)!!).jsonObject
    }

    suspend fun result(method: String, params: String = "{}"): JsonObject {
        val answer = send(method, params)
        return answer["result"]?.jsonObject ?: throw AssertionError("$method was refused: $answer")
    }

    /** The reason of the refusal. */
    suspend fun refused(method: String, params: String = "{}"): String {
        val answer = send(method, params)
        return answer["error"]?.reason() ?: throw AssertionError("$method was not refused: $answer")
    }

    suspend fun ticket(method: String = "blocks/call", params: String = FORECAST): String =
        result(method, params).getValue("ticket").jsonPrimitive.content

    /** What this load was sent since the last look. */
    fun later(from: FakePageLoad = load): List<Late> =
        from.posted.map { Late(json.parseToJsonElement(it).jsonObject) }.also { from.posted.clear() }

    /** The one late message, which must be the answer to [ticket]. */
    fun answer(ticket: String): Late {
        val all = later()
        assertEquals(all.toString(), 1, all.size)
        assertEquals(Calls.ANSWER, all[0].method)
        assertEquals(ticket, all[0].ticket)
        return all[0]
    }
}

/** A message that a page got later, by a ticket. */
internal class Late(private val message: JsonObject) {
    private val params get() = message.getValue("params").jsonObject
    val method get() = message.getValue("method").jsonPrimitive.content
    val ticket get() = params["ticket"]?.jsonPrimitive?.content
    val watch get() = params["watch"]?.jsonPrimitive?.content
    val result get() = params["result"]?.jsonObject
    val data get() = (result ?: params)["data"]
    val stale get() = result?.get("stale")?.jsonPrimitive?.content
    val fetchedAt get() = result?.get("fetchedAt")?.jsonPrimitive?.content?.toLong()
    val error get() = params["error"]?.jsonObject
    val reason get() = error?.reason()
    val retryAfterSeconds get() =
        error?.get("data")?.jsonObject?.get("retryAfterSeconds")?.jsonPrimitive?.content?.toInt()
    override fun toString() = message.toString()
}

internal fun kotlinx.serialization.json.JsonElement.reason(): String? =
    (this as? JsonObject)?.get("data")?.jsonObject?.get("reason")?.jsonPrimitive?.content

/** The catalog with one more block, or with a changed one. Everything in it is released. */
internal fun catalogWith(change: (List<JsonObject>) -> List<JsonObject>): Catalog {
    val standard = json.parseToJsonElement(File("../schema/catalog.json").readText()).jsonObject
    val blocks = (standard.getValue("blocks") as JsonArray).map { it.jsonObject }
    // A block that a test gives stands in place of the catalog's own of that name.
    val changed = change(blocks).associateBy { it.getValue("name") }.values.toList()
    return Catalog.parse(JsonObject(standard + ("blocks" to JsonArray(changed))).toString()).withEverythingReleased()
}

/** A phone block that keeps sending, as location will. A position has an age, and "none yet" is an answer too. */
internal val LOCATION = json.parseToJsonElement(
    """
    {"name":"location","kind":"phone","title":"Location","private":true,"consent":1,"operations":[{
      "name":"watch","title":"Follow","says":"It reads where the phone is.",
      "params":{"type":"object","additionalProperties":false,"properties":{}},
      "result":{"type":"object","additionalProperties":false,"required":["found"],"properties":{
        "found":{"type":"boolean"},
        "latitude":{"type":"number","minimum":-90,"maximum":90},
        "longitude":{"type":"number","minimum":-180,"maximum":180},
        "ageSeconds":{"type":"integer","minimum":0,"maximum":86400}}},
      "text":false,"live":true,"perHour":60,"perDay":300}],"released":true}
    """,
).jsonObject

internal const val FOLLOW =
    """{"capability":"block","name":"location","operations":["watch"],"reason":"Shows where you are."}"""
internal const val WATCH = """{"block":"location","operation":"watch","params":{}}"""
internal fun position(found: Boolean = true) = Reply.Ok(
    json.parseToJsonElement(
        if (found) """{"found":true,"latitude":52.52,"longitude":13.4,"ageSeconds":4}""" else """{"found":false}""",
    ),
)

internal suspend fun assertRefusal(code: RefusalCode, block: suspend () -> Unit): Refusal {
    try {
        block()
    } catch (e: Refusal) {
        assertEquals(code, e.code)
        return e
    }
    throw AssertionError("Expected $code")
}
