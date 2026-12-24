package dev.miniapp.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderStatus
import dev.miniapp.studio.connection.Photo
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.ScriptedBuilder
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotosTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "photos-${UUID.randomUUID()}").apply { mkdirs() }
    private var host: StudioHost? = null

    @After
    fun close() {
        host?.close()
        folder.deleteRecursively()
    }

    /** A photo as a camera makes it, with the place where it was taken. */
    private fun photo(width: Int = 3_000, height: Int = 2_000): Uri {
        val file = File(folder, "${UUID.randomUUID()}.jpg")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).run {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "52/1,30/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "13/1,24/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_MAKE, "Camera maker")
            saveAttributes()
        }
        return Uri.fromFile(file)
    }

    private fun assertClean(jpeg: ByteArray) {
        val exif = ExifInterface(jpeg.inputStream())
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
        assertFalse(jpeg.toString(Charsets.ISO_8859_1).contains("Exif"))
    }

    @Test
    fun aPhotoIsMadeSmallerAndLosesItsPlace() {
        val original = photo()
        assertNotNull(ExifInterface(original.path!!).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        val jpeg = runBlocking { readPhoto(context.contentResolver, original) }
        assertClean(jpeg)
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(1_600, bitmap.width)
        assertEquals(1_067, bitmap.height)
        assertTrue(Color.red(bitmap.getPixel(800, 500)) > 200)
    }

    @Test
    fun aSmallPhotoIsNotEnlargedAndLosesItsPlaceToo() {
        val jpeg = runBlocking { readPhoto(context.contentResolver, photo(300, 200)) }
        assertClean(jpeg)
        assertEquals(300, BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).width)
    }

    @Test
    fun somethingElseIsNotAPhoto() {
        val file = File(folder, "a.jpg").apply { writeText("not a photo") }
        assertThrows(IOException::class.java) {
            runBlocking { readPhoto(context.contentResolver, Uri.fromFile(file)) }
        }
    }

    /** Keeps what leaves the phone. */
    private class Watching(
        private val real: BuilderConnection,
        private val sent: MutableList<Photo>,
        override val isOnPhone: Boolean,
    ) : BuilderConnection by real {
        override suspend fun status() = if (isOnPhone) real.status() else BuilderStatus("real")

        override suspend fun start(requestId: String, text: String, photos: List<Photo>) =
            real.start(requestId, text, photos).also { synchronized(sent) { sent += photos } }
    }

    private fun show(sent: MutableList<Photo> = mutableListOf(), practice: Boolean = true) = StudioHost(compose) {
        Watching(ScriptedBuilder(it, { null }, 30.milliseconds), sent, practice)
    }.also {
        host = it
        it.show()
        it.waitFor("What do you want to make?")
    }

    private fun shown(description: String) =
        compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun StudioHost.add(vararg photos: Uri) {
        system.photos = photos.toList()
        compose.onNodeWithContentDescription("Add photos").performClick()
    }

    @Test
    fun photosWaitForSendAndLeaveWithoutTheirPlace() {
        val sent = mutableListOf<Photo>()
        val host = show(sent, practice = false)
        host.add(photo(), photo())
        host.waitFor("Photos go to your computer, and from there to the AI service it uses.")
        compose.waitUntil(StudioHost.TIMEOUT) { shown("Remove photo 2") }
        assertFalse("there is nothing to send without words", shown("Send"))
        host.type("Like this diary")
        compose.onNodeWithContentDescription("Remove photo 2").performClick()
        compose.waitUntil(StudioHost.TIMEOUT) { !shown("Remove photo 2") }
        assertTrue(sent.isEmpty())

        compose.onNodeWithContentDescription("Send").assertIsEnabled().performClick()
        compose.waitUntil(StudioHost.TIMEOUT) { synchronized(sent) { sent.isNotEmpty() } }
        assertClean(sent.single().jpeg)
        compose.waitUntil(StudioHost.TIMEOUT) { !shown("Remove photo 1") }
    }

    @Test
    fun unsentPhotosAreThereAfterARestart() {
        val host = show()
        host.add(photo())
        host.waitFor("Photos stay on this phone")
        compose.waitUntil(StudioHost.TIMEOUT) { shown("Remove photo 1") }
        host.restart()
        compose.waitUntil(StudioHost.TIMEOUT) { shown("Remove photo 1") }
    }

    @Test
    fun morePhotosThanTheAiLooksAtIsSaid() {
        // The scripted builder doesn't hand photos back, so this one does.
        val host = StudioHost(compose) { folder ->
            object : BuilderConnection by ScriptedBuilder(folder, { null }, 30.milliseconds) {
                private val real = ScriptedBuilder(folder, { null }, 30.milliseconds)
                override val isOnPhone = false
                override suspend fun status() = BuilderStatus("real")
                override suspend fun start(requestId: String, text: String, photos: List<Photo>) =
                    real.start(requestId, text, photos)

                override fun events(projectId: String, after: Int, onOpen: () -> Unit) =
                    real.events(projectId, after, onOpen).map {
                        if (it !is BuilderEvent.Said) it
                        else it.copy(photos = List(4) { n -> Picture("f_${"0".repeat(32)}", 1, 1, "Photo $n") })
                    }
            }
        }
        this.host = host
        host.show()
        host.waitFor("What do you want to make?")
        host.say("My year")
        host.waitFor("Pick a layout")
        assertFalse(host.shows("newest 4 photos"))
        host.add(photo(300, 200))
        host.waitFor("The AI looks at the newest 4 photos")
    }

    @Test
    fun onlyFourPhotosFit() {
        val host = show()
        host.add(*Array(5) { photo(300, 200) })
        host.waitFor("Only 4 photos fit")
        compose.waitUntil(StudioHost.TIMEOUT) { shown("Remove photo 4") }
        assertFalse(shown("Remove photo 5"))
        compose.onNodeWithContentDescription("Add photos").assertIsNotEnabled()
    }

    @Test
    fun aPhotoThatCantBeReadIsSaid() {
        val host = show()
        host.add(Uri.fromFile(File(folder, "gone.jpg")))
        host.waitFor("Some photos couldn't be read")
        assertFalse(shown("Remove photo 1"))
    }
}
