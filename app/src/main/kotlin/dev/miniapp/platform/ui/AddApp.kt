package dev.miniapp.platform.ui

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
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.studio.door.InstallResult
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** @param from where the package comes from, for the question. */
class Asked(val question: InstallQuestion, val from: String)

/** Adds an app from the Playground or from a file, with the same question as an app from Studio. */
@HiltViewModel
class AddViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val installer: Installer,
    private val gateway: Gateway,
    private val readyApps: ReadyApps,
    @DoorScope private val scope: CoroutineScope,
) : PlatformViewModel() {
    val asked = MutableStateFlow<Asked?>(null)

    /** The package ID of an app that was just installed, until its tile has been shown. */
    val added = MutableStateFlow<String?>(null)

    /** An app that is new on this phone. The assistant can't use it until the person says so. */
    val new = MutableStateFlow<InstalledApp?>(null)

    /** From the tap until there is a question or a reason why not. */
    val checking = MutableStateFlow(false)

    fun fromFile(file: Uri) = check { ask("a file", null, null) { context.contentResolver.openInputStream(file) ?: throw IOException("No file") } }

    fun fromPlayground(packageId: String) = check {
        val ready = readyApps.find(packageId) ?: return@check tell("This app isn't here any more.")
        ask("the Playground", packageId, ready.pkg.manifest.versionCode, ready.open)
    }

    fun shown() {
        added.value = null
    }

    fun introduced() {
        new.value = null
    }

    private fun check(ask: suspend () -> Unit) = attempt {
        // One question at a time, however quickly the button is tapped.
        if (checking.value || asked.value != null) return@attempt
        dismissProblem()
        checking.value = true
        try {
            ask()
            asked.value?.question?.run { combine(plan, answer) { asks, told -> asks != null || told != null }.first { it } }
        } finally {
            checking.value = false
        }
    }

    private fun ask(from: String, packageId: String?, version: Int?, open: () -> InputStream) {
        val now = Asked(InstallQuestion(installer, scope), from)
        asked.value = now
        now.question.read(packageId, version, open)
        viewModelScope.launch {
            val answer = now.question.answer.filterNotNull().first()
            val isNew = now.question.plan.value?.replaces == null
            asked.value = null
            when (answer.result) {
                InstallResult.INSTALLED -> {
                    val id = answer.app?.packageId
                    // First, so that whoever shows the new app knows about it.
                    if (isNew) attempt { new.value = gateway.apps().find { it.packageId == id } }.join()
                    added.value = id
                }
                InstallResult.REFUSED -> tell(answer.message ?: "Nothing was installed.")
                else -> Unit
            }
        }
    }

    override fun onCleared() {
        asked.value?.question?.leave()
    }
}
