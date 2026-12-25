package dev.miniapp.companion

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.assistant.LicensesActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

/** The licenses that the companion carries can be read in it. */
@RunWith(AndroidJUnit4::class)
class LicensesTest {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

    @Test
    fun theLibrariesCanBeRead() = runBlocking<Unit> {
        ActivityScenario.launch(LicensesActivity::class.java).use {
            var row: AccessibilityNodeInfo? = find("Libraries in this app")
            while (row != null && !row.isClickable) row = row.parent
            row!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            find("Under the Apache License 2.0:")
        }
    }

    private suspend fun find(text: String): AccessibilityNodeInfo = withTimeout(15_000) {
        var found: AccessibilityNodeInfo? = null
        while (found == null) {
            found = automation.rootInActiveWindow?.search(text)
            if (found == null) delay(100)
        }
        found
    }

    /** Compose doesn't answer Android's own search by text. */
    private fun AccessibilityNodeInfo.search(text: String): AccessibilityNodeInfo? =
        if (this.text?.contains(text) == true) this
        else (0 until childCount).firstNotNullOfOrNull { getChild(it)?.search(text) }
}
