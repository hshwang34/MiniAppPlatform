package dev.miniapp.platform.web

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController

/**
 * Sends everything this app's WebViews try to load to a closed port on the phone.
 *
 * `blockNetworkLoads` and a content security policy both let connection hints through: a page can add
 * `<link rel="preconnect">` and Chromium opens a connection. A proxy covers those too, and page code
 * cannot change it. It does not cover WebRTC, which [PageGuard] removes.
 */
object NetworkGuard {
    // Apps cannot listen on ports below 1024, so nothing on the phone can answer here.
    private const val CLOSED_PORT = "127.0.0.1:9"

    /** Runs [action] on the main thread once the block is in place. */
    @MainThread
    // WebViewSupport checks for PROXY_OVERRIDE before any WebView is made.
    @SuppressLint("RequiresFeature")
    fun whenBlocked(context: Context, action: () -> Unit) {
        val config = ProxyConfig.Builder()
            .addProxyRule(CLOSED_PORT)
            .removeImplicitRules() // Otherwise addresses on the phone itself would skip the proxy.
            .build()
        ProxyController.getInstance().setProxyOverride(config, ContextCompat.getMainExecutor(context), action)
    }
}
