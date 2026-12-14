package app.lumio.ui.market

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.lumio.market.BrowserVisit
import app.lumio.market.hostOf
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.ProviderScript
import app.lumio.market.provider.SolanaProviderScript
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** [url] as a request names it: without the fragment, which is not sent. */
private fun documentOf(url: String) = url.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build()

/** Goes back one page in the site's history, as the person asked for. False when there is no earlier page. */
internal fun WebView.back(visit: BrowserVisit): Boolean {
    if (!canGoBack()) return false
    val history = copyBackForwardList()
    visit.back(history.getItemAtIndex(history.currentIndex - 1)?.url)
    goBack()
    return true
}

/**
 * The settings and rules of the in-app browser's web view: https only, no file or content access, no mixed content, no JavaScript bridge but the one
 * [provide] adds, and a pop-up opens in the same view under the same rules. The view has no chrome client, so it grants no permission, opens no
 * file and shows no dialog. [onShown] runs when the view shows a page, and [onLeft] when it starts to load another document, which drops what the
 * old one asked.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.browse(visit: BrowserVisit, onGone: () -> Unit, onShown: () -> Unit = {}, onLeft: () -> Unit = {}) {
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
        /**
         * The address of the latest load of the top frame: the visit's first one, a link, a redirect or a load that has begun. A certificate error
         * names an address and no frame, so only an error of this address is one of the page.
         */
        private var loading = visit.startUrl

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (!request.isForMainFrame) return hostOf(url) == null
            return visit.link(url).also { held -> if (!held) loading = url }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (visit.started(url)) view.stopLoading() else {
                loading = url
                onLeft()
            }
        }

        // A network failure of the page itself. A frame or a file inside the page is the site's own matter, and so is an HTTP error page.
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) visit.fail(request.url.toString())
        }

        // The load is cancelled, as it is by default: there is no way past a certificate error.
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            if (documentOf(error.url) == documentOf(loading)) visit.fail(loading)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            visit.committed(url)
            onShown()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onGone()
            return true
        }
    }
}

/**
 * Puts the provider of [session] in every page of this view, before the page's own scripts, and passes its messages to [session]. Every frame gets the
 * bridge: the script stays out of a frame, and the provider drops a frame's message. A web view too old for either part gets neither, and its
 * pages see no provider.
 */
@SuppressLint("RequiresFeature")
internal fun WebView.provide(session: SiteSession) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
    WebViewCompat.addWebMessageListener(this, ProviderScript.BRIDGE_NAME, setOf("*")) { _, message, sourceOrigin, isMainFrame, reply ->
        val received = pageMessage(message, sourceOrigin, isMainFrame) ?: return@addWebMessageListener
        session.receive(received) { reply.postMessage(it) }
    }
    // Every page gets both scripts, and each goes on only where its family is served, also after a link from one family's app to the other's.
    listOf(ProviderScript.source, SolanaProviderScript.source).forEach { WebViewCompat.addDocumentStartJavaScript(this, it, setOf("*")) }
}

/** The provider's message, or null for a message that is not text: reading a page's array buffer as text throws. */
internal fun pageMessage(message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean): PageMessage? {
    if (message.type != WebMessageCompat.TYPE_STRING) return null
    return PageMessage(message.data ?: return null, sourceOrigin.toString(), isMainFrame)
}
