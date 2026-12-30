package dev.miniapp.platform.connections

import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Arrival
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Outside
import dev.miniapp.core.PackageReader
import dev.miniapp.core.PhoneBlock
import dev.miniapp.core.ScreenBridge
import dev.miniapp.core.VerifiedPackage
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
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * The catalog with every block released and own addresses on. The tests use it, so that the questions and words for
 * health and own addresses stay proven while the catalog as it ships holds them back.
 */
internal val everything: Catalog = Catalog.standard.withEverythingReleased()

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

/** A description in format 2 that asks for [access], given as the entries of the list. */
internal fun manifestText(
    vararg access: String,
    name: String = "Notes",
    id: String = "dev.miniapp.notes",
    version: Int = 1,
) = """
{"formatVersion": 2, "id": "$id", "name": "$name", "version": "$version.0", "versionCode": $version,
 "access": ${access.joinToString(",", "[", "]")},
 "dataTypes": [{"name": "note", "title": "Note", "schema": {
   "type": "object", "properties": {"text": {"type": "string", "maxLength": 100}},
   "required": ["text"], "additionalProperties": false}}],
 "tools": []}
"""

/**
 * The real gateway with a fake for everything outside it.
 *
 * @param more phone blocks beside the fake for health, such as the real location block over a fake phone.
 */
internal class TestPhone(
    scope: CoroutineScope,
    more: Map<String, PhoneBlock> = emptyMap(),
    outside: ((CoroutineScope) -> Outside)? = null,
) {
    private val signer = TestSigner()
    val store = InMemoryStore()
    val broker = FakeBroker()
    val health = FakePhoneBlock()
    val notifier = FakeNotifier()
    val asker = FakeAsker()

    /** Noon on the day that the requests of these tests end with. */
    val clock = FakeClock(wall = Instant.parse("2026-07-16T12:00:00Z").toEpochMilli())
    val gateway = Gateway(
        store,
        FakeFiles(),
        { error("No tool runs here") },
        clock,
        outside = outside?.invoke(scope) ?: Outside(
            broker,
            mapOf("health" to health) + more,
            notifier,
            asker,
            scope,
            everything,
        ),
    )

    val reader = PackageReader(listOf(signer.publicKey), everything)

    fun pack(
        vararg access: String,
        name: String = "Notes",
        version: Int = 1,
        id: String = "dev.miniapp.notes",
    ): VerifiedPackage = reader.read(
        TestPackage(manifestText(*access, name = name, id = id, version = version)).build(signer).inputStream(),
    )

    suspend fun install(vararg access: String, name: String = "Notes"): InstalledApp =
        gateway.install(pack(*access, name = name), Arrival.MADE_HERE)

    /** What the app's page is answered at once. */
    suspend fun send(
        app: InstalledApp,
        method: String,
        params: String,
        load: FakePageLoad = FakePageLoad(),
    ): JsonObject {
        val bridge = ScreenBridge(gateway.openScreen(app.appId))
        val text = """{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""
        return Json.parseToJsonElement(bridge.onMessage(text, load)!!).jsonObject
    }
}
