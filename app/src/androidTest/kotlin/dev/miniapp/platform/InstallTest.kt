package dev.miniapp.platform

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.ui.add.AddViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Installs from a content address, which is what the system file picker hands over. */
@RunWith(AndroidJUnit4::class)
class InstallTest {
    private val platform = TestPlatform()
    private val resolver = platform.context.contentResolver
    private val saved = mutableListOf<Uri>()

    @After
    fun close() {
        saved.forEach { resolver.delete(it, null, null) }
        platform.close()
    }

    @Test
    fun aValidPackageIsInstalledOnlyAfterAYes() = runBlocking<Unit> {
        val file = save(platform.packageOf("quick-log"))
        val add = model()
        withContext(Dispatchers.Main) { add.fromFile(file) }
        val question = withTimeout(10_000) { add.asked.filterNotNull().first() }.question
        val plan = withTimeout(10_000) { question.plan.filterNotNull().first() }
        assertEquals("asking installs nothing", 0, platform.gateway.apps().size)
        question.install(plan)
        assertEquals("dev.miniapp.quick-log", withTimeout(10_000) { add.added.filterNotNull().first() })
        assertNull(add.problem.value)
        val app = platform.gateway.board().single()
        assertEquals("Quick Log", app.app.name)
        assertEquals(0, app.savedItems)
        platform.deleteFiles(app.app)
    }

    @Test
    fun aNoInstallsNothing() = runBlocking<Unit> {
        val file = save(platform.packageOf("quick-log"))
        val add = model()
        withContext(Dispatchers.Main) { add.fromFile(file) }
        val question = withTimeout(10_000) { add.asked.filterNotNull().first() }.question
        withTimeout(10_000) { question.plan.filterNotNull().first() }
        question.leave()
        withTimeout(10_000) { add.asked.first { it == null } }
        assertEquals(0, platform.gateway.apps().size)
    }

    @Test
    fun aTamperedPackageIsRefusedWithAReason() = runBlocking<Unit> {
        val bytes = platform.packageOf("quick-log")
        bytes[bytes.size / 2] = (bytes[bytes.size / 2] + 1).toByte()
        val add = model()
        withContext(Dispatchers.Main) { add.fromFile(save(bytes)) }
        withTimeout(10_000) { add.problem.filterNotNull().first() }
        assertEquals(0, platform.gateway.apps().size)
    }

    private suspend fun model() = withContext(Dispatchers.Main) {
        val none = object : ReadyApps.Files {
            override fun names() = emptyList<String>()
            override fun open(name: String) = error("Not used")
        }
        AddViewModel(
            platform.context,
            platform.installer,
            platform.gateway,
            platform.newApps,
            ReadyApps(platform.reader, none),
            CoroutineScope(Dispatchers.Default),
        )
    }

    private fun save(bytes: ByteArray): Uri {
        val name = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, "test.miniapp") }
        val file = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, name)!!
        saved += file
        resolver.openOutputStream(file)!!.use { it.write(bytes) }
        return file
    }
}
