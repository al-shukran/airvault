package app.lumio.ui.market

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.lumio.market.BrowserVisit
import app.lumio.market.hostOf

/** Goes back one page in the site's history, as the person asked for. False when there is no earlier page. */
internal fun WebView.back(visit: BrowserVisit): Boolean {
    if (!canGoBack()) return false
    val history = copyBackForwardList()
    visit.back(history.getItemAtIndex(history.currentIndex - 1)?.url)
    goBack()
    return true
}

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
        /** The address of the latest load of the top frame. A certificate error names an address and no frame. */
        private var loading = visit.startUrl

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            return if (request.isForMainFrame) visit.link(url) else hostOf(url) == null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (visit.started(url)) view.stopLoading() else loading = url
        }

        // A network failure of the page itself. A frame or a file inside the page is the site's own matter, and so is an HTTP error page.
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) visit.fail(request.url.toString())
        }

        // The load is cancelled, as it is by default: there is no way past a certificate error.
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            if (hostOf(error.url) == hostOf(loading)) visit.fail(loading)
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
