package dev.miniapp.studio

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.Picture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What stands at one place on the screen while the picture for it changes. Runs without Android. */
@OptIn(ExperimentalCoroutinesApi::class)
class LoadedTest {
    private val clock = BroadcastFrameClock()
    private var frames = 0L

    private fun frame() {
        Snapshot.sendApplyNotifications()
        clock.sendFrame(++frames)
    }

    private fun composing(block: TestScope.(Recomposer) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val recomposer = Recomposer(coroutineContext + clock)
        val running = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        try {
            block(recomposer)
        } finally {
            recomposer.cancel()
            running.join()
        }
    }

    private object Nothing : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    @Test
    fun `each version shows its own picture, also when its screens are called the same`() = composing { recomposer ->
        fun draft(number: Int, picture: String) = BuilderEvent.Draft(
            id = number,
            version = "v$number",
            name = "Lent",
            description = "What you lent.",
            screens = listOf(BuilderEvent.DraftScreen("shelf", "Shelf", Picture(picture, 390, 844, "The shelf"))),
        )
        val drafts = listOf(draft(1, "f_one"), draft(2, "f_two"))
        var version by mutableStateOf("v1")
        var seen: String? = null
        val composition = Composition(Nothing, recomposer)
        composition.setContent {
            val screen = shown(drafts, version, "shelf", null)!!.screen!!
            seen = loaded(screen.picture.fileId, again = null) { "the drawing ${screen.picture.fileId}" }?.getOrNull()
        }
        repeat(3) { frame() }
        assertEquals("the drawing f_one", seen)
        version = "v2"
        repeat(3) { frame() }
        assertEquals("the drawing f_two", seen)
        version = "v1"
        repeat(3) { frame() }
        assertEquals("the drawing f_one", seen)
        composition.dispose()
    }

    @Test
    fun `the picture of another version is never shown while its own is loading or missing`() =
        composing { recomposer ->
            val second = CompletableDeferred<String?>()
            var id by mutableStateOf("f_one")
            var seen: Result<String?>? = null
            val composition = Composition(Nothing, recomposer)
            composition.setContent { seen = loaded(id, again = null) { if (id == "f_one") "one" else second.await() } }
            repeat(3) { frame() }
            assertEquals("one", seen?.getOrNull())
            id = "f_two"
            repeat(3) { frame() }
            assertNull("still loading", seen)
            second.complete(null)
            repeat(3) { frame() }
            assertEquals("couldn't be loaded", Result.success(null), seen)
            composition.dispose()
        }

    @Test
    fun `what is there isn't loaded again, and what is missing is`() = composing { recomposer ->
        var again by mutableStateOf(0)
        var asked = 0
        var seen: Result<String?>? = null
        val composition = Composition(Nothing, recomposer)
        composition.setContent { seen = loaded("f_one", again) { if (++asked < 2) null else "one" } }
        repeat(3) { frame() }
        assertEquals(Result.success(null), seen)
        repeat(2) {
            again++
            repeat(3) { frame() }
        }
        assertEquals("one", seen?.getOrNull())
        assertEquals(2, asked)
        composition.dispose()
    }
}
