package app.lumio.market

import app.lumio.BuildConfig
import java.util.Locale

/**
 * Which app of the marketplace's list an https origin is. Every rule that treats a listed site differently from any other (the address field, the
 * browser's strip, the connect warning, the trading key) asks [appOf], and nothing else decides it.
 */
object ListedOrigins {
    /**
     * The app of [apps] on [httpsOrigin], or null when the origin is not in the list. The origin is "https://" and a host, with no path. It matches an
     * app only when its host is the app's domain, with or without a leading "www.", on the default port. Of two apps on one domain, the first is
     * returned.
     */
    fun appOf(httpsOrigin: String, apps: List<MarketApp> = MarketApps.listed(BuildConfig.DEBUG)): MarketApp? {
        // ASCII only, checked before the case is lowered: lowercasing turns some other letters, such as the Kelvin sign, into ASCII ones.
        if (httpsOrigin.any { it.code > ASCII_MAX }) return null
        val origin = httpsOrigin.lowercase(Locale.ROOT)
        if (!origin.startsWith(SCHEME)) return null
        // Whatever else the string holds (another port, a path, a user part, a trailing dot) stays in the host, so no domain equals it.
        val host = origin.removePrefix(SCHEME).removeSuffix(DEFAULT_PORT).removePrefix(WWW)
        return apps.firstOrNull { it.domain.removePrefix(WWW) == host }
    }

    /** The chain family of the page on [host], as the browser's bar writes it: that of its listed app, and Ethereum for every other host. */
    fun familyOf(host: String): MarketChainFamily = appOf("$SCHEME$host")?.chainFamily ?: MarketChainFamily.ETHEREUM

    private const val SCHEME = "https://"
    private const val DEFAULT_PORT = ":443"
    private const val WWW = "www."
    private const val ASCII_MAX = 127
}
