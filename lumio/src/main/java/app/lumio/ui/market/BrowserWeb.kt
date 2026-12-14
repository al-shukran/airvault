package app.lumio.ui.market

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.lumio.market.BrowserVisit
import app.lumio.market.hostOf

/**
 * The settings and rules of the in-app browser's web view: https only, no file or content access, no mixed content, no JavaScript bridge, and a
 * pop-up opens in the same view under the same rules. The view has no chrome client, so it grants no permission, opens no file and shows no dialog.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.browse(visit: BrowserVisit, onGone: () -> Unit) {
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        setGeolocationEnabled(false)
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            return if (request.isForMainFrame) visit.link(url) else hostOf(url) == null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (visit.started(url)) view.stopLoading()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            visit.committed(url)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onGone()
            return true
        }
    }
}
