package dev.miniapp.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.miniapp.design.PlatformTheme
import dev.miniapp.screens.Licenses
import dev.miniapp.screens.LicensesScreen
import dev.miniapp.screens.MainLook

/** On its own, so that what was typed in the set-up is still there afterwards. */
class LicensesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val licenses = Licenses.of(assets)
        setContent { PlatformTheme { MainLook { LicensesScreen(licenses, onBack = ::finish) } } }
    }
}
