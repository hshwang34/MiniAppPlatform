package dev.miniapp.assistant

import android.content.Context
import androidx.core.content.edit
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The computer that runs the voice agent: its address and the code that pairs this phone with it. */
class Computer(context: Context) {
    private val saved = context.getSharedPreferences("computer", Context.MODE_PRIVATE)

    val address: String get() = saved.getString("address", null).orEmpty()
    val isSetUp: Boolean get() = address.isNotEmpty()

    /** Whether the agent could hear the last time. Typing is the first thing to offer until it says so. */
    val hears: Boolean get() = saved.getBoolean("hears", false)

    fun save(address: String, code: String) = saved.edit {
        putString("address", completeAddress(address))
        putString("code", code.trim())
    }

    /** Asks for a pass to a new conversation. Throws if the computer can't be reached or doesn't know the code. */
    suspend fun pass(): Pass = withContext(Dispatchers.IO) {
        val connection = URI("$address/v1/conversations").toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.setRequestProperty("Authorization", "Bearer ${saved.getString("code", "")}")
            when (val status = connection.responseCode) {
                200 -> Unit
                401 -> throw WrongCode()
                else -> throw IllegalStateException("Status $status")
            }
            val pass = Json.parseToJsonElement(connection.inputStream.bufferedReader().readText()).jsonObject
            val hears = pass["hears"]?.jsonPrimitive?.booleanOrNull ?: false
            saved.edit { putBoolean("hears", hears) }
            Pass(pass.getValue("url").jsonPrimitive.content, pass.getValue("token").jsonPrimitive.content, hears)
        } finally {
            connection.disconnect()
        }
    }

    class WrongCode : Exception()
}

/** What the person typed, as an address that can be opened. The agent shows http://, which is easy to leave out. */
internal fun completeAddress(typed: String): String {
    val address = typed.trim().trimEnd('/')
    return if (address.isEmpty() || "://" in address) address else "http://$address"
}
