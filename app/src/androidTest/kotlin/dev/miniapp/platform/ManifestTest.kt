package dev.miniapp.platform

import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.platform.assistant.UndoReceiver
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
            (PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES or PackageManager.GET_ACTIVITIES or
                PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS).toLong(),
        ),
    )

    private fun ComponentInfo.isOurs() = name.startsWith("dev.miniapp.")

    @Test
    fun noReceiverOfOursCanBeSentToByAnotherApp() {
        val ours = installed.receivers.orEmpty().filter { it.isOurs() }
        // All three are there, so this did not pass by reading nothing.
        assertEquals(
            setOf(UndoReceiver::class.java.name, DueReceiver::class.java.name, SetAgainReceiver::class.java.name),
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
    fun whatIsOpenToOtherAppsAsksForAPermissionOnlyOurOwnAppsCanHold() {
        val open = (installed.services.orEmpty().toList() + installed.activities.orEmpty() + installed.providers.orEmpty())
            .filter { it.exported && it.isOurs() && it.name != MainActivity::class.java.name }
        assertTrue("the doors are there", open.size >= 3)
        for (component in open) {
            val permission = when (component) {
                is android.content.pm.ServiceInfo -> component.permission
                is android.content.pm.ActivityInfo -> component.permission
                is android.content.pm.ProviderInfo -> component.readPermission
                else -> null
            }
            assertTrue("${component.name} needs $permission", permission?.startsWith(context.packageName + ".permission.") == true)
            val level = context.packageManager.getPermissionInfo(permission!!, 0).protection
            assertEquals("${component.name}: $permission", PermissionInfo.PROTECTION_SIGNATURE, level)
        }
    }

    @Test
    fun ofThePhonesPositionOnlyTheApproximateOneIsAskedFor() {
        val asked = installed.requestedPermissions.orEmpty().toSet()
        assertTrue("approximate location is asked for: $asked", android.Manifest.permission.ACCESS_COARSE_LOCATION in asked)
        // One grant from Android covers every mini-app, so the app itself can never hold more than any of them may get.
        // Internet is not looked at here: the build for these tests has it on purpose, and the build check keeps it
        // out of the others.
        assertFalse("precise location is asked for: $asked", android.Manifest.permission.ACCESS_FINE_LOCATION in asked)
        assertFalse("background location is asked for: $asked", android.Manifest.permission.ACCESS_BACKGROUND_LOCATION in asked)
        assertEquals("every permission about location: $asked", listOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), asked.filter { "LOCATION" in it })
    }

    @Test
    fun theOnlyScreenAnyoneCanOpenIsTheMainOne() {
        val open = installed.activities.orEmpty().filter { it.exported && it.permission == null }.map { it.name }
        assertEquals(listOf(MainActivity::class.java.name), open.filter { it.startsWith("dev.miniapp.") })
    }
}
