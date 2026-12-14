package app.lumio.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The host of an https address as the in-app browser shows it: lower case, punycode, with the port when it is not 443, and without user, path or
 * query. Null for every other address, which the browser does not load.
 */
internal fun hostOf(url: String): String? {
    if (!url.startsWith("https:", ignoreCase = true)) return null
    val parsed = url.toHttpUrlOrNull() ?: return null
    val host = if (':' in parsed.host) "[${parsed.host}]" else parsed.host
    return if (parsed.port == HTTPS_PORT) host else "$host:${parsed.port}"
}

private const val HTTPS_PORT = 443

/** A navigation that waits behind the Leave sheet. */
internal data class HeldLink(val url: String, val host: String)

/**
 * One visit of the in-app browser, from the address it was opened with. A site that is not in Lumio's list is entered only by the person: by the
 * address the visit starts with, by the Leave sheet or by Back. Having been on such a site gives a later link or form no permission to return there.
 * [host] comes from the addresses the web view loads, never from a page's script.
 */
internal class BrowserVisit(val startUrl: String, val isListed: (String) -> Boolean) {
    private val startHost = requireNotNull(hostOf(startUrl)) { "The browser opens https addresses only." }

    /** The host the person asked for, by the Leave sheet or by Back, until a page of another host is shown or the person stays. */
    private var asked: String? = null

    /** The host of the page the web view shows. */
    var host by mutableStateOf(startHost)
        private set

    var leaving by mutableStateOf<HeldLink?>(null)
        private set

    /** The address of the page that did not load. Null while the web view loads or shows a page. */
    var failed by mutableStateOf<String?>(null)
        private set

    val unlisted: Boolean get() = !isListed(host)

    /** How many held links the person opened. Each one leaves the page shown then. */
    var opened by mutableIntStateOf(0)
        private set

    /** A link or redirect of the top frame. True when the web view must not load it. */
    fun link(url: String): Boolean {
        val target = hostOf(url) ?: return true
        return hold(url, target)
    }

    /**
     * A load of the top frame that has begun. A form post and a move through history do not pass [link], so this is their check. True when the web
     * view must stop it.
     */
    fun started(url: String): Boolean {
        val target = hostOf(url) ?: return url != BLANK
        val held = hold(url, target)
        // The load of the failed page itself also begins here, after its error in some engines, so only another address replaces the failure.
        if (!held && url != failed) failed = null
        return held
    }

    /** The top frame could not load [url]. The bar names its host, as it does for a page that is shown. */
    fun fail(url: String) {
        if (hostOf(url) == null) return
        committed(url)
        failed = url
    }

    /** The person tries the failed page again. It returns the address to load, or null when no page failed. */
    fun retry(): String? = failed?.also { failed = null }

    /** Holds [url] behind the Leave sheet unless the site may be shown. */
    private fun hold(url: String, target: String): Boolean {
        if (target == host || target == startHost || target == asked || isListed(target)) return false
        leaving = HeldLink(url, target)
        return true
    }

    /** The page at [url] is now the one shown. An address without a host, such as a blank page, keeps the host of the page that made it. */
    fun committed(url: String) {
        val shown = hostOf(url) ?: return
        if (shown != host) asked = null
        host = shown
    }

    /** The person goes back to [url], the previous page of the history. */
    fun back(url: String?) {
        failed = null
        asked = url?.let(::hostOf)
    }

    /** The person opens the held link. It returns the address to load, or null when nothing is held. */
    fun open(): String? {
        val held = leaving ?: return null
        leaving = null
        failed = null
        asked = held.host
        opened++
        return held.url
    }

    fun stay() {
        leaving = null
        asked = null
    }

    private companion object {
        const val BLANK = "about:blank"
    }
}
