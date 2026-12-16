package app.lumio.market.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The origin of an https page: its scheme, host and port, written as `https://host` or `https://host:port`. A permission belongs to one origin and to no
 * other. [host] is lower case, and an international name is in its `xn--` form, so a look-alike name never reads as the name it copies.
 */
data class SiteOrigin private constructor(val value: String, val host: String) {
    override fun toString(): String = value

    /** The host as the browser's bar writes it: with the port when it is not 443. */
    val shown: String get() = value.removePrefix("https://")

    companion object {
        /** The origin of [url], or null when [url] is not an https address. */
        fun of(url: String?): SiteOrigin? {
            val parsed = url?.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return null
            val host = if (':' in parsed.host) "[${parsed.host}]" else parsed.host
            val port = if (parsed.port == HTTPS_PORT) "" else ":${parsed.port}"
            return SiteOrigin("https://$host$port", host)
        }

        private const val HTTPS_PORT = 443
    }
}
