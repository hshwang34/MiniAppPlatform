package dev.miniapp.studio.http

import dev.miniapp.studio.connection.ContractJson
import dev.miniapp.studio.connection.PairingToken
import java.io.File
import java.io.IOException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockWebServer
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The contract's own vectors. */
class PairingRulesTest {
    private val vectors = File(checkNotNull(System.getProperty("studio.contract")), "pairing.json").readText()
        .let(ContractJson::parseToJsonElement).jsonObject
    private val codes = vectors.getValue("codes").jsonObject

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun checkCodes() {
        val accepted = codes.getValue("accepted").jsonArray.map { it.jsonObject }
        for (code in accepted) assertEquals(code.text("name"), code.text("token"), readCode(code.text("typed"))?.secret)
        val refused = codes.getValue("refused").jsonArray.map { it.jsonObject }
        for (code in refused) assertNull(code.text("name"), readCode(code.text("typed")))
        assertTrue(accepted.size >= 7 && refused.size >= 9)
    }

    @Test
    fun `codes are read as the contract says`() = checkCodes()

    @Test
    fun `codes are read the same on a Turkish phone`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            checkCodes()
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `proofs are judged as the contract says`() {
        val prints = vectors.getValue("certificates").jsonObject.mapValues { (name, value) ->
            val der = Base64.decode(value.jsonObject.text("der")).inputStream()
            val certificate = CertificateFactory.getInstance("X.509").generateCertificate(der) as X509Certificate
            fingerprint(certificate).also { assertEquals(name, value.jsonObject.text("fingerprint"), it) }
        }
        val hellos = vectors.getValue("hello").jsonArray.map { it.jsonObject }
        for (hello in hellos) {
            val accepted = proves(
                hello.text("proof"),
                PairingToken(hello.text("token")),
                hello.text("nonce"),
                prints.getValue(hello.text("certificate")),
            )
            assertEquals(hello.text("name"), hello.getValue("accept").jsonPrimitive.boolean, accepted)
        }
        assertTrue(hellos.any { it.text("name").startsWith("relay") })
    }

    @Test
    fun `the client that accepts any certificate can send nothing but hello`() {
        MockWebServer().use { server ->
            server.startSecurely(newCertificate())
            val base = server.url("/")
            val client = Hello(base).client()
            val hello = base.resolve("/v1/hello")!!
            val body = """{"nonce":"${"A".repeat(43)}"}""".toRequestBody()
            for (request in listOf(
                Request.Builder().url(hello).build(),
                // Even what looks right, because it wasn't made by Hello itself.
                Request.Builder().url(hello).post(body).build(),
                Request.Builder().url(hello).header("Authorization", "Bearer $CODE").post(body).build(),
                Request.Builder().url(base.resolve("/v1/projects")!!).post(body).build(),
                Request.Builder().url(base.resolve("/v1/status")!!).build(),
            )) {
                assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
            }
            assertEquals(0, server.requestCount)
            assertTrue(!client.followRedirects && !client.followSslRedirects)
        }
    }
}
