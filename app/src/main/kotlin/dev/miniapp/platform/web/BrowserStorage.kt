package dev.miniapp.platform.web

import android.annotation.SuppressLint
import android.webkit.WebStorage
import androidx.annotation.MainThread
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature

/** Deletes what a page left in browser storage. Mini-apps keep their data in the gateway instead. */
internal object BrowserStorage {
    @MainThread
    // The lint check does not follow the feature test into this branch.
    @SuppressLint("RequiresFeature")
    fun delete(storage: WebStorage, origin: String, done: () -> Unit = {}) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            WebStorageCompat.deleteBrowsingDataForSite(storage, origin, done)
        } else {
            storage.deleteOrigin(origin) // Older WebViews. This does not cover the Cache API.
            done()
        }
    }
}
