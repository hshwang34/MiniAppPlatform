package dev.miniapp.assistant

import android.content.Context
import androidx.core.content.edit
import dev.miniapp.assistant.door.PhoneAnswers
import dev.miniapp.assistant.door.PhoneState

enum class WhoAnswers {
    /** The assistant in the platform app. No computer is needed, and nothing is sent anywhere. */
    PHONE,

    /** The agent on the person's computer, which can use a cloud service. */
    COMPUTER;

    companion object {
        /** This phone answers if it can, until the person chooses. */
        fun of(chosen: WhoAnswers?, state: PhoneState): WhoAnswers = chosen ?: if (state.canAnswer) PHONE else COMPUTER
    }
}

val PhoneState.canAnswer get() = answers == PhoneAnswers.READY || answers == PhoneAnswers.LOADING

/** What the person chose in the set-up. */
class Chosen(context: Context) {
    private val saved = context.getSharedPreferences("who-answers", Context.MODE_PRIVATE)

    var who: WhoAnswers?
        get() = saved.getString("who", null)?.let { name -> WhoAnswers.entries.find { it.name == name } }
        set(value) = saved.edit { putString("who", value?.name) }
}
