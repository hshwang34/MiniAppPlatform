package dev.miniapp.platform.ui

import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AccessTest {
    @Test
    fun anAppWhoseDescriptionCantBeReadStillHasItsAccessScreen() = runTest {
        val store = InMemoryStore()
        val app = InstalledApp("a", "test.a", "Old", "1", 1, "r1", "s", "{}", 0)
        store.transaction { it.putApp(app) }
        val gateway = Gateway(store, FakeFiles(), { error("Not used") }, FakeClock())
        // From here the person can remove it, and turn the assistant's access off.
        assertEquals(AppAccess(app, manifest = null, AssistantAccess()), gateway.accessOf("a"))
    }
}
