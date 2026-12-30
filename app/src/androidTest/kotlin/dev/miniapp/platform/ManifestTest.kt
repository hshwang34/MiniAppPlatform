package dev.miniapp.platform

import android.Manifest
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.platform.assistant.UndoReceiver
import dev.miniapp.platform.homewidget.HomeWidgetReceiver
import dev.miniapp.platform.notify.DueReceiver
import dev.miniapp.platform.notify.SetAgainReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What other apps can reach, read from the app as it is installed: its own manifest with those of every library
 * merged in. A receiver that another app could send to would let that app show a mini-app's notification, set its
 * alarms again or undo a change.
 */
@RunWith(AndroidJUnit4::class)
class ManifestTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val installed: PackageInfo = context.packageManager.getPackageInfo(
        context.packageName,
        PackageManager.PackageInfoFlags.of(
            (
                PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES or PackageManager.GET_ACTIVITIES or
                    PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS
                ).toLong(),
        ),
    )

    private fun ComponentInfo.isOurs() = name.startsWith("dev.miniapp.")

    @Test
    fun noReceiverOfOursCanBeSentToByAnotherApp() {
        val ours = installed.receivers.orEmpty().filter { it.isOurs() }
        // All four are there, so this did not pass by reading nothing.
        assertEquals(
            setOf(
                UndoReceiver::class.java.name,
                DueReceiver::class.java.name,
                SetAgainReceiver::class.java.name,
                HomeWidgetReceiver::class.java.name,
            ),
            ours.map { it.name }.toSet(),
        )
        for (receiver in ours) assertFalse(receiver.name, receiver.exported)
    }

    @Test
    fun aReceiverOfALibraryIsNotOpenToEveryoneEither() {
        for (receiver in installed.receivers.orEmpty().filterNot { it.isOurs() }) {
            assertTrue(receiver.name, !receiver.exported || receiver.permission != null)
        }
    }

    @Test
    fun onlyFourPartsBesideTheMainScreenAreOpenToOtherApps() {
        val open =
            (installed.services.orEmpty().toList() + installed.activities.orEmpty() + installed.providers.orEmpty())
                .filter { it.exported && it.isOurs() }.associate { it.name to (it as? ServiceInfo)?.permission }
        assertEquals(
            mapOf(
                MainActivity::class.java.name to null,
                // Android asks for these three before it offers an app as the phone's assistant.
                "dev.miniapp.assistant.SetUpActivity" to null,
                "dev.miniapp.assistant.NoRecognizer" to null,
                // Only Android itself holds this permission.
                "dev.miniapp.assistant.AssistantService" to Manifest.permission.BIND_VOICE_INTERACTION,
                "dev.miniapp.assistant.PanelService" to Manifest.permission.BIND_VOICE_INTERACTION,
            ),
            open,
        )
    }

    @Test
    fun ofThePhonesPositionOnlyTheApproximateOneIsAskedFor() {
        val asked = installed.requestedPermissions.orEmpty().toSet()
        assertTrue("approximate location is asked for: $asked", Manifest.permission.ACCESS_COARSE_LOCATION in asked)
        // One grant from Android covers every mini-app, so the app itself can never hold more than any of them may get.
        // Internet is not looked at here: the build check and OfflineProcessTest do that.
        assertFalse("precise location is asked for: $asked", Manifest.permission.ACCESS_FINE_LOCATION in asked)
        assertFalse("background location is asked for: $asked", Manifest.permission.ACCESS_BACKGROUND_LOCATION in asked)
        assertEquals(
            "every permission about location: $asked",
            listOf(Manifest.permission.ACCESS_COARSE_LOCATION),
            asked.filter { "LOCATION" in it },
        )
    }
}
