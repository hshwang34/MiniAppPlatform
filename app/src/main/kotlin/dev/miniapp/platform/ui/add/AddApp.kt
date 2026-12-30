package dev.miniapp.platform.ui.add

import dev.miniapp.core.Arrival
import android.content.Context
import android.net.Uri
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.platform.install.InstallQuestion
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.NewApps
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.studio.door.InstallResult
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** @param from where the package comes from, for the question. */
class Asked(val question: InstallQuestion, val from: String)

/** Adds an app from the Playground or from a file, with the same question as an app from Studio. */
@HiltViewModel
class AddViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val installer: Installer,
    private val gateway: Gateway,
    private val newApps: NewApps,
    private val readyApps: ReadyApps,
    @DoorScope private val scope: CoroutineScope,
) : PlatformViewModel() {
    val catalog get() = installer.catalog
    private val _asked = MutableStateFlow<Asked?>(null)
    val asked: StateFlow<Asked?> = _asked.asStateFlow()

    private val _added = MutableStateFlow<String?>(null)
    /** The package ID of an app that was just installed, until its tile has been shown. */
    val added: StateFlow<String?> = _added.asStateFlow()

    private val _new = MutableStateFlow<InstalledApp?>(null)
    /** An app that is new on this phone, wherever it came from, or one that an update took the assistant's access from. The assistant can't use it until the person says so. */
    val new: StateFlow<InstalledApp?> = _new.asStateFlow()

    private val _more = MutableStateFlow(0)
    /** How many more wait to be told about for the same reason as [new]. The card counts them, so allowing one visibly gets on. */
    val more: StateFlow<Int> = _more.asStateFlow()

    /** Apps that are told about because an update turned the assistant's access off, and not because they are new. */
    val turnedOff get() = newApps.turnedOff

    private val _checking = MutableStateFlow(false)
    /** From the tap until there is a question or a reason why not. */
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    init {
        combine(gateway.version, newApps.waiting) { _, waiting -> waiting }.onEach { waiting ->
            attempt {
                val apps = if (waiting.isEmpty()) emptyMap() else gateway.apps().associateBy { it.appId }
                // Some may be gone again before anybody saw them. And once the assistant may use one, there is nothing
                // left to tell about it.
                newApps.introduced(waiting.filter { id -> id !in apps || gateway.assistantAccess(id).run { read || change } })
                val next = newApps.waiting.value.firstNotNullOfOrNull(apps::get)
                _more.value = (alike(next).size - 1).coerceAtLeast(0)
                _new.value = next
            }
        }.launchIn(viewModelScope)
    }

    fun fromFile(file: Uri) = check { ask("a file", Arrival.FILE, null, null) { context.contentResolver.openInputStream(file) ?: throw IOException("No file") } }

    fun fromPlayground(packageId: String) = check {
        val ready = readyApps.find(packageId) ?: return@check tell("This app isn't here any more.")
        ask("the Playground", Arrival.PLAYGROUND, packageId, ready.pkg.manifest.versionCode, ready.open)
    }

    fun shown() {
        _added.value = null
    }

    /** The person closed what was told about the app that is [new], and with it about the ones that were counted there. */
    fun introduced() = newApps.introduced(alike(new.value))

    /** The waiting apps that are told about for the same reason as [app], and [app] itself. */
    private fun alike(app: InstalledApp?): List<String> {
        val off = newApps.turnedOff.value
        return if (app == null) emptyList() else newApps.waiting.value.filter { (it in off) == (app.appId in off) }
    }

    /** For the first launch, which explains the assistant in its own way. */
    fun introducedAll() = newApps.introduced(newApps.waiting.value)

    private fun check(ask: suspend () -> Unit) = attempt {
        // One question at a time, however quickly the button is tapped.
        if (checking.value || asked.value != null) return@attempt
        dismissProblem()
        _checking.value = true
        try {
            ask()
            asked.value?.question?.run { combine(plan, answer) { asks, told -> asks != null || told != null }.first { it } }
        } finally {
            _checking.value = false
        }
    }

    private fun ask(from: String, arrival: Arrival, packageId: String?, version: Int?, open: () -> InputStream) {
        val now = Asked(InstallQuestion(installer, scope, arrival), from)
        _asked.value = now
        now.question.read(packageId, version, open)
        viewModelScope.launch {
            val answer = now.question.answer.filterNotNull().first()
            _asked.value = null
            when (answer.result) {
                InstallResult.INSTALLED -> _added.value = answer.app?.packageId
                InstallResult.REFUSED -> tell(answer.message ?: "Nothing was installed.")
                else -> Unit
            }
        }
    }

    override fun onCleared() {
        asked.value?.question?.leave()
    }
}
