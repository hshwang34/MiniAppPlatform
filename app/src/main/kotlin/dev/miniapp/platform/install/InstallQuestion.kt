package dev.miniapp.platform.install

import dev.miniapp.core.Arrival
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Refusal
import dev.miniapp.studio.door.InstallResult
import dev.miniapp.studio.door.StudioAnswer
import dev.miniapp.studio.door.KnownApp
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One package that Studio handed over, from reading it to the answer. Nothing is installed before [install].
 *
 * @param scope outlives the screen, so that an install the person asked for is finished whatever closes.
 * @param arrival how the package came to this phone.
 */
class InstallQuestion(
    private val installer: Installer,
    private val scope: CoroutineScope,
    private val arrival: Arrival = Arrival.FILE,
) {
    private val _plan = MutableStateFlow<InstallPlan?>(null)

    /** What to ask the person. Null while the package is being checked. */
    val plan: StateFlow<InstallPlan?> = _plan.asStateFlow()

    private val _answer = MutableStateFlow<StudioAnswer?>(null)
    val answer: StateFlow<StudioAnswer?> = _answer.asStateFlow()

    /** Taken by a tap on Install or by leaving, whichever comes first. */
    private val decided = AtomicBoolean()

    /** The person left while the package was checked again, so nobody is there for a second question. */
    @Volatile private var left = false

    /** @param packageId what this has to be, with its [version], or null if the person chose the file. */
    fun read(packageId: String?, version: Int?, open: () -> InputStream) = answering("This app couldn't be checked.") {
        val pkg = try {
            installer.read(open)
        } catch (_: IOException) {
            return@answering refused("The package can't be read any more. Nothing was installed.")
        } catch (_: SecurityException) {
            return@answering refused("The package can't be read any more. Nothing was installed.")
        }
        if (packageId != null && (pkg.manifest.id != packageId || pkg.manifest.versionCode != version)) {
            return@answering refused("This is not the app that was asked for. Nothing was installed.")
        }
        _plan.value = installer.check(pkg, arrival)
        null
    }

    /** @param shown what the person saw when they tapped. If that is no longer true, they are asked again. */
    fun install(shown: InstallPlan) {
        if (shown != plan.value || !decided.compareAndSet(false, true)) return
        answering("The install didn't finish. Look at your apps before you try again.") {
            val now = installer.check(shown.pkg, arrival)
            if (now != shown) {
                _plan.value = now
                decided.set(false)
                if (left) leave()
                return@answering null
            }
            val done = installer.install(shown.pkg, arrival)
            StudioAnswer(InstallResult.INSTALLED, done.app.forStudio(), done.accessTurnedOff)
        }
    }

    /** @return false when an install is already under way, whose own answer follows. */
    fun leave(): Boolean {
        left = true
        if (!decided.compareAndSet(false, true)) return false
        _answer.compareAndSet(null, StudioAnswer(InstallResult.DECLINED))
        return true
    }

    private fun answering(otherwise: String, block: suspend () -> StudioAnswer?) {
        scope.launch {
            val answer = try {
                block()
            } catch (e: Refusal) {
                refused(e.message)
            } catch (_: Exception) {
                refused(otherwise)
            }
            if (answer != null) _answer.compareAndSet(null, answer)
        }
    }

    private fun refused(message: String) = StudioAnswer(InstallResult.REFUSED, message = message)
}

internal fun InstalledApp.forStudio() = KnownApp(packageId, name, versionCode)
