package dev.miniapp.platform.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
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
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ProfileStore
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.miniapp.core.Inbox
import dev.miniapp.core.MessageHandler
import dev.miniapp.core.PageLoad
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One WebView running one mini-app, cut off from the network, the phone and other mini-apps.
 *
 * Messages from the page go only to [handler], which already knows which app it serves. Each comes with the load of
 * the page that sent it, and an answer that comes later goes back to that load alone.
 *
 * Only one page exists at a time. Closing a page ends the process running its code, because a script in
 * an endless loop survives its WebView. Pages can share that process, so a second page would be stopped
 * along with the first.
 *
 * The one exception is a page that draws a widget while the app on screen is out of sight, because the person went to
 * the phone's home screen. It has a browser profile of its own, and pages of different profiles never share a
 * process. It goes as soon as the person comes back.
 */
// Mini-apps are JavaScript, and WebViewSupport checks every required feature before the WebView is made.
@MainThread
@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
class MiniAppPage private constructor(
    context: Context,
    private val appId: String,
    folder: File,
    hostLabel: String,
    private val handler: MessageHandler,
    private val onStopped: (String) -> Unit,
    private val onLoadEnded: (PageLoad) -> Unit,
    /** Null for an app's page. For a page that only draws the app's tile, the size of the tile: "small" or "wide". */
    private val widgetSize: String? = null,
    /** The button that the person pressed on the widget, for its page to act on first. */
    private val press: String? = null,
    private val onEnded: (PageStop) -> Unit = {},
) {
    /** The only document this page may show. An app's page never gets the widget's, and a widget's page never the app's. */
    private val mainPath = if (widgetSize == null) INDEX_PATH else WIDGET_PATH
    // ".invalid" never exists on the internet, and a name directly under it cannot share cookies.
    private val host = "$hostLabel.invalid"
    val origin = "https://$host"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val inbox = Inbox<Load>()
    private val main = Handler(Looper.getMainLooper())
    private val assets = WebViewAssetLoader.Builder()
        .setDomain(host)
        .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(context, folder))
        .build()
    private val history = PageHistory()
    private var looking: Job? = null
    private var closed = false

    /** True while nobody can see this app's page. It stays open, and a widget may be drawn meanwhile. */
    var away = false
        set(now) {
            field = now
            if (closed || live !== this) return
            if (!now) drawing?.gaveWay()
            tellFree()
        }

    /** True while Android's Back belongs to the app, because it shows an inner screen. */
    val canGoBack: StateFlow<Boolean> get() = history.canGoBack

    private val _drawn = MutableStateFlow(false)

    /** True once the page has something of its own to show. Until then the view is an empty sheet. */
    val drawn: StateFlow<Boolean> = _drawn.asStateFlow()

    /** The load that listens now. Known once the page has sent its first message. */
    private var current: Load? = null

    /**
     * One load of the page. The browser makes a new page object for every document, so whatever is posted to the
     * object of an earlier load never reaches a later one. That is what keeps a late answer from the wrong page.
     */
    private inner class Load(val page: JavaScriptReplyProxy) : PageLoad {
        @Volatile var ended = false

        override fun post(text: String) {
            main.post {
                if (ended || closed) return@post
                try {
                    page.postMessage(text)
                } catch (_: RuntimeException) {
                    // The document is gone, and so is whoever waited for this.
                }
            }
        }
    }
    private val gone = CompletableDeferred<Unit>()
    private val storage: WebStorage

    val view: WebView

    init {
        // Every mini-app's page is made here: on the screen, for a tool, for a trial.
        if (MUST_BE_OFFLINE) OfflineCheck.ofThisProcess.requireOffline()
        WebViewSupport.requireSupported(context)
        view = PersonsWebView(context, history)
        if (widgetSize == null) history.onUsed = ::lookForBack
        // Without this the page's own height is unknown to it: 100vh is 0, and what belongs at the bottom sits in the middle.
        view.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        // The profile has to be chosen before anything else touches the WebView.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            val profile =
                ProfileStore.getInstance().getOrCreateProfile(
                    if (widgetSize == null) profileName(appId) else widgetProfileName(appId),
                )
            WebViewCompat.setProfile(view, profile.name)
            profile.cookieManager.setAcceptCookie(false)
            storage = profile.webStorage
        } else {
            CookieManager.getInstance().setAcceptCookie(false)
            storage = WebStorage.getInstance()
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
            inbox.handleEach { text, load ->
                val reply = withContext(Dispatchers.Default) { handler.onMessage(text, load) }
                if (reply != null) load.page.postMessage(reply)
            }
        }
        // A page that has not sent anything yet has read nothing either, so it misses nothing.
        scope.launch { handler.outgoing.collect { current?.page?.postMessage(it) } }
    }

    fun load() = NetworkGuard.whenBlocked(view.context) {
        if (!closed) view.loadUrl(
            origin + mainPath + if (widgetSize == null) "" else "?size=$widgetSize" + press?.let {
                "&press=" + Uri.encode(it)
            }.orEmpty(),
        )
    }

    /** Goes to the app's screen before this one. */
    fun goBack() {
        if (closed) return
        if (!history.back()) return view.goBack()
        view.evaluateJavascript("$BACK_BUTTON?.click()", null)
        lookForBack()
    }

    /** Whether the page shows a Back button now. Looked at more than once, because a page may first save something. */
    private fun lookForBack() {
        looking?.cancel()
        looking = scope.launch {
            for (wait in LOOKS_MILLIS) {
                delay(wait)
                view.evaluateJavascript("!!$BACK_BUTTON") { if (!closed) history.buttonSeen(it == "true") }
            }
        }
    }

    /**
     * What the page shows now, from the top and as high as it is wide. Null if it shows nothing yet.
     *
     * It is drawn once more instead of copied from the screen, so nothing that lies over the page can be in it.
     *
     * @param whole true for all of what the page shows, however high.
     */
    fun picture(whole: Boolean = false): Bitmap? {
        if (closed || view.width == 0 || view.height == 0) return null
        val scale = minOf(1f, PICTURE_WIDTH / view.width)
        val side = if (whole) view.height else minOf(view.width, view.height)
        val picture = createBitmap((view.width * scale).toInt(), (side * scale).toInt())
        picture.applyCanvas {
            scale(scale, scale)
            translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
            view.draw(this)
        }
        return picture.takeUnless { it.isBlank() }
    }

    /**
     * The color at the upper or lower edge of what the page shows now, where the clock's place ends or the phone's
     * gesture area begins. Null if it shows nothing yet. One dot of the page is drawn for it, so nothing is asked of
     * the app's own code.
     */
    fun edgeColor(top: Boolean): Int? {
        if (closed || view.width == 0 || view.height == 0) return null
        val dot = createBitmap(1, 1)
        dot.applyCanvas {
            translate(-view.scrollX.toFloat(), -(view.scrollY + if (top) 0 else view.height - 1).toFloat())
            view.draw(this)
        }
        return dot[0, 0].takeIf { it ushr 24 == 0xFF }
    }

    /** Stops the app's code for good. The page counts as live until its process has ended. */
    fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        inbox.close()
        endLoad()
        (view.parent as? ViewGroup)?.removeView(view)
        if (WebViewCompat.getWebViewRenderProcess(view)?.terminate() == true) {
            // Android normally reports the end through the client. Don't wait forever if it doesn't.
            Handler(Looper.getMainLooper()).postDelayed(::finish, MAX_ENDING_MILLIS)
        } else {
            finish()
        }
    }

    private fun finish() {
        if (gone.isCompleted) return
        if (live === this) live = null
        if (drawing === this) drawing = null
        tellFree()
        view.destroy()
        BrowserStorage.delete(storage, origin)
        // Last, because a waiting open() continues inside this call and must not find this page still live.
        gone.complete(Unit)
    }

    // Unused parameters are part of the listener's shape.
    @Suppress("UNUSED_PARAMETER")
    internal fun receive(
        view: WebView,
        message: WebMessageCompat,
        sourceOrigin: Uri,
        isMainFrame: Boolean,
        page: JavaScriptReplyProxy,
    ) {
        if (closed || !isMainFrame || sourceOrigin.toString() != origin) return
        if (message.type != WebMessageCompat.TYPE_STRING) return
        val text = message.data ?: return
        // Another page object means another document, so the load before it is over.
        val load = current?.takeIf { it.page === page } ?: Load(page).also {
            endLoad()
            current = it
        }
        if (!inbox.offer(text, load)) stop("This app sent too many requests and was stopped.", PageStop.STOPPED)
    }

    /** Tells the session at once, so that what the load waited for and followed ends before the next one asks. */
    private fun endLoad() {
        val load = current ?: return
        current = null
        load.ended = true
        onLoadEnded(load)
    }

    private fun gaveWay() = stop("This app was paused because another one started.", PageStop.GAVE_WAY)

    private fun stop(reason: String, why: PageStop) {
        if (closed) return
        close()
        onEnded(why)
        onStopped(reason)
    }

    private inner class Client : WebViewClient() {
        // Runs on a background thread.
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            // Other packaged pages were not checked for frames at install, so only this one may open. A
            // reload after history.pushState asks for another one without calling the method below.
            val allowed = request.method == "GET" &&
                (!request.isForMainFrame || request.url.encodedPath == mainPath)
            // The document is asked for again, so the load that is there ends. Its first load has none to end.
            if (request.isForMainFrame) main.post { if (!closed) endLoad() }
            val file = if (allowed) assets.shouldInterceptRequest(request.url) else null
            if (file?.data == null) return blocked()
            return file.apply {
                encoding = "utf-8"
                setStatusCodeAndReasonPhrase(200, "OK")
                responseHeaders = PageGuard.headers
            }
        }

        /** The page as it is now may still be on its way to the screen. Whoever waits hears when it is there. */
        override fun onPageFinished(view: WebView, url: String?) {
            if (closed || _drawn.value) return
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.VISUAL_STATE_CALLBACK)) _drawn.value = true
            else WebViewCompat.postVisualStateCallback(view, 0) { _drawn.value = true }
        }

        /** The first page is loaded by the platform, so any navigation seen here came from the app. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        /** Also called when the page moves within itself. */
        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) =
            history.visited(view.copyBackForwardList().currentIndex.coerceAtLeast(0))

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (!closed) {
                closed = true
                scope.cancel()
                inbox.close()
                endLoad()
                onEnded(PageStop.CRASHED)
                onStopped(if (detail.didCrash()) "This app crashed." else "This app was stopped.")
            }
            finish()
            return true
        }
    }

    private class Chrome : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
            callback.invoke(origin, false, false)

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

    /** Like [close], and then waits until the process that ran the page has ended and another page can be made. */
    suspend fun closeAndWait() {
        close()
        gone.await()
    }

    companion object {
        /**
         * The page's own Back button: labelled so for a screen reader, in view and near the top. Its text doesn't
         * count, because an app about training may well have a button that says "Back".
         */
        private const val BACK_BUTTON = """[...document.querySelectorAll('button[aria-label],a[aria-label]')].find((b) => {
            const at = b.getBoundingClientRect();
            return /^(go )?back( to .+)?$/i.test(b.ariaLabel) && !b.disabled && at.width > 0 && at.bottom > 0 && at.top < 160;
        })"""
        private val LOOKS_MILLIS = longArrayOf(100, 300, 800)

        const val BRIDGE_NAME = "miniappHost"
        private const val INDEX_PATH = "/index.html"
        private const val WIDGET_PATH = "/widget.html"
        /** The file that makes an app's tile a widget. An app has one exactly when its package holds this. */
        const val WIDGET_FILE = "widget.html"
        private const val MAX_ENDING_MILLIS = 2_000L
        /** Enough for the widest tile. */
        private const val PICTURE_WIDTH = 1080f

        /** One color everywhere, as before a page has drawn itself. */
        private fun Bitmap.isBlank(): Boolean {
            val first = this[0, 0]
            return (0 until width step 7).all { x -> (0 until height step 7).all { y -> this[x, y] == first } }
        }

        /** Only used on the main thread. */
        // Every page is closed by its owner, and that clears this, so no view is kept.
        @SuppressLint("StaticFieldLeak")
        private var live: MiniAppPage? = null

        /** The page that draws a widget now. */
        @SuppressLint("StaticFieldLeak")
        private var drawing: MiniAppPage? = null

        private val _free = MutableStateFlow(true)

        /**
         * Whether a widget may be drawn now. False while a page exists: an app's, a tool's or a widget's, until the
         * process that ran it has ended. An app's page that nobody can see is no obstacle.
         */
        val free: StateFlow<Boolean> = _free.asStateFlow()

        private fun tellFree() {
            _free.value = drawing == null && live.let {
                it == null || (it.away && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
            }
        }

        /**
         * Makes a page once the previous one has ended, stopping that one if it is still open.
         *
         * @param hostLabel makes the page's web origin. It must not be shared with another app.
         * @param onStopped called when the page ends by itself, with a message for the person.
         * @param onLoadEnded called on the main thread when a load of the page is over, also when the page closes.
         */
        @MainThread
        suspend fun open(
            context: Context,
            appId: String,
            folder: File,
            hostLabel: String,
            handler: MessageHandler,
            onStopped: (String) -> Unit,
            onLoadEnded: (PageLoad) -> Unit = {},
        ): MiniAppPage {
            while (true) {
                val previous = drawing ?: live ?: break
                previous.gaveWay()
                previous.gone.await()
            }
            // No suspension from here on, so two callers can't both get through.
            return MiniAppPage(context, appId, folder, hostLabel, handler, onStopped, onLoadEnded).also {
                live = it
                tellFree()
            }
        }

        /**
         * Makes a page that only draws an app's tile, and only while [free]. It never stops another page: what a
         * person or the assistant is using always goes first, and stops this one at once.
         *
         * @param size the tile's size as the page is told it: "small" or "wide".
         * @param press the button that the person pressed on it, if that is why it opens.
         * @param onEnded called when the page ends by itself, with the reason. Not called for [close].
         * @return null if it is not [free]. Whoever asked waits for [free] and asks again.
         */
        @MainThread
        fun openWidget(
            context: Context,
            appId: String,
            folder: File,
            hostLabel: String,
            handler: MessageHandler,
            size: String,
            press: String? = null,
            onEnded: (PageStop) -> Unit,
        ): MiniAppPage? {
            if (!_free.value) return null
            return MiniAppPage(context, appId, folder, hostLabel, handler, {}, {}, size, press, onEnded).also {
                drawing = it
                tellFree()
            }
        }

        /**
         * For an app that was removed: ends its page, wherever it is open, and deletes its browser profile.
         *
         * @return false if the profile was used since the process started. Only a new process can delete it then.
         */
        @MainThread
        suspend fun forget(appId: String): Boolean {
            for (page in listOfNotNull(drawing, live).filter { it.appId == appId }) {
                page.stop("This app was removed.", PageStop.REMOVED)
                page.gone.await()
            }
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return true
            // Both are tried, whatever comes of the first.
            return listOf(profileName(appId), widgetProfileName(appId)).map { name ->
                try {
                    ProfileStore.getInstance().deleteProfile(name)
                    true
                } catch (_: IllegalStateException) {
                    false
                }
            }.all { it }
        }

        internal fun profileName(appId: String) = "app-$appId"

        internal fun widgetProfileName(appId: String) = "widget-$appId"

        private fun blocked() = WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Blocked",
            PageGuard.headers,
            ByteArrayInputStream(ByteArray(0)),
        )
    }
}

/** Why a page ended without being closed by its owner. */
enum class PageStop {
    /** Another page started. Nothing was wrong with this one. */
    GAVE_WAY,
    /** Its app was removed. */
    REMOVED,
    /** The platform stopped it for what it did. */
    STOPPED,
    /** The process that ran it ended, by a crash or because Android needed the memory. */
    CRASHED,
}
