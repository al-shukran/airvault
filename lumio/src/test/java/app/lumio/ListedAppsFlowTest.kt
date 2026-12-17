package app.lumio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.airvault.abi.AbiDecoder
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestBody
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.EvmReviewBuilder
import app.airvault.chains.evm.signer.EvmReviewResult
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignResponse
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestParser
import app.airvault.chains.solana.signer.SolanaSigner
import app.airvault.chains.solana.signer.toReview
import app.airvault.core.model.Approval
import app.airvault.core.model.Curve
import app.airvault.core.model.checkLabels
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.canonicalBytes
import app.lensly.app.export.PairingCodec
import app.lensly.app.testVaultGate
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.parse.ParserLimits
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.evm.rpcInUse
import app.lumio.market.BrowserVisit
import app.lumio.market.ConnectionStore
import app.lumio.market.ListedOrigins
import app.lumio.market.MarketApps
import app.lumio.market.MarketChainFamily
import app.lumio.market.positions.positionReaders
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.sign.SignPage
import app.lumio.market.sign.transaction.SiteTransactions
import app.lumio.market.sign.transaction.lenslyRegistry
import app.lumio.market.siteSigner
import app.lumio.market.siteWallet
import app.lumio.market.solanaSiteWallet
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.tokens.Erc20
import app.lumio.tokens.Reply
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.SIGN_WARNING_TAG
import app.lumio.ui.market.SiteConnectSheet
import app.lumio.ui.market.SiteNetworkSheet
import app.lumio.ui.market.SiteRefusal
import app.lumio.ui.market.SiteSession
import app.lumio.ui.market.SiteSignOverlay
import app.lumio.ui.market.SiteSigner
import app.lumio.ui.market.SiteTransactionRequests
import app.lumio.ui.market.SolanaSignOverlay
import app.lumio.ui.market.siteReads
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.URDecoder
import fr.acinq.bitcoin.Base58
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.abi.FunctionEncoder
import org.web3j.abi.datatypes.Address
import org.web3j.abi.datatypes.DynamicArray
import org.web3j.abi.datatypes.DynamicBytes
import org.web3j.abi.datatypes.Function
import org.web3j.abi.datatypes.generated.Uint256
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.Sign
import org.web3j.crypto.SignedRawTransaction
import org.web3j.crypto.StructuredDataEncoder
import org.web3j.crypto.TransactionDecoder
import org.web3j.crypto.TransactionEncoder
import org.web3j.crypto.transaction.type.Transaction1559
import org.web3j.utils.Numeric

/**
 * The automated test of the first release's 15 apps (#3886): each app's listed entry, open, connect, the request shapes it needs through the
 * providers, the browser's sheets and the hand-off, its refusals and whether Lumio reads a position of it.
 *
 * Simulated: the page (its messages are written here from the public EIP-712 types and contract calls, none recorded from a live site, and a
 * Solana program is a stand-in), the network (a local server), and Lensly (its own parser, review and, on Solana, signer, in this process; no
 * QR code is scanned). No live site, no chain and no second phone is involved. The results are in the comment on #3886.
 *
 * Each sheet that goes on to Lensly is checked for its warnings (these and no other), and what comes back is checked against what the page asked
 * for: the fields of the broadcast transaction, a signature over the page's own document, or the page's Solana bytes with only this account's
 * signature added. The figures of positions are checked in `app.lumio.market.positions`, not here.
 */
