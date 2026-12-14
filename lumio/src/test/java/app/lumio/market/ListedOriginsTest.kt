package app.lumio.market

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Which https origins are apps of the list: the exact host, with or without "www.", on the default port, and nothing else. */
class ListedOriginsTest {

    private fun nameOf(origin: String) = ListedOrigins.appOf(origin, MarketApps.ALL)?.name

    private fun assertUnlisted(vararg origins: String) = origins.forEach { assertNull(it, nameOf(it)) }

    @Test
    fun theListedHostMatchesWithAndWithoutWwwOnTheDefaultPort() {
        assertEquals("Uniswap", nameOf("https://app.uniswap.org"))
        assertEquals("Uniswap", nameOf("https://www.app.uniswap.org"))
        assertEquals("Uniswap", nameOf("https://app.uniswap.org:443"))
        assertEquals("Uniswap", nameOf("HTTPS://APP.UNISWAP.ORG"))
        assertEquals("ether.fi", nameOf("https://ether.fi"))
        assertEquals("ether.fi", nameOf("https://www.ether.fi"))
        assertEquals("Jupiter", nameOf("https://jup.ag"))
    }

    @Test
    fun everyListedDomainIsListed() {
        MarketApps.ALL.forEach { assertNotNull(it.name, ListedOrigins.appOf("https://" + it.domain, MarketApps.ALL)) }
    }

    @Test
    fun lookAlikeHostsAreUnlisted() {
        assertUnlisted(
            "https://app.un1swap.org",
            "https://app.uniswap.co",
            "https://app-uniswap.org",
            // The Kelvin sign lowercases to "k".
            "https://${0x212A.toChar()}yberswap.com",
            // A Cyrillic letter in place of the Latin "a", as text and as punycode.
            "https://${0x430.toChar()}pp.uniswap.org",
            "https://xn--pp-7kc.uniswap.org",
        )
    }

    @Test
    fun subDomainsParentsSuffixesAndPrefixesAreUnlisted() {
        assertUnlisted(
            "https://a.app.uniswap.org",
            "https://uniswap.org",
            "https://evilapp.uniswap.org",
            "https://evil-app.uniswap.org",
            "https://app.uniswap.org.evil.com",
            "https://app.uniswap.orgevil.com",
            "https://jup.ag.evil.com",
            "https://evil.jup.ag",
            "https://www.www.ether.fi",
            "https://wwwether.fi",
        )
    }

    @Test
    fun aTrailingDotAnotherPortAndHttpAreUnlisted() {
        assertUnlisted(
            "https://app.uniswap.org.",
            "https://app.uniswap.org:8443",
            "https://app.uniswap.org:80",
            "https://app.uniswap.org:443:443",
            "https://app.uniswap.org.:443",
            "http://app.uniswap.org",
            "wss://app.uniswap.org",
            "app.uniswap.org",
            "",
        )
    }

    @Test
    fun anythingMoreThanAnOriginIsUnlisted() {
        assertUnlisted(
            "https://app.uniswap.org/",
            "https://app.uniswap.org/swap",
            "https://app.uniswap.org?a=1",
            "https://app.uniswap.org@evil.com",
            "https://evil.com@app.uniswap.org",
            " https://app.uniswap.org",
        )
    }

    @Test
    fun anAppThatIsNotInTheListGivenIsUnlisted() {
        assertNull(ListedOrigins.appOf("https://app.uniswap.org", MarketApps.ALL.filter { it.name != "Uniswap" }))
        assertNull(ListedOrigins.appOf("https://app.uniswap.org", emptyList()))
    }
}
