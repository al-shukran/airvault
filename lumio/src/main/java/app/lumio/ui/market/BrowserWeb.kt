package app.lumio.ui.market

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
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
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            return if (request.isForMainFrame) visit.link(url) else hostOf(url) == null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (visit.started(url)) view.stopLoading() else onLeft()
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
    WebViewCompat.addDocumentStartJavaScript(this, session.script, setOf("*"))
}

/** The provider's message, or null for a message that is not text: reading a page's array buffer as text throws. */
internal fun pageMessage(message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean): PageMessage? {
    if (message.type != WebMessageCompat.TYPE_STRING) return null
    return PageMessage(message.data ?: return null, sourceOrigin.toString(), isMainFrame)
}
