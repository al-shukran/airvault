package app.lumio.ui.market

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.core.model.AddressGroups
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.SolSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.CborRobolectricRunner
import app.lumio.LumioVault
import app.lumio.data.db.LumioDatabase
import app.lumio.market.BrowserVisit
import app.lumio.market.ConnectionStore
import app.lumio.market.MarketApps
import app.lumio.market.MarketChainFamily
import app.lumio.market.SiteSigner
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteReads
import app.lumio.market.provider.SiteRequest
import app.lumio.market.provider.SiteWallet
import app.lumio.market.sign.SignPage
import app.lumio.tokens.Permit2
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.breakableHost
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric
import java.io.File
import java.math.BigInteger
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A page's message and typed data requests from the provider to the sheet, to Lensly and back, or to the refusal that stops them. */
@RunWith(CborRobolectricRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class SiteMessageSheetsTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val key = ECKeyPair.create(BigInteger.valueOf(7_654_321L))
    private val address = Keys.toChecksumAddress(Keys.getAddress(key))
    private val solanaPrivateKey = SolanaAccount.node(ByteArray(64) { it.toByte() }, 0).use { it.privateKey() }
    private val solanaKey = Ed25519Signer.publicKeyOf(solanaPrivateKey)
    private val solanaAddress = Base58.encode(solanaKey)

    private val sent = mutableListOf<String>()
    private var url = ""

    private lateinit var database: LumioDatabase
    private lateinit var connections: ConnectionStore
    private lateinit var site: SiteSession
    private lateinit var scope: CoroutineScope

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "site.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        connections = ConnectionStore(LumioVault(session, database).cache)
    }

    @After
    fun close() = database.close()

    private fun browse(host: String, signerDelay: (suspend () -> Unit)? = null): SiteOrigin {
        val origin = SiteOrigin.of("https://$host")!!
        url = "https://$host/"
        val solana = host == "jup.ag"
        runBlocking { connections.connect("w1", origin, if (solana) solanaAddress else address) }
        val visit = BrowserVisit(url) { it == host }
        compose.setContent {
            scope = rememberCoroutineScope()
            if (!this::site.isInitialized) {
                site = SiteSession(
                    connections = connections,
                    readWallet = { SiteWallet("w1", listOf(SiteAccount("Demo 0", if (it == MarketChainFamily.SOLANA) solanaAddress else address))) },
                    pageUrl = { url },
                    reads = SiteReads { _, _, _ -> JsonPrimitive("0x0") },
                    scope = scope,
                    blockhashValid = { true },
                    networkName = { "Ethereum" },
                    signer = { family, _ ->
                        signerDelay?.invoke()
                        SiteSigner("Demo 0", 0, 0x01020304L, if (family == MarketChainFamily.SOLANA) listOf(solanaKey) else emptyList())
                    },
                )
            }
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ClearAirTheme {
                    BrowserScreen(
                        visit = visit,
                        network = "Ethereum",
                        networkIcon = AssetIconSpec.Chain(null),
                        onClose = {},
                        onLock = {},
                        onOpenLink = {},
                        sheet = { SiteSignOverlay(site.signing, visit, onLock = {}) },
                    ) { Box(it) }
                }
            }
        }
        return origin
    }

    private fun ask(origin: SiteOrigin, method: String, params: String, id: String = "1") = compose.runOnIdle { send(origin, method, params, id) }

    private fun send(origin: SiteOrigin, method: String, params: String, id: String = "1") =
        site.receive(PageMessage("""{"id":"$id","method":"$method","params":$params}""", origin.value, true), PageChannel { sent.add(it) })

    private fun personalSignParams(text: String) = """["${Numeric.toHexString(text.toByteArray())}","$address"]"""

    private fun personalSign(origin: SiteOrigin, text: String, id: String = "1") = ask(origin, "personal_sign", personalSignParams(text), id)

    private fun typedData(origin: SiteOrigin, document: String) = ask(origin, "eth_signTypedData_v4", """["$address",${JsonPrimitive(document)}]""")

    private fun document(chain: Int, primary: String, members: String, message: String, contract: String = "0x9008D19f58AAbD9eD0D60971565AA8510560ab41") =
        """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
            """"$primary":[$members]},"primaryType":"$primary","domain":{"name":"Gnosis Protocol v2","chainId":$chain,"verifyingContract":"$contract"},""" +
            """"message":$message}"""

    private fun order(chain: Int = 1) = document(chain, "Order", """{"name":"sellAmount","type":"uint256"}""", """{"sellAmount":"100000000"}""")

    private companion object {
        const val GENERIC_WARNING = "Lumio cannot check what this signature allows. It can be used later, with no further request to you."
        const val ZERO_WARNING = "This signature sets an allowance to 0. It removes the permission; it does not give a new one."
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun await(condition: () -> Boolean) = compose.waitUntil(5_000) { condition() }

    private fun answered(part: String) = await { sent.any { part in it } }

    private fun scanned(parts: List<String>): UR {
        val scanner = UrScanner()
        parts.forEach { scanner.receive(it) }
        return assertNotNull(scanner.result())
    }

    /** Refused: the sheet says why, the request has no code for Lensly, and the site gets an error once the sheet is closed. */
    private fun assertRefused(host: String, reason: String) {
        await { shows("Request Refused") }
        assertEquals(true, shows(reason))
        assertEquals(false, shows("Show to Lensly"))
        compose.runOnIdle {
            assertEquals(emptyList<String>(), site.signing.open?.parts)
            site.signing.show()
            assertEquals(SignPage.SHEET, site.signing.page)
        }
        assertEquals(emptyList<String>(), sent)

        compose.onNodeWithText("Back to $host".breakableHost()).performClick()

        answered("4001")
        await { !shows("Request Refused") }
    }

    @Test
    fun aMessageIsShownGoesToLenslyAndOnlyTheSignatureOfTheAccountReachesTheSite() {
        val text = "app.uniswap.org wants you to sign in"
        personalSign(browse("app.uniswap.org"), text)
        await { shows("Sign a Message from app.uniswap.org?") }
        assertEquals(true, shows(text))
        assertEquals(true, shows("Demo 0"))
        // #4169: the signing account's whole address stands on the sheet.
        assertEquals(true, shows(AddressGroups.group(Keys.toChecksumAddress(Keys.getAddress(key)))))
        assertEquals(true, shows("Sign only a message from a site you trust."))

        compose.onNodeWithText("Show to Lensly").performClick()
        compose.onNodeWithText("Show This to Lensly").assertExists()
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        val signature = Sign.signPrefixedMessage(text.toByteArray(), key).let { it.r + it.s + it.v }
        compose.runOnIdle {
            val reply = scanned(EthSignatureEncoder.encode(assertNotNull(site.signing.open).requestId, signature).take(1).toList())
            scope.launch { site.signing.reply(reply) }
        }

        answered(Numeric.toHexString(signature))
    }

    @Test
    fun refuseRejectsAndNothingIsSigned() {
        personalSign(browse("app.uniswap.org"), "Sign in")
        await { shows("Show to Lensly") }

        compose.onNodeWithText("Refuse").performClick()

        answered("4001")
        await { !shows("Show to Lensly") }
    }

    @Test
    fun typedDataShowsItsDomainAndEveryField() {
        typedData(browse("swap.cow.fi"), order())
        await { shows("Sign a Request from swap.cow.fi?") }

        for (text in listOf("Lumio cannot check", "Ethereum", "Gnosis Protocol v2", "Verifying contract", "ORDER", "sellAmount", "100000000")) {
            assertEquals(true, shows(text), text)
        }
        assertEquals(true, shows("Show to Lensly"))
        assertEquals(true, shows(GENERIC_WARNING))
        assertEquals(false, shows(ZERO_WARNING))
    }

    @Test
    fun typedDataOfAnotherChainIsRefused() {
        typedData(browse("app.uniswap.org"), order(chain = 10))

        assertRefused("app.uniswap.org", "a network with chain ID 10")
    }

    @Test
    fun malformedTypedDataIsRefused() {
        typedData(browse("app.aave.com"), "{\"types\":")

        assertRefused("app.aave.com", "Lumio could not read what app.aave.com asked you to sign")
    }

    @Test
    fun aPlainSolanaMessageIsRefusedAndNeverReachesLensly() {
        val message = Base64.getEncoder().encodeToString("Sign in to Jupiter".toByteArray())
        ask(browse("jup.ag"), "signMessage", """{"account":"$solanaAddress","message":"$message"}""")

        assertRefused("jup.ag", "jup.ag asked you to sign a plain message.")
    }

    @Test
    fun anOffChainSolanaMessageForTheAccountIsSignedAndAnswered() {
        val body = "Sign in to Jupiter".toByteArray()
        // Off-chain version 0: preamble, application domain, format, one signer, the length and the text.
        val message = byteArrayOf(-1) + "solana offchain".toByteArray() + byteArrayOf(0) + ByteArray(32) + byteArrayOf(1, 1) + solanaKey +
            byteArrayOf(body.size.toByte(), 0) + body
        val encoded = Base64.getEncoder().encodeToString(message)
        ask(browse("jup.ag"), "signMessage", """{"account":"$solanaAddress","message":"$encoded"}""")
        await { shows("Sign a Message from jup.ag?") }

        compose.onNodeWithText("Show to Lensly").performClick()
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        val signature = Ed25519Signer.sign(solanaPrivateKey, message)
        compose.runOnIdle {
            val reply = scanned(SolSignatureEncoder.encode(assertNotNull(site.signing.open).requestId, signature).take(1).toList())
            scope.launch { site.signing.reply(reply) }
        }

        answered(""""result":{"signedMessage":"$encoded","signature":"${Base64.getEncoder().encodeToString(signature)}"}""")
    }

    /** The refusal of a trading key: no code for Lensly, and the site gets an error once the sheet is closed. */
    private fun assertKeyRefused(body: String) {
        await { shows("Trading Key Refused") }
        assertEquals(true, shows(body))
        assertEquals(false, shows("Show to Lensly"))
        compose.runOnIdle {
            assertEquals(emptyList<String>(), site.signing.open?.parts)
            site.signing.show()
            assertEquals(SignPage.SHEET, site.signing.page)
        }
        assertEquals(emptyList<String>(), sent)

        compose.onNodeWithText("Back to the Site").performClick()

        answered("4001")
        await { !shows("Trading Key Refused") }
    }

    private fun listedRefusal(host: String) =
        "$host asked to let a key trade without Lensly. Lumio does not allow that request from this site, so it did not pass the request to Lensly."

    @Test
    fun aKeyDerivationSignatureIsRefusedOnAListedSite() {
        val members = """{"name":"action","type":"string"}"""

        typedData(browse("app.uniswap.org"), document(1, "dYdX", members, """{"action":"dYdX Chain Onboarding"}"""))

        assertKeyRefused(listedRefusal("app.uniswap.org"))
    }

    @Test
    fun aKeyMessageIsRefusedOnASiteThatIsNotInTheList() {
        personalSign(
            browse("beefy.finance"),
            "Register Lighter Account\n\npubkey: 0x${"ab".repeat(40)}\nnonce: 0x${"0".repeat(16)}\naccount index: 0x${"0".repeat(16)}\n" +
                "api key index: 0x${"0".repeat(16)}\nOnly sign this message for a trusted client!",
        )

        assertKeyRefused(
            "beefy.finance asked to let a key trade without Lensly. Lumio does not allow that for a site that is not in its list, " +
                "so it did not pass the request to Lensly.",
        )
    }

    private fun keyJobs() = MessageSignJobs(
        signer = { _, _ -> SiteSigner("Demo 0", 0, 0x01020304L, emptyList()) },
        networkName = { "Arbitrum" },
        apps = MarketApps.ALL.map { it.copy(tradingKeyAllowed = true) },
    )

    @Test
    fun theKeySheetOfAMessageShowsTheWarningOfTheMessage() {
        val message = "Register Lighter Account\n\npubkey: 0x${"ab".repeat(40)}\nnonce: 0x${"0".repeat(16)}\naccount index: 0x${"0".repeat(16)}\n" +
            "api key index: 0x${"0".repeat(16)}\nOnly sign this message for a trusted client!"
        val origin = assertNotNull(SiteOrigin.of("https://app.lighter.xyz"))
        val params = JsonArray(listOf(JsonPrimitive(Numeric.toHexString(message.toByteArray())), JsonPrimitive(address)))
        val job = assertNotNull(runBlocking { keyJobs().job(SiteRequest.PersonalSign(origin, 1L, address, params)) })

        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ClearAirTheme { assertNotNull(job.sheet).invoke({}, {}) }
            }
        }

        assertEquals(true, shows("Allow Trading Without Lensly?"))
        assertEquals(true, shows("A signature proves you hold this account, and a site can use it to act for you. Sign only a message from a site you trust."))
    }

    @Test
    fun aListedSiteThatMayHaveAKeyGetsTheWarningAheadOfLensly() {
        val jobs = keyJobs()
        val origin = assertNotNull(SiteOrigin.of("https://app.hyperliquid.xyz"))
        val agent = "0x5FbDB2315678afecb367f032d93F642f64180aa3"
        val document = """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
            """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
            """"HyperliquidTransaction:ApproveAgent":[{"name":"agentAddress","type":"address"}]},""" +
            """"primaryType":"HyperliquidTransaction:ApproveAgent","domain":{"name":"HyperliquidSignTransaction","version":"1",""" +
            """"chainId":42161,"verifyingContract":"0x0000000000000000000000000000000000000000"},"message":{"agentAddress":"$agent"}}"""
        val job = assertNotNull(
            runBlocking {
                jobs.job(SiteRequest.TypedData(origin, 42161L, address, JsonArray(listOf(JsonPrimitive(address), JsonPrimitive(document)))))
            },
        )
        val request = assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(scanned(assertNotNull(job.request).parts(ByteArray(16))))).request
        assertContentEquals(document.toByteArray(), request.signData)
        var shown = 0
        var refused = 0
        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ClearAirTheme { assertNotNull(job.sheet).invoke({ shown++ }, { refused++ }) }
            }
        }

        for (text in listOf(
            "Allow Trading Without Lensly?",
            "Requested by app.hyperliquid.xyz",
            "After you sign, whoever holds this key can trade for your account without asking Lensly. Those trades can lose your funds.",
            "Demo 0",
            "Trading key",
            "Account Address",
            "Lumio has not checked what else this key can do.",
            "Check the key address on Lensly before you sign.",
            // The warning of the typed data itself.
            GENERIC_WARNING,
        )) {
            assertEquals(true, shows(text), text)
        }
        // The account's address (#4169), then the key.
        val addresses = compose.onAllNodesWithTag(CONNECT_ADDRESS_TAG, useUnmergedTree = true)
        addresses.assertCountEquals(2)
        addresses[0].assertTextEquals(AddressGroups.group(address))
        addresses[1].assertContentDescriptionContains("5FbD", substring = true)
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.onNodeWithText("Refuse").performClick()
        compose.runOnIdle { assertEquals(1 to 1, shown to refused) }
    }

    @Test
    fun aPermitStaysUnsupported() {
        val origin = browse("app.uniswap.org")

        val permit = document(
            chain = 1,
            primary = "Permit",
            members = """{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},""" +
                """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}""",
            message = """{"owner":"$address","spender":"$address","value":"1","nonce":"0","deadline":"1797244200"}""",
        )
        typedData(origin, permit)
        answered("4200")

        compose.runOnIdle { assertNull(site.signing.open) }
    }

    /** A DAI-style permit that grants (allowed true) has no amount, so it has no approval sheet and the site is answered as unsupported. */
    @Test
    fun aDaiStylePermitThatGrantsStaysUnsupported() {
        val origin = browse("app.uniswap.org")

        val permit = document(
            chain = 1,
            primary = "Permit",
            members = """{"name":"holder","type":"address"},{"name":"spender","type":"address"},{"name":"nonce","type":"uint256"},""" +
                """{"name":"expiry","type":"uint256"},{"name":"allowed","type":"bool"}""",
            message = """{"holder":"$address","spender":"$address","nonce":"0","expiry":"0","allowed":true}""",
        )
        typedData(origin, permit)
        answered("4200")

        compose.runOnIdle { assertNull(site.signing.open) }
    }

    /** A permit of 0 removes an allowance, so it goes to Lensly on the typed data sheet, whose warning says it sets the allowance to 0 and gives no new permission. */
    @Test
    fun aPermitOfZeroIsShownToLensly() {
        val origin = browse("app.uniswap.org")

        val permit = document(
            chain = 1,
            primary = "Permit",
            members = """{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},""" +
                """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}""",
            message = """{"owner":"$address","spender":"$address","value":"0","nonce":"0","deadline":"1797244200"}""",
        )
        typedData(origin, permit)

        assertShownForLensly()
        assertEquals(true, shows(ZERO_WARNING))
        assertEquals(false, shows(GENERIC_WARNING))
    }

    /** A DAI-style permit with allowed false takes a permission away: it is a permit of 0 and gets the same warning. */
    @Test
    fun aDaiPermitThatRemovesTheAllowanceIsShownWithTheZeroWarning() {
        val origin = browse("app.uniswap.org")

        val permit = document(
            chain = 1,
            primary = "Permit",
            members = """{"name":"holder","type":"address"},{"name":"spender","type":"address"},{"name":"nonce","type":"uint256"},""" +
                """{"name":"expiry","type":"uint256"},{"name":"allowed","type":"bool"}""",
            message = """{"holder":"$address","spender":"$address","nonce":"0","expiry":"0","allowed":false}""",
        )
        typedData(origin, permit)

        assertShownForLensly()
        assertEquals(true, shows(ZERO_WARNING))
        assertEquals(false, shows(GENERIC_WARNING))
    }

    @Test
    fun aPermit2PermitOfZeroIsShownToLensly() {
        val origin = browse("app.uniswap.org")
        val details = """[{"name":"token","type":"address"},{"name":"amount","type":"uint160"},{"name":"expiration","type":"uint48"},{"name":"nonce","type":"uint48"}]"""
        val permit = """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
            """"PermitSingle":[{"name":"details","type":"PermitDetails"},{"name":"spender","type":"address"},{"name":"sigDeadline","type":"uint256"}],""" +
            """"PermitDetails":$details},"primaryType":"PermitSingle","domain":{"name":"Permit2","chainId":1,"verifyingContract":"${Permit2.ADDRESS}"},""" +
            """"message":{"details":{"token":"$address","amount":"0","expiration":"0","nonce":"0"},"spender":"$address","sigDeadline":"1797244200"}}"""
        typedData(origin, permit)

        assertShownForLensly()
        assertEquals(true, shows(ZERO_WARNING))
        assertEquals(false, shows(GENERIC_WARNING))
    }

    private fun assertShownForLensly() {
        await { shows("Sign a Request from app.uniswap.org?") }
        assertEquals(true, shows("Show to Lensly"))
        assertEquals(emptyList<String>(), sent)
    }

    @Test
    fun aRequestDroppedWhileItIsReadDoesNotOpen() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var reading = false
        personalSign(browse("app.uniswap.org") { reading = true; gate.await() }, "Sign in")
        await { reading }

        compose.runOnIdle {
            site.signing.drop()
            gate.complete(Unit)
        }

        answered("4001")
        compose.runOnIdle { assertNull(site.signing.open) }
    }

    @Test
    fun aRequestDroppedBeforeItIsReadDoesNotOpen() {
        val origin = browse("app.uniswap.org")

        compose.runOnIdle {
            send(origin, "personal_sign", personalSignParams("Sign in"))
            // The view starts another document of the same site before the message is read.
            site.signing.drop()
        }

        answered("4001")
        compose.runOnIdle { assertNull(site.signing.open) }
    }

    @Test
    fun refusingDoesNotRejectARequestThatIsStillRead() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var reads = 0
        val origin = browse("app.uniswap.org") { reads++; gate.await() }
        personalSign(origin, "First")
        await { reads == 1 }
        // One request at a time, also while one is read: a second one is told that one is open and is not read.
        personalSign(origin, "Second", id = "2")
        answered("-32002")
        sent.clear()

        // What "Refuse" and "Cancel Request" call ends an open request only, so the one still being read opens.
        compose.runOnIdle {
            site.signing.cancel()
            gate.complete(Unit)
        }

        await { shows("First") }
        compose.runOnIdle { assertEquals(listOf(emptyList<String>(), 1), listOf(sent, reads)) }
    }
}
