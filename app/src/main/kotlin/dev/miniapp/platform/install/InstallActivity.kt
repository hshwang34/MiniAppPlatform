package dev.miniapp.platform.install

import dev.miniapp.core.Arrival
import dev.miniapp.screens.MainLook
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.assistant.door.Door
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.assistant.CallerCheck
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.studio.door.StudioAnswer
import dev.miniapp.studio.door.StudioDoor
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The platform's own question before an app from Studio is installed. Android lets in only holders of a
 * signature permission, and this checks again who is waiting for the answer.
 */
@AndroidEntryPoint
class InstallActivity : ComponentActivity() {
    @Inject lateinit var installer: Installer
    @Inject @DoorScope lateinit var scope: CoroutineScope
    private var question: InstallQuestion? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Until there is an answer, closing for any reason says "not known".
        setResult(RESULT_CANCELED)
        // Android makes this screen again after the platform was stopped. What the person was asked is gone by
        // then, and nobody can tell whether they had answered. Later intents are never looked at.
        if (savedInstanceState != null || !CallerCheck(this).isCompanion(callingPackage)) return finish()
        val packageId = intent.getStringExtra(StudioDoor.EXTRA_PACKAGE_ID)
        val link = intent.data
        if (packageId == null || link == null || !isFromCompanion(link)) return finish()

        enableEdgeToEdge()
        // Nothing may be drawn over the question or its buttons by another app.
        window.setHideOverlayWindows(true)
        val arrival = arrivalFromStudio(remix = intent.getBooleanExtra(StudioDoor.EXTRA_REMIX, false))
        val question = InstallQuestion(installer, scope, arrival).also { question = it }
        question.read(packageId, intent.getIntExtra(StudioDoor.EXTRA_VERSION, 0)) {
            contentResolver.openInputStream(link) ?: throw IOException("No file")
        }
        lifecycleScope.launch { answer(question.answer.filterNotNull().first()) }
        setContent {
            PlatformTheme { MainLook {
                val plan by question.plan.collectAsStateWithLifecycle()
                plan?.let { InstallSheet(it, "Studio", installer.catalog, onInstall = { question.install(it) }, onClose = { question.leave() }) }
            } }
        }
    }

    private fun answer(answer: StudioAnswer) {
        setResult(RESULT_OK, Intent().putExtra(StudioDoor.EXTRA_ANSWER, Door.json.encodeToString(answer)))
        finish()
    }

    /** Going home, opening another app or turning the screen off all count as no. */
    override fun onStop() {
        super.onStop()
        if (!isFinishing && !isChangingConfigurations) question?.leave()
    }
}

/**
 * Studio builds what the person described on this phone, so its apps count as made here. A remix started from
 * someone else's app and may still have that person's addresses, so it is asked about like an app from outside.
 * The gateway keeps that mark through later versions that come without it.
 */
internal fun arrivalFromStudio(remix: Boolean): Arrival = if (remix) Arrival.REMIX else Arrival.MADE_HERE

/**
 * True only for a link into the companion's own folder of packages. The platform reads a link with its own
 * rights, so any other link could make it open its own files, or another app's.
 */
internal fun Context.isFromCompanion(link: Uri): Boolean = link.scheme == ContentResolver.SCHEME_CONTENT &&
    link.encodedAuthority == StudioDoor.PACKAGES_AUTHORITY &&
    packageManager.resolveContentProvider(StudioDoor.PACKAGES_AUTHORITY, 0)?.packageName == Door.COMPANION_PACKAGE
