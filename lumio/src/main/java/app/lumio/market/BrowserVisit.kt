package app.lumio.market

import androidx.compose.runtime.getValue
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
 * address the visit starts with, or by the Leave sheet. [host] comes from the addresses the web view loads, never from a page's script.
 */
internal class BrowserVisit(val startUrl: String, private val isListed: (String) -> Boolean) {
    private val startHost = requireNotNull(hostOf(startUrl)) { "The browser opens https addresses only." }

    /** The unlisted hosts the person has entered, which history can return to. */
    private val entered = mutableSetOf(startHost)

    /** The host of the page the web view shows. */
    var host by mutableStateOf(startHost)
        private set

    var leaving by mutableStateOf<HeldLink?>(null)
        private set

    val unlisted: Boolean get() = !isListed(host)

    /** A link or redirect of the top frame. True when the web view must not load it. */
    fun link(url: String): Boolean {
        val target = hostOf(url) ?: return true
        if (target == host || target == startHost || isListed(target)) return false
        leaving = HeldLink(url, target)
        return true
    }

    /**
     * A load of the top frame that has begun. A form post and a move through history do not pass [link], so this is their check. True when the web
     * view must stop it.
     */
    fun started(url: String): Boolean {
        val target = hostOf(url) ?: return url != BLANK
        if (target == host || target in entered || isListed(target)) return false
        leaving = HeldLink(url, target)
        return true
    }

    /** The page at [url] is now the one shown. An address without a host, such as a blank page, keeps the host of the page that made it. */
    fun committed(url: String) {
        hostOf(url)?.let { host = it }
    }

    /** The person opens the held link. It returns the address to load, or null when nothing is held. */
    fun open(): String? {
        val held = leaving ?: return null
        leaving = null
        entered += held.host
        return held.url
    }

    fun stay() {
        leaving = null
    }

    private companion object {
        const val BLANK = "about:blank"
    }
}
