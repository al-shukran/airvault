package app.lumio.market

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the marketplace's address field makes of the typed text: each row of the field's table, and the address Enter opens. */
class FieldInputTest {

    private fun parse(text: String) = FieldInput.parse(text, MarketApps.ALL)

    private fun appNamed(name: String) = MarketApps.ALL.first { it.name == name }

    private fun assertNothing(vararg texts: String) = texts.forEach { text ->
        assertEquals(text, FieldInput.Names(text.trim(), emptyList()), parse(text))
        assertNull(text, parse(text).address)
    }

    private fun assertUnlisted(host: String, text: String) {
        assertEquals(text, FieldInput.Unlisted(host), parse(text))
        assertEquals(text, "https://$host", parse(text).address)
    }

    @Test
    fun nothingTypedIsEmpty() {
        assertEquals(FieldInput.Empty, parse(""))
        assertEquals(FieldInput.Empty, parse("   "))
        assertNull(parse("").address)
    }

    @Test
    fun aNameMatchesTheListedAppsThatHoldIt() {
        assertEquals(FieldInput.Names("uni", listOf(appNamed("Uniswap"))), parse("uni"))
        assertEquals(FieldInput.Names("UNI", listOf(appNamed("Uniswap"))), parse(" UNI "))
        assertEquals("https://app.uniswap.org", parse("uni").address)
        assertEquals(listOf("Rocket Pool"), (parse("rocket pool") as FieldInput.Names).apps.map { it.name })
    }

    @Test
    fun enterOpensNothingWhenSeveralNamesMatch() {
        assertTrue((parse("swap") as FieldInput.Names).apps.size > 1)
        assertNull(parse("swap").address)
        assertEquals(listOf("Jupiter", "Jupiter Lend"), (parse("jupiter") as FieldInput.Names).apps.map { it.name })
        assertNull(parse("jupiter").address)
    }

    @Test
    fun oneCharacterAndAnUnknownNameMatchNothing() {
        assertNothing("u", "moonswap", "localhost")
    }

    @Test
    fun theExactListedDomainIsThatAppWithOrWithoutWwwAndHttps() {
        val uniswap = appNamed("Uniswap")
        listOf(
            "app.uniswap.org",
            "www.app.uniswap.org",
            "https://app.uniswap.org",
            "HTTPS://WWW.APP.Uniswap.ORG",
            "app.uniswap.org:443",
            "https://app.uniswap.org/swap?chain=base#top",
            "someone@app.uniswap.org",
        ).forEach { text ->
            assertEquals(text, FieldInput.Listed(uniswap), parse(text))
            assertEquals(text, "https://app.uniswap.org", parse(text).address)
        }
    }

    @Test
    fun aListedWwwDomainIsMatchedWithoutItAndOpensAsListed() {
        assertEquals(FieldInput.Listed(appNamed("ether.fi")), parse("ether.fi"))
        assertEquals("https://www.ether.fi", parse("ether.fi").address)
        assertEquals(FieldInput.Listed(appNamed("LI.FI")), parse("LI.FI"))
    }

    @Test
    fun anyOtherHostIsUnlistedInLowerCaseWithoutUserPathOrQuery() {
        assertUnlisted("beefy.finance", "beefy.finance")
        assertUnlisted("beefy.finance", "https://Beefy.FINANCE/vault/eth?ref=1#top")
        assertUnlisted("beefy.finance", "https://me:pw@beefy.finance")
        assertUnlisted("1.2.3.4", "1.2.3.4")
    }

    @Test
    fun aPortIsKept() {
        assertUnlisted("beefy.finance:8443", "beefy.finance:8443")
        assertUnlisted("beefy.finance:8443", "https://beefy.finance:8443/path")
        assertUnlisted("app.uniswap.org:8443", "app.uniswap.org:8443")
    }

    @Test
    fun lookAlikesAndUserPartTricksAreUnlisted() {
        assertUnlisted("app.uniswap.org.evil.com", "app.uniswap.org.evil.com")
        assertUnlisted("evil-app.uniswap.org", "evil-app.uniswap.org")
        assertUnlisted("app.uniswap.org.", "app.uniswap.org.")
        assertUnlisted("evil.com", "https://app.uniswap.org@evil.com")
        assertUnlisted("evil.com", "app.uniswap.org@evil.com/swap")
        // A web view ends the host at a backslash.
        assertUnlisted("evil.com", "https://evil.com\\@app.uniswap.org")
    }

    @Test
    fun aNonAsciiLabelShowsInPunycode() {
        assertUnlisted("xn--bcher-kva.example", "Bücher.example")
        assertUnlisted("xn--fa-hia.de", "faß.de")
        // A Cyrillic first letter in place of the Latin one.
        val host = (parse("${0x430.toChar()}pp.uniswap.org") as FieldInput.Unlisted).host
        assertTrue(host, host.startsWith("xn--") && host.endsWith(".uniswap.org"))
    }

    @Test
    fun otherSchemesAreNotSecureAndOpenNothing() {
        listOf(
            "http://beefy.finance",
            "HTTP://app.uniswap.org",
            "http:beefy.finance",
            "ftp://files.example.com",
            "javascript:alert(1)",
            "javascript:alert( 'a.b' )",
            "data:text/html,<p>a.b</p>",
            "file:///etc/hosts",
            "mailto:a@example.com",
            "wc:8a5e5bdc@2?relay-protocol=irn",
            "about:blank",
            "intent://app.uniswap.org#Intent;end",
            // A scheme may hold dots: with no port number after its colon it is no host.
            "com.example.app://callback",
            "com.example.app:/oauth?code=1",
            "com.example.app:?code=1",
        ).forEach { text ->
            assertEquals(text, FieldInput.NotSecure(text), parse(text))
            assertNull(text, parse(text).address)
        }
    }

    @Test
    fun spacesAndTextThatIsNoHostMatchNothing() {
        assertNothing(
            "beefy .finance",
            "beefy.finance/a b",
            "evil.com app.uniswap.org",
            "app.uniswap.org\nevil.com",
            "https://",
            "https:beefy.finance",
            "https://localhost",
            "moonswap.",
            ".finance",
            "beefy..finance",
            "//beefy.finance",
            "https://[::1]",
            "beefy.finance:99999",
            "beefy.\"finance\"",
        )
    }

    @Test
    fun aNumberHostThatAWebViewWouldRewriteMatchesNothing() {
        assertNothing("3.14", "010.0.0.1", "1.2.3.4.", "beefy.0x1f")
    }
}
