package dev.miniapp.platform

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.platform.ui.LibraryViewModel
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
    fun aValidPackageAppearsInTheLibrary() = runBlocking<Unit> {
        val model = model()
        withContext(Dispatchers.Main) { model.install(save(platform.packageOf("quick-log"))) }
        val apps = withTimeout(10_000) { model.apps.filterNotNull().first { it.isNotEmpty() } }
        assertEquals("Quick Log", apps.single().app.name)
        assertNull(model.problem.value)
        assertEquals(0, apps.single().savedItems)
        platform.deleteFiles(apps.single().app)
    }

    @Test
    fun aTamperedPackageIsRefusedWithAReason() = runBlocking<Unit> {
        val bytes = platform.packageOf("quick-log")
        bytes[bytes.size / 2] = (bytes[bytes.size / 2] + 1).toByte()
        val model = model()
        withContext(Dispatchers.Main) { model.install(save(bytes)) }
        withTimeout(10_000) { model.problem.filterNotNull().first() }
        assertEquals(0, platform.gateway.apps().size)
    }

    private suspend fun model() = withContext(Dispatchers.Main) {
        LibraryViewModel(platform.context, platform.gateway, platform.installer)
    }

    private fun save(bytes: ByteArray): Uri {
        val name = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, "test.miniapp") }
        val file = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, name)!!
        saved += file
        resolver.openOutputStream(file)!!.use { it.write(bytes) }
        return file
    }
}
