package dev.miniapp.platform

import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.assistant.CallerCheck
import dev.miniapp.platform.install.InstallActivity
import dev.miniapp.platform.install.InstallPlan
import dev.miniapp.platform.install.InstallSheet
import dev.miniapp.platform.install.isFromCompanion
import dev.miniapp.platform.ui.openStudio
import dev.miniapp.studio.door.StudioDoor
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Who may ask to install, and what the person sees. The companion's own tests go through both apps. */
@RunWith(AndroidJUnit4::class)
class InstallScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val platform = TestPlatform()
    private val context = platform.context

    @After
    fun close() = platform.close()

    private fun request() = Intent(context, InstallActivity::class.java)
        .setData(Uri.parse("content://${StudioDoor.PACKAGES_AUTHORITY}/packages/a.miniapp"))
        .putExtra(StudioDoor.EXTRA_PACKAGE_ID, "dev.miniapp.quick-log")
        .putExtra(StudioDoor.EXTRA_VERSION, 2)

    @Test
    fun aCallerThatIsNotTheCompanionGetsNothing() {
        // This app asks itself. It has the permission and the right signature, but not the right name.
        ActivityScenario.launchActivityForResult<InstallActivity>(request()).use {
            assertEquals(Activity.RESULT_CANCELED, it.result.resultCode)
            assertNull(it.result.resultData)
        }
    }

    @Test
    fun aStartWithoutACallerGetsNothing() {
        ActivityScenario.launch<InstallActivity>(request()).use {
            assertEquals(Lifecycle.State.DESTROYED, it.state)
        }
    }

    @Test
    fun onlyTheCompanionsNameWithItsSignatureCounts() {
        val callers = CallerCheck(context)
        for (name in listOf(null, "", "android", context.packageName, "com.android.settings")) {
            assertFalse("$name", callers.isCompanion(name))
        }
    }

    @Test
    fun linksToAnywhereElseAreNotOpened() {
        val folder = StudioDoor.PACKAGES_AUTHORITY
        for (link in listOf(
            "file:///data/data/${context.packageName}/databases/platform.db",
            "content://${context.packageName}.androidx-startup/x",
            "content://media/external/downloads/1",
            "content://0@$folder/packages/a.miniapp",
            "content://$folder.evil/packages/a.miniapp",
            "content://$folder@evil/packages/a.miniapp",
            "content:$folder/packages/a.miniapp",
            "https://$folder/packages/a.miniapp",
            "/packages/a.miniapp",
        )) assertFalse(link, context.isFromCompanion(Uri.parse(link)))
    }

    @Test
    fun onlyThisAppMayOpenStudioAndNobodyElseHoldsEitherPermission() {
        val packages = context.packageManager
        fun holders(name: String) = packages
            .getPackagesHoldingPermissions(arrayOf("${context.packageName}.permission.$name"), 0).map { it.packageName }
        assertEquals(listOf(context.packageName), holders("OPEN_STUDIO"))
        assertEquals(emptyList<String>(), holders("USE_STUDIO_DOOR") - Door.COMPANION_PACKAGE)
    }

    @Test
    fun onlyTheRealCompanionIsOpenedForStudio() {
        val started = mutableListOf<Intent>()
        val here = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent, options: Bundle?) { started += intent }
        }
        assertFalse(here.openStudio(companion = OtherApp.OTHER_SIGNER))
        assertFalse(here.openStudio(companion = OtherApp.MISSING))
        assertEquals(0, started.size)
        assertTrue(here.openStudio(companion = OtherApp.TRUSTED))
        assertEquals(Door.COMPANION_PACKAGE, started.single().`package`)
        // Only words that the person chose go along, and nothing else.
        assertNull(started.single().extras)
        assertTrue(here.openStudio("Count my tea".repeat(100), OtherApp.TRUSTED))
        assertEquals(setOf("words"), started.last().extras?.keySet())
        assertEquals(500, started.last().getStringExtra("words")?.length)
    }

    @Test
    fun anUpdateThatTurnsAccessOffSaysSo() {
        val installs = AtomicInteger()
        val closes = AtomicInteger()
        val pkg = platform.reader.read(platform.packageOf("quick-log").inputStream())
        val old = runBlocking { platform.gateway.install(pkg) }.copy(version = "0.9")
        platform.deleteFiles(old)
        sheet(InstallPlan(pkg, old, turnsAccessOff = true), installs, closes) {
            compose.onNodeWithText("Update Quick Log?").assertIsDisplayed()
            compose.onNodeWithText("From version 0.9 to ${pkg.manifest.version}. What you saved stays.").assertIsDisplayed()
            compose.onNodeWithText("The assistant's access will be turned off").assertIsDisplayed()
            compose.onNodeWithText("Add entry (changes what you saved)").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Don't update").performClick()
            compose.waitUntil(5_000) { closes.get() == 1 }
            assertEquals(0, installs.get())
        }
    }

    @Test
    fun installWorksOnlyOnceEverythingWasOnTheScreen() {
        val installs = AtomicInteger()
        val signer = TestSigner()
        val tools = (1..40).joinToString(",") {
            """{"name":"t$it","title":"Tool $it","description":"d","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":true}}"""
        }
        val long = TestPackage(
            """{"formatVersion":1,"id":"test.long","name":"Long","version":"1","versionCode":1,"access":[],"dataTypes":[],"tools":[$tools]}""",
        ).build(signer)
        val pkg = PackageReader(listOf(signer.publicKey)).read(long.inputStream())
        sheet(InstallPlan(pkg, null, turnsAccessOff = false), installs, AtomicInteger()) {
            compose.onNodeWithText("Install Long?").assertIsDisplayed()
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Scroll to the end", substring = true)).fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText("Install Long").assertIsNotEnabled().performClick()
            assertEquals(0, installs.get())
            compose.onNodeWithText("The assistant's access starts off.").performScrollTo()
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText("Install Long") and isEnabled()).fetchSemanticsNodes().size == 1
            }
            compose.onNodeWithText("Install Long").performClick()
            assertEquals(1, installs.get())
        }
    }

    private fun sheet(plan: InstallPlan, installs: AtomicInteger, closes: AtomicInteger, test: () -> Unit) =
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    PlatformTheme {
                        InstallSheet(plan, "Studio", { installs.incrementAndGet() }, { closes.incrementAndGet() })
                    }
                }
            }
            test()
        }
}
