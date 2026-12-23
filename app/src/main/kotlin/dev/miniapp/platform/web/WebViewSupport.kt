package dev.miniapp.platform.web

import android.content.Context
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode

object WebViewSupport {
    /** Without any one of these, a mini-app could not be isolated or stopped. */
    val required = listOf(
        WebViewFeature.WEB_MESSAGE_LISTENER,
        WebViewFeature.DOCUMENT_START_SCRIPT,
        WebViewFeature.PROXY_OVERRIDE,
        WebViewFeature.GET_WEB_VIEW_RENDERER,
        WebViewFeature.WEB_VIEW_RENDERER_TERMINATE,
    )

    fun requireSupported(context: Context, isSupported: (String) -> Boolean = WebViewFeature::isFeatureSupported) {
        if (WebViewCompat.getCurrentWebViewPackage(context) == null) throw Refusal(
            RefusalCode.PHONE_UNSUPPORTED,
            "Mini-apps need Android System WebView. Install or turn it on, then try again.",
        )
        if (!required.all(isSupported)) throw Refusal(
            RefusalCode.PHONE_UNSUPPORTED,
            "This phone's Android System WebView is too old to run mini-apps safely. Update it, then try again.",
        )
    }
}
