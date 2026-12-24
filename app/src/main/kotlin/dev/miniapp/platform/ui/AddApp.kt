package dev.miniapp.platform.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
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
    private val readyApps: ReadyApps,
    @DoorScope private val scope: CoroutineScope,
) : PlatformViewModel() {
    val asked = MutableStateFlow<Asked?>(null)

    /** The package ID of an app that was just installed, until its tile has been shown. */
    val added = MutableStateFlow<String?>(null)

    fun fromFile(file: Uri) = ask("a file", null, null) { context.contentResolver.openInputStream(file) ?: throw IOException("No file") }

    fun fromPlayground(packageId: String) = attempt {
        val ready = readyApps.find(packageId) ?: return@attempt
        ask("the Playground", packageId, ready.pkg.manifest.versionCode, ready.open)
    }

    fun shown() {
        added.value = null
    }

    private fun ask(from: String, packageId: String?, version: Int?, open: () -> InputStream) {
        // One question at a time, however quickly the button is tapped.
        if (asked.value != null) return
        dismissProblem()
        val now = Asked(InstallQuestion(installer, scope), from)
        asked.value = now
        now.question.read(packageId, version, open)
        viewModelScope.launch {
            val answer = now.question.answer.filterNotNull().first()
            asked.value = null
            when (answer.result) {
                InstallResult.INSTALLED -> added.value = answer.app?.packageId
                InstallResult.REFUSED -> tell(answer.message ?: "Nothing was installed.")
                else -> Unit
            }
        }
    }

    override fun onCleared() {
        asked.value?.question?.leave()
    }
}
