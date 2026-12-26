package dev.miniapp.platform

import org.junit.Assert.assertSame
import java.io.File
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.core.Refusal
import dev.miniapp.core.Gateway
import dev.miniapp.catalog.Catalog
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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
        // Only words that the person chose go along, beside the mark that makes Android show Studio afresh.
        assertEquals(setOf("make"), started.single().extras?.keySet())
        assertTrue(here.openStudio("Count my tea".repeat(100), OtherApp.TRUSTED))
        assertEquals(setOf("make", "words"), started.last().extras?.keySet())
        assertEquals(500, started.last().getStringExtra("words")?.length)
    }

    @Test
    fun anUpdateThatTurnsAccessOffSaysSo() {
        val installs = AtomicInteger()
        val closes = AtomicInteger()
        val pkg = platform.reader.read(platform.packageOf("quick-log").inputStream())
        val old = runBlocking { platform.gateway.install(pkg) }.copy(name = "Old Log", version = "0.9")
        platform.deleteFiles(old)
        sheet(InstallPlan(pkg, old, turnsAccessOff = true), installs, closes) {
            compose.onNodeWithText("Update Quick Log?").assertIsDisplayed()
            compose.onNodeWithText("From version 0.9 to ${pkg.manifest.version}. What you saved stays.").assertIsDisplayed()
            compose.onNodeWithText("New name. It was called Old Log.").assertIsDisplayed()
            compose.onNodeWithText("The assistant's access will be turned off").assertIsDisplayed()
            compose.onNodeWithText("3 of the 5 change what you saved, and 2 of them can delete it.").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Show all 5").performScrollTo().performClick()
            compose.onNodeWithText("“Add entry” (can change or delete what you saved)").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Not now").performClick()
            compose.waitUntil(5_000) { closes.get() == 1 }
            assertEquals(0, installs.get())
        }
    }

    @Test
    fun installWorksOnlyOnceEverythingWasOnTheScreen() {
        val installs = AtomicInteger()
        val signer = TestSigner()
        val types = (1..20).joinToString(",") {
            """{"name":"t$it","title":"Type $it","schema":{"type":"object","properties":{"a":{"type":"string","maxLength":9}},"additionalProperties":false}}"""
        }
        val long = TestPackage(
            """{"formatVersion":1,"id":"test.long","name":"Long","version":"1","versionCode":1,"access":[{"capability":"records","reason":"r"}],"dataTypes":[$types],"tools":[]}""",
        ).build(signer)
        val pkg = PackageReader(listOf(signer.publicKey)).read(long.inputStream())
        sheet(InstallPlan(pkg, null, turnsAccessOff = false), installs, AtomicInteger()) {
            compose.onNodeWithText("Install Long?").assertIsDisplayed()
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Scroll to the end", substring = true)).fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText("Install").assertIsNotEnabled().performClick()
            assertEquals(0, installs.get())
            compose.onNodeWithText("Type 20: a").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("package").performTouchInput { swipeUp() }
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText("Install") and isEnabled()).fetchSemanticsNodes().size == 1
            }
            compose.onNodeWithText("Install").performClick()
            assertEquals(1, installs.get())
        }
    }

    @Test
    fun manyToolsDontHideInstallAndCanAllBeRead() {
        val installs = AtomicInteger()
        val signer = TestSigner()
        val tools = (1..12).joinToString(",") {
            """{"name":"t$it","title":"Tool $it","description":"d","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":${it < 12}}}"""
        }
        val pkg = PackageReader(listOf(signer.publicKey)).read(
            TestPackage("""{"formatVersion":1,"id":"test.many","name":"Many","version":"1","versionCode":1,"access":[],"dataTypes":[],"tools":[$tools]}""").build(signer).inputStream(),
        )
        sheet(InstallPlan(pkg, null, turnsAccessOff = false), installs, AtomicInteger()) {
            compose.onNodeWithText("One of the 12 can change or delete what you saved.").assertIsDisplayed()
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Install") and isEnabled()).fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText("Show all 12").performClick()
            compose.onNodeWithText("“Tool 12” (can change or delete what you saved)").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Install").assertIsDisplayed().performClick()
            assertEquals(1, installs.get())
        }
    }

    // The catalog as it ships holds health and own addresses back.

    @Test
    fun withTheShippedCatalogTheQuestionNamesNoHealthAndNoAddress() {
        val health = """{"capability":"block","name":"health","operations":["steps","sleep"],"days":30,"reason":"Counts your walks."}"""
        val pkg = platform.read(BlocksTest.manifest("Run planner", BlocksTest.RECORDS, health, BlocksTest.WEATHER, BlocksTest.WEB))
        fun shown(text: String) = compose.onAllNodes(hasText(text, substring = true, ignoreCase = true))
            .fetchSemanticsNodes(atLeastOneRootRequired = false).size
        sheet(InstallPlan(pkg, null, turnsAccessOff = false), AtomicInteger(), AtomicInteger(), Catalog.standard) {
            compose.waitUntil(5_000) { shown("Install Run planner?") > 0 }
            compose.waitUntil(5_000) { shown("It can reach only Weather (Open-Meteo).") > 0 }
            for (held in listOf("health", "steps", "sleep", "walks", "address", "example.org", "fixtures")) {
                assertEquals("the question says \"$held\"", 0, shown(held))
            }
        }
        // Control: the same package with everything released names both.
        sheet(InstallPlan(pkg, null, turnsAccessOff = false), AtomicInteger(), AtomicInteger()) {
            compose.waitUntil(5_000) { shown("Your health data") > 0 }
            compose.waitUntil(5_000) { shown(BlocksTest.ADDRESS) > 0 }
        }
    }

    @Test
    fun aPackageThatNeedsWhatTheShippedCatalogHoldsBackIsRefused() = runBlocking<Unit> {
        val health = """{"capability":"block","name":"health","operations":["steps"],"days":7,"reason":"Counts your walks."}"""
        // The gateway and the installer as the app that people get has them.
        val shipped = Gateway(platform.store, DiskAppFiles(File(context.cacheDir, "shipped")), { error("Nothing runs") }, PhoneClock)
        assertSame(Catalog.standard, shipped.catalog)
        for (asked in listOf(health, BlocksTest.WEB)) {
            val pkg = platform.read(BlocksTest.manifest("Run planner", BlocksTest.RECORDS, asked))
            val refusal = runCatching { shipped.install(pkg) }.exceptionOrNull()
            assertTrue("$asked: $refusal", refusal is Refusal && "This app needs a newer version of MiniApps." in refusal.message.orEmpty())
        }
        assertEquals(emptyList<Any>(), shipped.apps())
    }

    private fun sheet(
        plan: InstallPlan, installs: AtomicInteger, closes: AtomicInteger, catalog: Catalog = platform.catalog, test: () -> Unit,
    ) =
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    PlatformTheme {
                        InstallSheet(plan, "Studio", catalog, { installs.incrementAndGet() }, { closes.incrementAndGet() })
                    }
                }
            }
            test()
        }
}
