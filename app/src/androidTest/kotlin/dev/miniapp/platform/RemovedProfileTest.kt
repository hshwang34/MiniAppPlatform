package dev.miniapp.platform

import android.content.Context
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import dagger.hilt.android.EntryPointAccessors
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.web.MiniAppPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The browser can't delete a profile that was used since the process started, so the next process has to. Each test
 * needs its own process: run [removeAnAppThatWasOpen] first, and then [itsProfileIsGoneAfterARestart] with a second
 * command. In one run together, the second one is skipped.
 */
@RunWith(AndroidJUnit4::class)
class RemovedProfileTest {
    private val fixtures = TestPlatform()
    private val context = fixtures.context
    private val app = EntryPointAccessors.fromApplication(context, TestAccess::class.java)
    private val notes = context.getSharedPreferences("removed-profile-test", Context.MODE_PRIVATE)

    @After
    fun close() = fixtures.close()

    @Test
    fun removeAnAppThatWasOpen() = runBlocking<Unit> {
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
        val quickLog = fixtures.install("quick-log")
        fixtures.open(quickLog).apply { waitForText("Save") }.close()
        assertTrue("it never had a profile", MiniAppPage.profileName(quickLog.appId) in profiles())
        // The same app in the real platform, whose next start has to finish this.
        val row = quickLog.copy(packageId = "test.removed-profile")
        RoomStore(app.database()).transaction { it.putApp(row) }
        app.remover().remove(quickLog.appId)
        fixtures.deleteFiles(quickLog)
        notes.edit().putString(ID, quickLog.appId).putInt(PROCESS, Process.myPid()).commit()
    }

    @Test
    fun itsProfileIsGoneAfterARestart() = runBlocking<Unit> {
        val appId = notes.getString(ID, null)
        assumeTrue("Run removeAnAppThatWasOpen first", appId != null)
        assumeTrue("This needs a new process", notes.getInt(PROCESS, 0) != Process.myPid())
        // Nothing is called here. The start of the app does it.
        withTimeout(20_000) { while (MiniAppPage.profileName(appId!!) in profiles()) delay(100) }
        notes.edit().clear().commit()
    }

    private suspend fun profiles(): List<String> =
        withContext(Dispatchers.Main) { ProfileStore.getInstance().allProfileNames }

    private companion object {
        const val ID = "appId"
        const val PROCESS = "process"
    }
}