@RunWith(CborRobolectricRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = LumioApp::class, qualifiers = "w360dp-h780dp-xhdpi")
class ListedAppsFlowTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val broadcasts = CopyOnWriteArrayList<String>()
    private val solanaBroadcasts = CopyOnWriteArrayList<ByteArray>()

    private val seed = Mnemonic.toSeed(EvmFixtures.artMnemonic)
    private val from = PairFixtures.address(seed, 0)
    private val key = ECKeyPair.create(EvmFixtures.artKey)
    private val solanaPrivate = SolanaAccount.node(seed, 0).use { it.privateKey() }
    private val solanaKey = Ed25519Signer.publicKeyOf(solanaPrivate)
    private val solanaAddress = Base58.encode(solanaKey)

    private val app = ApplicationProvider.getApplicationContext<LumioApp>()
    private val database by lazy { LumioDatabase.open(app, File(tmp.root, "lumio.db")) }
    private lateinit var vault: LumioVault
    private val registry by lazy { lenslyRegistry(app.assets) }

    private lateinit var domain: String
    private lateinit var origin: SiteOrigin
    private lateinit var site: SiteSession
    private lateinit var transactions: SiteTransactionRequests
    private val sent = CopyOnWriteArrayList<String>()
    private var calls = 0
    private var chain = 1L
    private var lenslySignData = ByteArray(0)

    @Before
    fun open() {
        server.dispatcher = rpc()
        server.start()
        val gate = testVaultGate(Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF), attach = { LumioVault(it, database) })
        runBlocking { assertEquals(GateOutcome.Opened, createFirstVault(gate, OPENER.toCharArray())) }
        vault = gate.sessionAttachment() as LumioVault
        val accounts = listOf(PairFixtures.ethereumAccount(0, "Art 0", seed = seed), PairFixtures.solanaAccount(0, "Art 0", seed = seed))
        PairedWallets.save(vault.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(PairFixtures.payloadOf(accounts, seed = seed), null))), nowMs = 100L)
        val rpcs = mapOf(1L to rpcInUse(server.url("/1/").toString()), ARBITRUM to rpcInUse(server.url("/$ARBITRUM/").toString()))
        EvmSettingsStore.write(vault.session, EvmSettings(addressCount = 1, enabled = setOf(1L, ARBITRUM), rpc = rpcs))
    }

    @After
    fun close() {
        server.close()
        database.close()
    }

    // The 15 apps.

    @Test
    fun uniswap() = swapOnEthereum("Uniswap", "app.uniswap.org", UNISWAP_ROUTER, PERMIT2) {
        approvalSheet(typedParams(permitSingle(PERMIT2, UNISWAP_ROUTER)), UNISWAP_ROUTER)
    }

    @Test
    fun pancakeSwap() = swapOnEthereum("PancakeSwap", "pancake.xyz", PANCAKE_ROUTER, PANCAKE_PERMIT2) {
        // PancakeSwap's Permit2 is its own deployment, which Lumio's approval sheet does not know: the typed data sheet shows it.
        typedSheet(typedParams(permitSingle(PANCAKE_PERMIT2, PANCAKE_ROUTER)))
    }

    @Test
    fun oneInch() = swapOnEthereum("1inch", "1inch.com", ONEINCH_ROUTER, ONEINCH_ROUTER) {
        typedSheet(typedParams(oneInchOrder()))
    }

    @Test
    fun cowSwap() = appTest("CoW Swap", "swap.cow.fi", reader = false) {
        connectEthereum()
        approval(approve(USDC, COW_RELAYER), COW_RELAYER)
        typedSheet(typedParams(cowOrder()))
        refusals()
    }

    @Test
    fun jupiter() = appTest("Jupiter", "jup.ag", reader = false) {
        connectSolana()
        val warnings = listOf(SOL_UNREAD, SOL_UNNAMED_TOKEN, SOL_LOOKUP)
        solanaSigned(signSolana(jupiterSwap(), "signTransaction", warnings, JUPITER), jupiterSwap())
        val sentSignature = signSolana(jupiterSwap(), "signAndSendTransaction", warnings, JUPITER)
        assertEquals(1, solanaBroadcasts.size)
        assertSigned(jupiterSwap(), solanaBroadcasts.single())
        assertContentEquals(solanaBroadcasts.single().copyOfRange(1, 65), output(sentSignature, "signature"))
        solanaRefusals()
    }

    @Test
    fun raydium() = appTest("Raydium", "raydium.io", reader = false) {
        connectSolana()
        solanaSigned(signSolana(raydiumSwap(), "signTransaction", listOf(SOL_UNREAD), "0.002 SOL", TOKEN_PROGRAM), raydiumSwap())
        solanaRefusals()
    }

    @Test
    fun hyperliquid() = appTest("Hyperliquid", "app.hyperliquid.xyz", reader = true) {
        connectEthereum()
        switchTo(ARBITRUM)
        // Its web app places orders with an agent key, approved under the trading key warning.
        sign("eth_signTypedData_v4", typedParams(hyperliquidApproveAgent()), listOf(TRADING_KEY_WARNING), "Allow Trading Without Lensly?", AGENT)
        refusals(ARBITRUM)
    }

    @Test
    fun lighter() = appTest("Lighter", "app.lighter.xyz", reader = true) {
        connectEthereum()
        // It places orders with an API key that the wallet registers by a signed message, under the trading key warning.
        val register = """["${hex(LIGHTER_REGISTER.toByteArray())}","$from"]"""
        sign("personal_sign", register, listOf(TRADING_KEY_WARNING), "Allow Trading Without Lensly?", "0x" + "ab".repeat(40))
        val registerEcdsa = """["${hex(LIGHTER_REGISTER_ECDSA.toByteArray())}","$from"]"""
        sign("personal_sign", registerEcdsa, listOf(TRADING_KEY_WARNING), "Allow Trading Without Lensly?", "0x02" + "ab".repeat(32))
        refusals()
    }

    @Test
    fun gmx() = appTest("GMX", "app.gmx.io", reader = true) {
        connectEthereum()
        switchTo(ARBITRUM)
        approval(approve(ARBITRUM_USDC, GMX_ROUTER, ARBITRUM), GMX_ROUTER)
        call(transaction(GMX_EXCHANGE_ROUTER, gmxOrder(), value = "0x38d7ea4c68000"))
        // One-click trading, under the trading key warning.
        compose.runOnIdle {}
        sign("eth_signTypedData_v4", typedParams(gmxSubaccount()), listOf(TRADING_KEY_WARNING), "Allow Trading Without Lensly?", AGENT)
        refusals(ARBITRUM)
    }

    @Test
    fun aave() = appTest("Aave", "app.aave.com", reader = true) {
        connectEthereum()
        approval(approve(USDC, AAVE_POOL), AAVE_POOL)
        approvalSheet(typedParams(permit2612("USD Coin", "2", USDC, AAVE_POOL)), AAVE_POOL)
        call(transaction(AAVE_POOL, data("supply(address,uint256,address,uint16)", USDC, "100", from, "0")))
        refusals()
    }

    @Test
    fun compound() = appTest("Compound", "app.compound.xyz", reader = true) {
        connectEthereum()
        approval(approve(USDC, COMET_USDC), COMET_USDC)
        call(transaction(COMET_USDC, data("supply(address,uint256)", USDC, "100")))
        refusals()
    }

    @Test
    fun sky() = appTest("Sky", "app.sky.money", reader = true) {
        connectEthereum()
        approval(approve(USDS, SUSDS), SUSDS, TOKEN_OR_NFT, UNREGISTERED)
        call(transaction(SUSDS, data("deposit(uint256,address)", "100", from)))
        refusals()
    }

    @Test
    fun lido() = appTest("Lido", "stake.lido.fi", reader = true) {
        connectEthereum()
        call(transaction(STETH, data("submit(address)", "0x" + "0".repeat(40)), value = "0x16345785d8a0000"))
        // A withdrawal starts with a permit of stETH to the withdrawal queue.
        approvalSheet(typedParams(permit2612("Liquid staked Ether 2.0", "2", STETH, LIDO_QUEUE)), LIDO_QUEUE, UNREGISTERED)
        call(transaction(LIDO_QUEUE, data("claimWithdrawals(uint256[],uint256[])", "64", "96", "0", "0")))
        refusals()
    }

    @Test
    fun kamino() = appTest("Kamino", "kamino.com", reader = true) {
        connectSolana()
        solanaSigned(signSolana(kaminoDeposit(), "signTransaction", listOf(SOL_UNREAD, SOL_LOOKUP), Base58.encode(stand(11))), kaminoDeposit())
        solanaRefusals()
    }

    @Test
    fun jito() = appTest("Jito", "www.jito.network", reader = true) {
        connectSolana()
        // The stake pool deposit is signed first by a one-time key of the site: that signature must stay.
        solanaSigned(signSolana(jitoDeposit(), "signTransaction", listOf(SOL_UNREAD), "0.001 SOL", Base58.encode(stand(20))), jitoDeposit())
        solanaRefusals()
    }

    /** The listed entry, open and position reader of the app, then [body]. */
    private fun appTest(name: String, domainName: String, reader: Boolean, body: () -> Unit) {
        domain = domainName
        origin = assertNotNull(SiteOrigin.of("https://$domain"))
        val entry = MarketApps.ALL.single { it.name == name }
        assertEquals(domain, entry.domain)
        assertEquals(entry, ListedOrigins.appOf("https://$domain"))
        val bare = domain.removePrefix("www.")
        assertEquals(entry, ListedOrigins.appOf("https://$bare"))
        assertEquals(entry, ListedOrigins.appOf("https://www.$bare"))
        val visit = BrowserVisit("https://$domain/") { ListedOrigins.appOf("https://$it") != null }
        assertTrue(!visit.started("https://$domain/trade"), "A page of the site is held.")
        val hasReader = positionReaders(app, vault.session, marketplaceOn = true).any { it.app == name }
        assertEquals(reader, hasReader, "Position reader of $name")
        browse(visit)
        assertEquals(entry.chainFamily, ListedOrigins.familyOf(origin.shown))
        body()
    }

    private fun swapOnEthereum(name: String, domainName: String, router: String, permitSpender: String, typed: () -> Unit) =
        appTest(name, domainName, reader = false) {
            connectEthereum()
            approval(approve(USDC, permitSpender), permitSpender)
            typed()
            call(transaction(router, data("swap(address,address,uint256,uint256,address)", USDC, WETH, "100", "1", from)))
            refusals()
        }

    // The browser.

    private fun browse(visit: BrowserVisit) {
        transactions = SiteTransactionRequests(
            session = vault.session,
            reads = app.evmReadsFor(vault.session),
            attempts = vault.attempts,
            chainOf = { id ->
                val settings = EvmSettingsStore.read(vault.session)
                EvmCatalog.chains(app.registry, settings).firstOrNull { it.chainId == id && id in settings.enabled }
            },
            signerOf = { address ->
                val wallet = PairedWallets.list(vault.session).single()
                wallet.evmAccounts.firstOrNull { it.address.equals(address, ignoreCase = true) }?.let {
                    SiteSigner(wallet.siteWallet().accounts.first().name, it.index, wallet.fingerprint, wallet.id)
                }
            },
            registry = { registry },
            tokenIconOf = { _, _, symbol -> AssetIconSpec.Letter(symbol.take(1)) },
        )
        val approvals = approvalJobs(app, vault, NetworkSelection())
        val connections = ConnectionStore(vault.cache)
        val networkName: suspend (Long) -> String? = { id -> mapOf(1L to "Ethereum", ARBITRUM to "Arbitrum One")[id] }
        compose.setContent {
            val scope = rememberCoroutineScope()
            if (!this::site.isInitialized) {
                site = SiteSession(
                    connections = connections,
                    readWallet = { family ->
                        val wallet = PairedWallets.list(vault.session).single()
                        if (family == MarketChainFamily.SOLANA) wallet.solanaSiteWallet() else wallet.siteWallet()
                    },
                    pageUrl = { "https://$domain/" },
                    reads = siteReads(app, vault),
                    scope = scope,
                    blockhashValid = { true },
                    networkName = networkName,
                    signer = { family, address -> PairedWallets.list(vault.session).single().siteSigner(family, address) },
                    signingJob = { request -> transactions.jobAfter(request, approvals) },
                    solanaWallet = { PairedWallets.list(vault.session).single() },
                    broadcastSolana = { raw ->
                        solanaBroadcasts += raw
                        Base58.encode(raw.copyOfRange(1, 65))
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
                        account = site.accountOn(visit.host),
                        sheet = {
                            SiteConnectSheet(site, visit)
                            SiteNetworkSheet(site, visit) { AssetIconSpec.Letter(it.name.take(1)) }
                            SiteSignOverlay(site.signing, visit, onLock = {})
                            SolanaSignOverlay(site.solana, visit, onLock = {})
                            SiteRefusal(transactions, site, visit)
                        },
                    ) { androidx.compose.foundation.layout.Box(it) }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun send(method: String, params: String): String {
        val id = "${++calls}"
        compose.runOnIdle {
            site.receive(PageMessage("""{"id":"$id","method":"$method","params":$params}""", origin.value, true), PageChannel { sent.add(it) })
        }
        return id
    }

    private fun replyOf(id: String): JsonObject? =
        sent.map { Json.parseToJsonElement(it).jsonObject }.firstOrNull { it["id"]?.jsonPrimitive?.content == id }

    private fun await(what: () -> Boolean) = compose.waitUntil(20_000) { what() }

    private fun answered(id: String): JsonObject {
        await { replyOf(id) != null }
        return replyOf(id)!!
    }

    private fun errorCode(id: String): Int = answered(id).getValue("error").jsonObject.getValue("code").jsonPrimitive.int

    private fun resultOf(id: String) = answered(id)["result"] ?: error("No result: ${answered(id)}")

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun connectEthereum() {
        assertEquals(4100, errorCode(send("eth_call", """[{"to":"$USDC","data":"0x313ce567"},"latest"]""")), "A read before Connect")
        val id = send("eth_requestAccounts", "[]")
        await { site.requests.pending != null && shows("Connect") }
        compose.onNodeWithText("Connect").performClick()
        assertEquals("""["$from"]""".lowercase(), resultOf(id).toString().lowercase())
        assertEquals("\"0x1\"", resultOf(send("eth_chainId", "[]")).toString())
    }

    private fun switchTo(chain: Long) {
        val id = send("wallet_switchEthereumChain", """[{"chainId":"0x${chain.toString(16)}"}]""")
        await { site.requests.networks.pending != null && shows("Switch to Arbitrum One?") }
        compose.onNodeWithText("Switch to Arbitrum One").performClick()
        resultOf(id)
        assertEquals("\"0x${chain.toString(16)}\"", resultOf(send("eth_chainId", "[]")).toString())
        this.chain = chain
    }

    private fun connectSolana() {
        val id = send("connect", "{}")
        await { site.requests.pending != null && shows("Connect") }
        compose.onNodeWithText("Connect").performClick()
        val account = resultOf(id).jsonObject.getValue("accounts").jsonArray.single().jsonObject
        assertEquals(solanaAddress, account.getValue("address").jsonPrimitive.content)
    }

    /** An approval transaction: the approval sheet shows the amount and [spender]. */
    private fun approval(params: String, spender: String, vararg more: String) =
        sign("eth_sendTransaction", params, listOf(SPEND, *more), APPROVAL_TITLE, "100 USDC", spender, APPROVAL_NOTE)

    /** A permit: the approval sheet shows it, not the typed data sheet. */
    private fun approvalSheet(params: String, spender: String, vararg more: String) =
        sign("eth_signTypedData_v4", params, listOf(SPEND, *more), APPROVAL_TITLE, "100 USDC", spender, APPROVAL_NOTE)

    /** A call that no reader of Lensly's registry reads: its sheet shows the contract, the amount sent and the whole data. */
    private fun call(params: String) {
        val tx = transactionOf(params)
        val sends = BigDecimal(Numeric.decodeQuantity(tx.getValue("value"))).movePointLeft(18).stripTrailingZeros().toPlainString()
        sign("eth_sendTransaction", params, listOf(SiteTransactions.UNREAD_WARNING), requestTitle(), "$sends ETH", tx.getValue("to"), tx.getValue("data"), "0.00045 ETH")
    }

    /** A typed data request: its sheet shows every value of the message. */
    private fun typedSheet(params: String) {
        val message = Json.parseToJsonElement(documentOf(params)).jsonObject.getValue("message")
        sign("eth_signTypedData_v4", params, listOf(TYPED_WARNING), requestTitle(), *leaves(message).toTypedArray())
    }

    private fun leaves(element: JsonElement): List<String> =
        if (element is JsonObject) element.values.flatMap(::leaves) else listOf(element.jsonPrimitive.content)

    private fun requestTitle() = "Sign a Request from $domain?"

    private fun transactionOf(params: String) =
        Json.parseToJsonElement(params).jsonArray.single().jsonObject.mapValues { it.value.jsonPrimitive.content }

    private fun documentOf(params: String) = Json.parseToJsonElement(params).jsonArray[1].jsonPrimitive.content

    /**
     * Sends an Ethereum signing request, checks its sheet's [title], its [warnings] (these and no other) and that [shown] stand on it, lets
     * Lensly sign it, and checks that what was signed and given to the site is what the page asked for.
     */
    private fun sign(method: String, params: String, warnings: List<String>, title: String, vararg shown: String) {
        val id = send(method, params)
        await { site.signing.open != null || transactions.refused != null || replyOf(id) != null }
        assertNull(transactions.refused?.reason)
        assertNull(replyOf(id), "Answered before Lensly: ${replyOf(id)}")
        compose.waitForIdle()
        assertSheet(title, warnings, *shown)
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(5_000) { site.signing.page == SignPage.SHOW }
        val open = site.signing.open!!
        val reply = lenslyEthereum(open.parts)
        compose.runOnUiThread {
            site.signing.scan()
            runBlocking { site.signing.reply(reply) }
            assertNull(site.signing.notice)
        }
        answered(id)
        when (method) {
            "eth_sendTransaction" -> signedTransaction(id, transactionOf(params))
            "personal_sign" -> signedMessage(id, Numeric.hexStringToByteArray(Json.parseToJsonElement(params).jsonArray.first().jsonPrimitive.content))
            else -> signedDocument(id, documentOf(params))
        }
    }

    /** The sheet on screen. A warning is every text that follows a "!" mark. An address is compared without its groups and capitals. */
    private fun assertSheet(title: String, warnings: List<String>, vararg shown: String) {
        val nodes = compose.onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        fun textOf(index: Int, siblings: List<SemanticsNode>) =
            siblings.getOrNull(index)?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
        val texts = nodes.mapNotNull { textOf(0, listOf(it)) }
        val headings = nodes.filter { SemanticsProperties.Heading in it.config }.mapNotNull { textOf(0, listOf(it)) }
        val found = nodes.mapNotNull { node ->
            when {
                node.config.getOrNull(SemanticsProperties.TestTag) == SIGN_WARNING_TAG -> textOf(0, listOf(node))
                textOf(0, listOf(node)) == "!" -> node.parent!!.children.let { siblings -> textOf(siblings.indexOfFirst { it.id == node.id } + 1, siblings) }
                else -> null
            }
        }.filterNot { it in headings }
        assertEquals(title, headings.firstOrNull())
        assertEquals(warnings, found, title)
        fun plain(text: String) = text.replace(" ", "").lowercase()
        val plainTexts = texts.map(::plain)
        for (value in shown) assertTrue(plain(value) in plainTexts, "$value is not on the sheet: $texts")
    }

    /** The broadcast transaction is the page's own, signed by the account, and it is the one Lensly was asked to sign. */
    private fun signedTransaction(id: String, asked: Map<String, String>) {
        val raw = broadcasts.last()
        assertEquals(Numeric.toHexString(Hash.sha3(Numeric.hexStringToByteArray(raw))), resultOf(id).jsonPrimitive.content)
        val signed = assertIs<SignedRawTransaction>(TransactionDecoder.decode(raw))
        val tx = assertIs<Transaction1559>(signed.transaction)
        assertEquals(chain, tx.chainId)
        assertEquals(asked.getValue("to").lowercase(), tx.to.lowercase())
        assertEquals(Numeric.decodeQuantity(asked["value"] ?: "0x0"), tx.value)
        assertEquals(asked.getValue("data").lowercase(), Numeric.prependHexPrefix(tx.data).lowercase())
        assertEquals(BigInteger.valueOf(NONCE + broadcasts.size - 1L), tx.nonce)
        assertEquals(BigInteger.valueOf(150_000), tx.gasLimit)
        assertEquals(BigInteger.valueOf(3_000_000_000), tx.maxFeePerGas)
        assertEquals(BigInteger.valueOf(1_000_000_000), tx.maxPriorityFeePerGas)
        val unsigned = RawTransaction.createTransaction(chain, tx.nonce, tx.gasLimit, tx.to, tx.value, tx.data, tx.maxPriorityFeePerGas, tx.maxFeePerGas)
        assertContentEquals(lenslySignData, TransactionEncoder.encode(unsigned))
        assertEquals(from.lowercase(), signed.from.lowercase())
    }

    /** The signature given to the site recovers to the account over the page's own message. */
    private fun signedMessage(id: String, message: ByteArray) {
        val signature = Numeric.hexStringToByteArray(resultOf(id).jsonPrimitive.content)
        assertEquals(65, signature.size)
        val data = Sign.SignatureData(signature[64], signature.copyOfRange(0, 32), signature.copyOfRange(32, 64))
        val signer = Sign.signedPrefixedMessageToKey(message, data)
        assertEquals(from.lowercase(), "0x" + org.web3j.crypto.Keys.getAddress(signer))
    }

    /** The signature given to the site recovers to the account over the page's own document. */
    private fun signedDocument(id: String, document: String) {
        val signature = Numeric.hexStringToByteArray(resultOf(id).jsonPrimitive.content)
        assertEquals(65, signature.size)
        val data = Sign.SignatureData(signature[64], signature.copyOfRange(0, 32), signature.copyOfRange(32, 64))
        val signer = Sign.signedMessageHashToKey(StructuredDataEncoder(document).hashStructuredData(), data)
        assertEquals(from.lowercase(), "0x" + org.web3j.crypto.Keys.getAddress(signer))
    }

    /** Lensly's side of an Ethereum request: its parser and its review must take it, then the account's key signs. */
    private fun lenslyEthereum(parts: List<String>): UR {
        val ur = scanAll(parts)
        val outcome = assertIs<ParseOutcome.Parsed>(EvmRequestParser.parse(ur.type, ur.cborBytes, ParserLimits()))
        val review = EvmReviewBuilder(registry, AbiDecoder::decode, unknownCalls = UnknownCallPolicy.WARN)
            .review(EvmRequestBody.decode(outcome.request.body), from)
        assertIs<EvmReviewResult.Ok>(review, "Lensly refuses: $review")
        val request = assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(ur)).request
        lenslySignData = request.signData
        val signature = when (request.dataType) {
            DataType.TYPED_DATA -> {
                val typed = assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(request.signData)).data
                Sign.signMessage(typed.digest(), key, false).let { it.r + it.s + it.v }
            }
            DataType.PERSONAL_MESSAGE -> Sign.signPrefixedMessage(request.signData, key).let { it.r + it.s + it.v }
            else -> Sign.signMessage(request.signData, key).let { it.r + it.s + byteArrayOf((it.v[0] - 27).toByte()) }
        }
        val scanner = UrScanner()
        scanner.receive(EthSignatureEncoder.encode(request.requestId!!, signature).first())
        return scanner.result()!!
    }

    private fun scanAll(parts: List<String>): UR {
        val scanner = UrScanner()
        for (part in parts) if (scanner.result() == null) scanner.receive(part)
        return assertNotNull(scanner.result())
    }

    /** A person can refuse, and a raw hash never reaches Lensly. */
    private fun refusals(chain: Long = 1L) {
        val message = send("personal_sign", """["0x68656c6c6f","$from"]""")
        await { site.signing.open != null }
        compose.waitForIdle()
        compose.onNodeWithText("Refuse").performClick()
        assertEquals(4001, errorCode(message))

        val hashed = send("eth_sign", """["$from","0x${"11".repeat(32)}"]""")
        await { transactions.refused != null }
        compose.waitForIdle()
        compose.onNodeWithText("Back to $domain".breakableHost()).performClick()
        assertEquals(4200, errorCode(hashed))

        assertEquals(4200, errorCode(send("eth_signTypedData_v3", "[]")))
    }

    // Solana.

    private fun signSolana(transaction: ByteArray, method: String, warnings: List<String>, vararg shown: String): String {
        val input = """{"account":"$solanaAddress","transaction":"${Base64.getEncoder().encodeToString(transaction)}"}"""
        val id = send(method, """{"inputs":[$input]}""")
        await { site.signing.open != null || site.solana.refused != null || replyOf(id) != null }
        assertNull(site.solana.refused?.refusal?.reason)
        compose.waitForIdle()
        assertSheet(requestTitle(), warnings, *shown)
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(5_000) { site.signing.page == SignPage.SHOW }
        val reply = lenslySolana(site.signing.open!!.parts, messageOf(transaction))
        compose.runOnUiThread {
            site.signing.scan()
            runBlocking { site.signing.reply(reply) }
            assertNull(site.signing.notice)
        }
        answered(id)
        return id
    }

    private fun output(id: String, name: String): ByteArray =
        Base64.getDecoder().decode(resultOf(id).jsonObject.getValue("outputs").jsonArray.single().jsonObject.getValue(name).jsonPrimitive.content)

    /** The site gets its own bytes back with the account's signature in slot 0: every other byte, a site's signature too, is unchanged. */
    private fun solanaSigned(id: String, transaction: ByteArray) = assertSigned(transaction, output(id, "signedTransaction"))

    private fun assertSigned(transaction: ByteArray, signed: ByteArray) {
        assertTrue(Ed25519Signer.verify(solanaKey, messageOf(transaction), signed.copyOfRange(1, 65)))
        assertContentEquals(transaction, signed.copyOf().also { it.fill(0, 1, 65) })
    }

    private fun messageOf(transaction: ByteArray) = transaction.copyOfRange(1 + 64 * transaction[0].toInt(), transaction.size)

    private fun lenslySolana(parts: List<String>, message: ByteArray): UR {
        val decoder = URDecoder()
        parts.forEach { decoder.receivePart(it) }
        val body = assertNotNull(decoder.result).ur.cborBytes
        val request = assertIs<ParseOutcome.Parsed>(SolanaRequestParser.parse(SolSignRequest.UR_TYPE, body, ParserLimits())).request
        // Lensly's default Unknown Contract Calls setting is "Warn"; a phone set to "Refuse" refuses these programs.
        val signer = SolanaSigner(UnknownCallPolicy.WARN)
        val response = signer.sign(signer.decode(request), approvalOf(request), Keys())
        assertContentEquals(message, assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body)).request.signData)
        return UR(SolSignResponse.UR_TYPE, response.cbor)
    }

    private fun approvalOf(request: AppRequest): Approval {
        val parsed = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body)).request
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(parsed, listOf(solanaKey))).review.toReview()
        // The person on Lensly ticks every check box its review asks for; a warning that stops signing gives no approval.
        val approval = Approval.of(review, review.checkLabels().toSet(), "wallet", 0, request.canonicalBytes())
        return assertNotNull(approval, "Lensly does not sign: ${review.warnings}")
    }

    private inner class Keys : KeyAccess {
        override fun publicKey(curve: Curve, path: Path): PublicKey = PublicKey(curve, solanaKey)

        override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray = Ed25519Signer.sign(solanaPrivate, message)

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature = error("not used by Solana")

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("not used by Solana")
    }

    /** Refused: several transactions in one request, a test network, a message version Lumio does not declare, and the person's own "Refuse". */
    private fun solanaRefusals() {
        val encoded = Base64.getEncoder().encodeToString(raydiumSwap())
        val one = """{"account":"$solanaAddress","transaction":"$encoded"}"""
        assertEquals(4200, errorCode(send("signTransaction", """{"inputs":[$one,$one]}""")))
        assertEquals(4200, errorCode(send("signAllTransactions", """{"inputs":[$one]}""")))
        val devnet = """{"account":"$solanaAddress","transaction":"$encoded","chain":"solana:devnet"}"""
        assertEquals(4200, errorCode(send("signTransaction", """{"inputs":[$devnet]}""")))

        // A version 0 transaction that Lumio takes, with only its version byte changed to 1.
        val version1 = jupiterSwap().also { it[65] = 0x81.toByte() }
        val unread = send("signTransaction", """{"inputs":[{"account":"$solanaAddress","transaction":"${Base64.getEncoder().encodeToString(version1)}"}]}""")
        await { site.solana.refused != null }
        assertEquals("Lumio could not read what $domain asked you to sign, so it did not pass it to Lensly.", site.solana.refused!!.refusal.reason)
        compose.runOnIdle { site.solana.closeRefusal() }
        assertEquals(-32602, errorCode(unread))

        val refused = send("signTransaction", """{"inputs":[$one]}""")
        await { site.signing.open != null }
        compose.waitForIdle()
        compose.onNodeWithText("Refuse").performClick()
        assertEquals(4001, errorCode(refused))
    }

    // Solana transactions, built as a site's library serializes them.

    private class Ix(val program: Int, val accounts: List<Int>, val data: ByteArray)

    private class Lookup(val writable: Int, val readOnly: Int)

    private fun message(keys: List<ByteArray>, signers: Int, readOnlyKeys: Int, instructions: List<Ix>, lookup: Lookup? = null): ByteArray {
        var out = if (lookup != null) byteArrayOf(0x80.toByte()) else ByteArray(0)
        out += byteArrayOf(signers.toByte(), 0, readOnlyKeys.toByte(), keys.size.toByte()) + keys.fold(ByteArray(0), ByteArray::plus)
        out += ByteArray(32) { 0x42 } + byteArrayOf(instructions.size.toByte())
        for (ix in instructions) {
            out += byteArrayOf(ix.program.toByte(), ix.accounts.size.toByte()) + ByteArray(ix.accounts.size) { ix.accounts[it].toByte() }
            out += byteArrayOf(ix.data.size.toByte()) + ix.data
        }
        if (lookup != null) {
            out += byteArrayOf(1) + ByteArray(32) { 5 } + byteArrayOf(lookup.writable.toByte()) + ByteArray(lookup.writable) { it.toByte() }
            out += byteArrayOf(lookup.readOnly.toByte()) + ByteArray(lookup.readOnly) { (it + lookup.writable).toByte() }
        }
        return out
    }

    private fun unsigned(message: ByteArray, signers: Int = 1, siteSignature: ByteArray? = null): ByteArray {
        var out = byteArrayOf(signers.toByte()) + ByteArray(64)
        if (signers == 2) out += siteSignature!!
        return out + message
    }

    private fun program(id: String) = Base58.decode(id)

    private fun stand(n: Int) = ByteArray(32) { (n + it).toByte() }

    private fun computeLimit() = byteArrayOf(2) + littleEndian(300_000, 4)

    private fun computePrice() = byteArrayOf(3) + littleEndian(1_000, 8)

    private fun littleEndian(value: Long, size: Int) = ByteArray(size) { (value ushr (8 * it)).toByte() }

    private fun transferIx(program: Int, fromAt: Int, toAt: Int, lamports: Long) = Ix(program, listOf(fromAt, toAt), littleEndian(2, 4) + littleEndian(lamports, 8))

    /** Compute budget, an idempotent token account whose mint comes from a lookup table, and the swap program with lookup accounts. */
    private fun jupiterSwap(): ByteArray {
        val keys = listOf(solanaKey, stand(1), SYSTEM, program(TOKEN_PROGRAM), program(COMPUTE_BUDGET), program(ATA_PROGRAM), program(JUPITER))
        val mint = keys.size
        return unsigned(
            message(
                keys, 1, 5,
                listOf(
                    Ix(4, emptyList(), computeLimit()), Ix(4, emptyList(), computePrice()),
                    Ix(5, listOf(0, 1, 0, mint, 2, 3), byteArrayOf(1)),
                    Ix(6, listOf(3, 0, 1, mint + 1, mint), ByteArray(24) { 3 }),
                ),
                Lookup(1, 1),
            ),
        )
    }

    /** Wrap SOL into the account's own token account, sync it, swap, and close the account back to the wallet. */
    private fun raydiumSwap(): ByteArray {
        val keys = listOf(solanaKey, stand(1), stand(2), SYSTEM, program(TOKEN_PROGRAM), program(COMPUTE_BUDGET), stand(9))
        return unsigned(
            message(
                keys, 1, 4,
                listOf(
                    Ix(5, emptyList(), computeLimit()), transferIx(3, 0, 1, 2_000_000), Ix(4, listOf(1), byteArrayOf(17)),
                    Ix(6, listOf(0, 1, 2, 4), ByteArray(24) { 1 }), Ix(4, listOf(1, 0, 0), byteArrayOf(9)),
                ),
            ),
        )
    }

    private fun kaminoDeposit(): ByteArray {
        val keys = listOf(solanaKey, stand(1), stand(2), program(TOKEN_PROGRAM), program(COMPUTE_BUDGET), stand(11))
        return unsigned(
            message(
                keys, 1, 3,
                listOf(Ix(4, emptyList(), computeLimit()), Ix(5, listOf(0, 1, 2, 3, keys.size), ByteArray(16) { 7 })),
                Lookup(1, 0),
            ),
        )
    }

    private fun jitoDeposit(): ByteArray {
        // The site's one-time key is the second signer: the wallet funds it, and the pool takes the SOL from it.
        val keys = listOf(solanaKey, stand(20), stand(2), SYSTEM, stand(12))
        return unsigned(
            message(keys, 2, 2, listOf(transferIx(3, 0, 1, 1_000_000), Ix(4, listOf(1, 2, 0), byteArrayOf(14) + littleEndian(1_000_000, 8)))),
            signers = 2,
            siteSignature = JITO_SITE_SIGNATURE,
        )
    }

    // Ethereum request shapes.

    private fun transaction(to: String, data: String, value: String = "0x0") = """[{"from":"$from","to":"$to","data":"$data","value":"$value"}]"""

    private fun approve(token: String, spender: String, chain: Long = 1L) =
        """[{"from":"$from","to":"$token","chainId":"0x${chain.toString(16)}","data":"${Erc20.approve(spender, BigInteger.valueOf(100_000_000))}"}]"""

    /** A call of [signature] whose arguments are each one word: an address, or a number. */
    private fun data(signature: String, vararg words: String): String {
        val selector = Hash.sha3String(signature).substring(0, 10)
        return selector + words.joinToString("") {
            val hex = if (it.startsWith("0x")) it.removePrefix("0x") else BigInteger(it).toString(16)
            hex.padStart(64, '0').lowercase()
        }
    }

    /** GMX's router batch: send the execution fee and the collateral, then create the order. */
    private fun gmxOrder(): String {
        fun inner(signature: String, vararg words: String) = DynamicBytes(Numeric.hexStringToByteArray(data(signature, *words)))
        val calls = listOf(
            inner("sendWnt(address,uint256)", GMX_EXCHANGE_ROUTER, "1000000000000000"),
            inner("sendTokens(address,address,uint256)", ARBITRUM_USDC, GMX_EXCHANGE_ROUTER, "100"),
            inner("createOrder(uint256)", "1"),
        )
        return FunctionEncoder.encode(Function("multicall", listOf(DynamicArray(DynamicBytes::class.java, calls)), emptyList()))
    }

    private fun typedParams(document: String) = """["$from",${Json.encodeToString(String.serializer(), document)}]"""

    private fun members(vararg pairs: String) = pairs.joinToString(",", "[", "]") { """{"name":"${it.substringBefore(':')}","type":"${it.substringAfter(':')}"}""" }

    private fun typed(primary: String, domainTypes: String, domainJson: String, types: String, message: String) =
        """{"types":{"EIP712Domain":$domainTypes,$types},"primaryType":"$primary","domain":$domainJson,"message":$message}"""

    private fun fullDomain(name: String, version: String, contract: String, chain: Long = 1L) =
        members("name:string", "version:string", "chainId:uint256", "verifyingContract:address") to
            """{"name":"$name","version":"$version","chainId":$chain,"verifyingContract":"$contract"}"""

    private fun permit2612(name: String, version: String, token: String, spender: String): String {
        val (types, domainJson) = fullDomain(name, version, token)
        return typed(
            "Permit", types, domainJson,
            """"Permit":${members("owner:address", "spender:address", "value:uint256", "nonce:uint256", "deadline:uint256")}""",
            """{"owner":"$from","spender":"$spender","value":"100000000","nonce":0,"deadline":1900000000}""",
        )
    }

    private fun permitSingle(permit2: String, spender: String): String = typed(
        "PermitSingle",
        members("name:string", "chainId:uint256", "verifyingContract:address"),
        """{"name":"Permit2","chainId":1,"verifyingContract":"$permit2"}""",
        """"PermitSingle":${members("details:PermitDetails", "spender:address", "sigDeadline:uint256")},""" +
            """"PermitDetails":${members("token:address", "amount:uint160", "expiration:uint48", "nonce:uint48")}""",
        """{"details":{"token":"$USDC","amount":"100000000","expiration":"1900000000","nonce":"0"},"spender":"$spender","sigDeadline":"1900000000"}""",
    )

    private fun oneInchOrder(): String {
        val (types, domainJson) = fullDomain("1inch Aggregation Router", "6", ONEINCH_ROUTER)
        return typed(
            "Order", types, domainJson,
            """"Order":${members("salt:uint256", "maker:address", "receiver:address", "makerAsset:address", "takerAsset:address",
                "makingAmount:uint256", "takingAmount:uint256", "makerTraits:uint256")}""",
            """{"salt":"1","maker":"$from","receiver":"$from","makerAsset":"$USDC","takerAsset":"$WETH","makingAmount":"100","takingAmount":"1","makerTraits":"0"}""",
        )
    }

    private fun cowOrder(): String {
        val (types, domainJson) = fullDomain("Gnosis Protocol", "v2", COW_SETTLEMENT)
        return typed(
            "Order", types, domainJson,
            """"Order":${members("sellToken:address", "buyToken:address", "receiver:address", "sellAmount:uint256", "buyAmount:uint256",
                "validTo:uint32", "appData:bytes32", "feeAmount:uint256", "kind:string", "partiallyFillable:bool", "sellTokenBalance:string",
                "buyTokenBalance:string")}""",
            """{"sellToken":"$USDC","buyToken":"$WETH","receiver":"$from","sellAmount":"100","buyAmount":"1","validTo":1900000000,""" +
                """"appData":"0x${"00".repeat(32)}","feeAmount":"0","kind":"sell","partiallyFillable":false,"sellTokenBalance":"erc20","buyTokenBalance":"erc20"}""",
        )
    }

    private fun hyperliquidApproveAgent(): String {
        val (types, domainJson) = fullDomain("HyperliquidSignTransaction", "1", "0x" + "0".repeat(40), ARBITRUM)
        return typed(
            "HyperliquidTransaction:ApproveAgent", types, domainJson,
            """"HyperliquidTransaction:ApproveAgent":${members("hyperliquidChain:string", "agentAddress:address", "agentName:string", "nonce:uint64")}""",
            """{"hyperliquidChain":"Mainnet","agentAddress":"$AGENT","agentName":"","nonce":1}""",
        )
    }

    private fun gmxSubaccount(): String {
        val (types, domainJson) = fullDomain("GmxBaseGelatoRelayRouter", "1", GMX_ROUTER, ARBITRUM)
        return typed(
            "SubaccountApproval", types, domainJson,
            """"SubaccountApproval":${members("subaccount:address", "shouldAdd:bool", "expiresAt:uint256", "maxAllowedCount:uint256")}""",
            """{"subaccount":"$AGENT","shouldAdd":true,"expiresAt":"9","maxAllowedCount":"9"}""",
        )
    }

    private fun hex(bytes: ByteArray) = Numeric.toHexString(bytes)

    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            val chain = request.url.pathSegments.first().toLong()
            val result = when (val method = Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1)) {
                "eth_call" -> "\"0x${if (Erc20.DECIMALS in body) Reply.uint(6) else Reply.text("USDC")}\""
                "eth_getBalance" -> "\"0xde0b6b3a7640000\""
                "eth_feeHistory" -> "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
                "eth_maxPriorityFeePerGas" -> "\"0x3b9aca00\""
                "eth_estimateGas" -> "\"0x186a0\""
                "eth_chainId" -> "\"0x${chain.toString(16)}\""
                "eth_getTransactionCount" -> "\"0x${(NONCE + broadcasts.size).toString(16)}\""
                "eth_sendRawTransaction" -> {
                    val raw = Regex("\"params\":\\[\"(0x[0-9a-f]+)\"").find(body)!!.groupValues[1]
                    broadcasts += raw
                    "\"${Numeric.toHexString(Hash.sha3(Numeric.hexStringToByteArray(raw)))}\""
                }
                else -> return MockResponse.Builder().code(400).body("Unexpected $method").build()
            }
            return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
        }
    }

    private companion object {
        /** The footer note of the approval sheet, for a transaction and a permit alike. */
        const val APPROVAL_NOTE = "Check the spender and the amount on Lensly before you approve."
        const val APPROVAL_TITLE = "Let a Contract Spend Your USDC?"
        const val SPEND = "This spender can move up to 100 USDC, now and later."
        /** Lensly's warning on an approve of a contract outside its token list (#4170). */
        const val TOKEN_OR_NFT = "Approval: Lensly cannot tell whether this contract is a token or an NFT collection. " +
            "The number can be an NFT token ID, which lets the spender take that NFT, or an amount of tokens the spender can spend."
        const val UNREGISTERED = "This contract is not in Lensly's token registry, so Lensly cannot check its name or decimals."
        const val TYPED_WARNING = "Lumio cannot check what this signature allows. It can be used later, with no further request to you."
        const val TRADING_KEY_WARNING =
            "After you sign, whoever holds this key can trade for your account without asking Lensly. Those trades can lose your funds."
        const val SOL_UNREAD = "Neither Lumio nor Lensly can confirm the amounts. This request can move funds from this account."
        const val SOL_UNNAMED_TOKEN = "Lumio cannot name this token. Check its mint address on Lensly."
        const val SOL_LOOKUP = "Some accounts come from address lookup tables. Lensly cannot check those addresses offline."
        const val NONCE = 7
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
        const val ARBITRUM = 42161L

        const val USDC = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
        const val WETH = "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"
        const val USDS = "0xdc035d45d973e3ec169d2276ddab16f1e407384f"
        const val SUSDS = "0xa3931d71877c0e7a3148cb7eb4463524fec27fbd"
        const val STETH = "0xae7ab96520de3a18e5e111b5eaab095312d7fe84"
        const val LIDO_QUEUE = "0x889edc2edab5f40e902b864ad4d7ade8e412f9b1"
        const val AAVE_POOL = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
        const val COMET_USDC = "0xc3d688b66703497daa19211eedff47f25384cdc3"
        const val PERMIT2 = "0x000000000022d473030f116ddee9f6b43ac78ba3"
        const val PANCAKE_PERMIT2 = "0x31c2f6fcff4f8759b3bd5bf0e1084a055615c768"
        const val UNISWAP_ROUTER = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"
        const val PANCAKE_ROUTER = "0x65b382653f7c31bc0af67f188122035914a45a40"
        const val ONEINCH_ROUTER = "0x111111125421ca6dc452d289314280a0f8842a65"
        const val COW_RELAYER = "0xc92e8bdf79f0507f65a392b0ab4667716bfe0110"
        const val COW_SETTLEMENT = "0x9008d19f58aabd9ed0d60971565aa8510560ab41"
        const val ARBITRUM_USDC = "0xaf88d065e77c8cc2239327c5edb3a432268e5831"
        const val GMX_ROUTER = "0x517602bac704b72993997820981603f5e4901273"
        const val GMX_EXCHANGE_ROUTER = "0x1c3fa76e6e1088bce750f23a5bfcffa1efef6a41"
        const val AGENT = "0x1111111111111111111111111111111111111111"
        val LIGHTER_REGISTER = "Register Lighter Account\n\npubkey: 0x${"ab".repeat(40)}\nnonce: 0x0000000000000001\n" +
            "account index: 0x0000000000000002\napi key index: 0x0000000000000003\nOnly sign this message for a trusted client!"
        val LIGHTER_REGISTER_ECDSA = "Register Lighter Account\n\npubkey: 0x02${"ab".repeat(32)}\nnonce: 0x0000000000000001\n" +
            "account index: 0x0000000000000002\napi key index: 0x0000000000000003\nexpired at: 0x0000019b2a1c0000\nchainId: 0x0000000000000130"

        val SYSTEM = ByteArray(32)
        const val TOKEN_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        const val ATA_PROGRAM = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        const val COMPUTE_BUDGET = "ComputeBudget111111111111111111111111111111"
        const val JUPITER = "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4"
        val JITO_SITE_SIGNATURE = ByteArray(64) { 9 }
    }
}
