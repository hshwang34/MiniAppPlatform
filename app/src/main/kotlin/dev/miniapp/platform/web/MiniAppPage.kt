package dev.miniapp.platform.web

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Message
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ProfileStore
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.miniapp.core.MessageHandler
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One WebView running one mini-app, cut off from the network, the phone and other mini-apps.
 *
 * Messages from the page go only to [handler], which already knows which app it serves.
 *
 * @param hostLabel makes the page's web origin. It must not be shared with another app.
 * @param onStopped called when the page ends by itself, with a message for the person.
 */
@MainThread
// Mini-apps are JavaScript, and WebViewSupport checks every required feature before the WebView is made.
@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
class MiniAppPage(
    context: Context,
    appId: String,
    folder: File,
    hostLabel: String,
    private val handler: MessageHandler,
    private val onStopped: (String) -> Unit,
) {
    // ".invalid" never exists on the internet, and a name directly under it cannot share cookies.
    private val host = "$hostLabel.invalid"
    private val origin = "https://$host"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val messages = Channel<Pair<String, JavaScriptReplyProxy>>(MAX_WAITING_MESSAGES)
    private val assets = WebViewAssetLoader.Builder()
        .setDomain(host)
        .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(context, folder))
        .build()
    private var closed = false

    val view: WebView

    init {
        WebViewSupport.requireSupported(context)
        view = WebView(context)
        // The profile has to be chosen before anything else touches the WebView.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            val profile = ProfileStore.getInstance().getOrCreateProfile("app-$appId")
            WebViewCompat.setProfile(view, profile.name)
            profile.cookieManager.setAcceptCookie(false)
        } else {
            CookieManager.getInstance().setAcceptCookie(false)
        }
        view.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        view.setDownloadListener { _, _, _, _, _ -> }
        WebViewCompat.addDocumentStartJavaScript(view, PageGuard.START_SCRIPT, setOf(origin))
        WebViewCompat.addWebMessageListener(view, BRIDGE_NAME, setOf(origin), ::receive)
        scope.launch {
            // One at a time and in order, so a tool's answer is handled after its earlier writes.
            for ((text, page) in messages) {
                val reply = withContext(Dispatchers.Default) { handler.onMessage(text) }
                if (reply != null) page.postMessage(reply)
            }
        }
    }

    fun load() = NetworkGuard.whenBlocked(view.context) {
        if (!closed) view.loadUrl("$origin/index.html")
    }

    /** @param stopCode also ends the process running the app's code, which may be stuck in a loop. */
    fun close(stopCode: Boolean = false) {
        if (closed) return
        closed = true
        scope.cancel()
        messages.close()
        if (stopCode) WebViewCompat.getWebViewRenderProcess(view)?.terminate()
        view.destroy()
    }

    // Unused parameters are part of the listener's shape.
    @Suppress("UNUSED_PARAMETER")
    private fun receive(
        view: WebView,
        message: WebMessageCompat,
        sourceOrigin: Uri,
        isMainFrame: Boolean,
        page: JavaScriptReplyProxy,
    ) {
        if (closed || !isMainFrame || sourceOrigin.toString() != origin) return
        if (message.type != WebMessageCompat.TYPE_STRING) return
        val text = message.data ?: return
        if (messages.trySend(text to page).isFailure) {
            stop("This mini-app sent too many requests and was stopped.", stopCode = true)
        }
    }

    private fun stop(reason: String, stopCode: Boolean) {
        if (closed) return
        close(stopCode)
        onStopped(reason)
    }

    private inner class Client : WebViewClient() {
        // Runs on a background thread.
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val file = if (request.method == "GET") assets.shouldInterceptRequest(request.url) else null
            if (file?.data == null) return blocked()
            return file.apply {
                encoding = "utf-8"
                setStatusCodeAndReasonPhrase(200, "OK")
                responseHeaders = PageGuard.headers
            }
        }

        /** The first page is loaded by the platform, so any navigation seen here came from the app. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            stop(
                if (detail.didCrash()) "This mini-app crashed." else "This mini-app was stopped.",
                stopCode = false,
            )
            return true
        }
    }

    private class Chrome : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()

        override fun onGeolocationPermissionsShowPrompt(
            origin: String,
            callback: GeolocationPermissions.Callback,
        ) = callback.invoke(origin, false, false)

        override fun onCreateWindow(view: WebView, isDialog: Boolean, byTap: Boolean, result: Message) = false

        override fun onShowFileChooser(
            view: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams,
        ): Boolean {
            callback.onReceiveValue(null)
            return true
        }

        // Web dialogs could imitate the platform's own, so none are shown.
        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult) = dismiss(result)
        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult) = dismiss(result)
        override fun onJsPrompt(
            view: WebView,
            url: String,
            message: String,
            defaultValue: String?,
            result: JsPromptResult,
        ) = dismiss(result)
        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean {
            result.confirm()
            return true
        }

        private fun dismiss(result: JsResult): Boolean {
            result.cancel()
            return true
        }
    }

    companion object {
        const val BRIDGE_NAME = "miniappHost"
        private const val MAX_WAITING_MESSAGES = 256

        private fun blocked() = WebResourceResponse(
            "text/plain", "utf-8", 403, "Blocked", PageGuard.headers, ByteArrayInputStream(ByteArray(0)),
        )
    }
}
