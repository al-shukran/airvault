package app.lumio.market

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What the text of the marketplace's address field asks for. It is worked out on the phone: nothing typed is sent anywhere. */
sealed interface FieldInput {
    /** Nothing is typed. */
    data object Empty : FieldInput

    /** [typed] is read as a name: [apps] are the listed apps whose name holds it, and none when nothing matches or the text is no address at all. */
    data class Names(val typed: String, val apps: List<MarketApp>) : FieldInput

    /** The address of a listed app. */
    data class Listed(val app: MarketApp) : FieldInput

    /** The address of a site that is not in the list. [host] is what the web view loads: lower case and punycode, with its port unless that is 443. */
    data class Unlisted(val host: String) : FieldInput

    /** An address that is not https, which Lumio does not open. */
    data class NotSecure(val typed: String) : FieldInput

    /** The https address Enter opens, or null when Enter opens nothing. */
    val address: String?
        get() = when (this) {
            is Listed -> addressOf(app)
            is Unlisted -> HTTPS + host
            is Names -> apps.singleOrNull()?.let(::addressOf)
            Empty, is NotSecure -> null
        }

    companion object {
        /** Reads [text] against the listed [apps]. */
        fun parse(text: String, apps: List<MarketApp>): FieldInput {
            val typed = text.trim()
            if (typed.isEmpty()) return Empty
            val nothing = Names(typed, emptyList())
            val https = typed.startsWith(HTTPS, ignoreCase = true)
            if (!https) {
                if (SCHEME.containsMatchIn(typed) && !HOST_AND_PORT.containsMatchIn(typed)) {
                    return if (typed.startsWith("https:", ignoreCase = true)) nothing else NotSecure(typed)
                }
                if (typed.none { it in "./:" }) {
                    if (typed.length < NAME_MIN) return nothing
                    return Names(typed, apps.filter { it.name.contains(typed, ignoreCase = true) })
                }
            }
            if (typed.any(Char::isWhitespace)) return nothing
            val rest = if (https) typed.substring(HTTPS.length) else typed
            // A backslash ends the host of an https address, as a slash does.
            val hostAndPort = rest.takeWhile { it !in "/?#\\" }.substringAfterLast('@')
            val host = loadedHost(hostAndPort) ?: return nothing
            return ListedOrigins.appOf(HTTPS + host, apps)?.let(::Listed) ?: Unlisted(host)
        }

        /** The https address of [app]: its listed domain, whatever form of it was typed. */
        fun addressOf(app: MarketApp): String = HTTPS + app.domain

        /**
         * The host, and the port unless it is 443, that the web view loads for [hostAndPort], or null when it is no host with a dot. The address Lumio
         * opens is built from this result alone, so what the field shows is what loads.
         */
        private fun loadedHost(hostAndPort: String): String? {
            val url = (HTTPS + hostAndPort).toHttpUrlOrNull() ?: return null
            val host = url.host
            if (!HOST.matches(host)) return null
            // A host that ends in a number is read by a web view as an IPv4 address and rewritten, so only the written-out form is taken.
            if (NUMBER.matches(host.removeSuffix(".").substringAfterLast('.')) && !IPV4.matches(host)) return null
            return if (url.port == HTTPS_PORT) host else "$host:${url.port}"
        }

        private const val HTTPS = "https://"
        private const val HTTPS_PORT = 443
        private const val NAME_MIN = 2
        private val SCHEME = Regex("""^[A-Za-z][A-Za-z0-9+.-]*:""")

        /**
         * A name with a dot, a colon and a port, such as "beefy.finance:8443", or with a colon that ends the text, which is a host and not a scheme. A
         * scheme may hold dots too, so anything else after the colon, "//" included, is read as a scheme.
         */
        private val HOST_AND_PORT = Regex("""^[^/?#\\:@\s]*\.[^/?#\\:@\s]*:([0-9]+($|[/?#\\])|$)""")

        /** Two labels or more of letters, digits, hyphens and underscores, and perhaps a last dot. */
        private val HOST = Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)+\.?""")
        private val NUMBER = Regex("""[0-9]+|0x[0-9a-f]*""")
        private val IPV4 = Regex("""((25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])\.){3}(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])""")
    }
}
