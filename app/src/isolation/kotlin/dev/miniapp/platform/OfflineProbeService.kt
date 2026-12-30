package dev.miniapp.platform

import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ResultReceiver
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.IntentCompat
import dev.miniapp.platform.web.OfflineCheck

/** Only for tests. Loads a page without any of our guards, in a process that Android refuses the internet. */
class OfflineProbeService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val page = intent?.getStringExtra(EXTRA_PAGE) ?: return START_NOT_STICKY
        val answer = IntentCompat.getParcelableExtra(intent, EXTRA_ANSWER, ResultReceiver::class.java)!!
        // Two processes can't share a WebView folder. This process loads one page and nothing else.
        WebView.setDataDirectorySuffix("offline")
        OfflineProbe.load(this, page) { title ->
            answer.send(
                0,
                Bundle().apply {
                    putString(PROCESS, Application.getProcessName())
                    putString(TITLE, title)
                    putBoolean(OFFLINE, OfflineCheck.ofThisProcess.isOffline)
                },
            )
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_PAGE = "page"
        const val EXTRA_ANSWER = "answer"
        const val PROCESS = "process"
        const val TITLE = "title"
        const val OFFLINE = "offline"
    }
}

object OfflineProbe {
    /** Says the page's title once it had time to try everything. */
    fun load(context: Context, page: String, then: (title: String) -> Unit) {
        val view = WebView(context)
        view.settings.javaScriptEnabled = true
        view.webViewClient = WebViewClient()
        view.loadDataWithBaseURL("http://probe.invalid/", page, "text/html", "utf-8", null)
        Handler(Looper.getMainLooper()).postDelayed({
            then(view.title.orEmpty())
            view.destroy()
        }, WAIT_MILLIS)
    }

    private const val WAIT_MILLIS = 6_000L
}
