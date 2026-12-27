package app.lumio.ui.market

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.InnerCall
import app.airvault.chains.evm.signer.MulticallShape
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.evm.signer.encodeMulticall
import app.airvault.chains.evm.wallet.EvmWallet
import app.airvault.core.model.AddressGroups
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.SectionStyle
import app.lensly.core.registry.Registry
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.LumioVault
import app.lumio.data.db.LumioDatabase
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSentNonces
import app.lumio.evm.EvmSettings
import app.lumio.evm.rpcInUse
import app.lumio.evm.testReads
import app.lumio.market.BrowserVisit
import app.lumio.market.ConnectionStore
import app.lumio.market.MarketApp
import app.lumio.market.MarketApps
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteReads
import app.lumio.market.provider.SiteRequest
import app.lumio.market.provider.SiteWallet
import app.lumio.market.sign.SiteSignFlow
import app.lumio.market.sign.SiteSignJob
import app.lumio.market.sign.transaction.SiteTransaction
import app.lumio.market.sign.transaction.TransactionDetails
import app.lumio.market.sign.transaction.lenslyRegistry
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.kit.canonicalAddress
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import app.lumio.evm.RpcFailure
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric
import java.io.File
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A site's transaction on screen (#3871): what each sheet shows, what a refused request shows, and what the site is answered. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h2000dp-xhdpi")
class SiteTransactionSheetTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val answers = ConcurrentHashMap<String, String>()
    private val unavailable = ConcurrentHashMap.newKeySet<String>()

    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val origin = SiteOrigin.of("https://app.aave.com")!!
    private val key = ECKeyPair.create(BigInteger.valueOf(12345))
    private val from = Keys.toChecksumAddress(Keys.getAddress(key))
    private val to = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
    private val usdc = Keys.toChecksumAddress("0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48")
    private val router = Keys.toChecksumAddress("0x66a9893cc07d91d95644aedd05d03f95e1dba8af")
    private val tenthEther = BigInteger.TEN.pow(17)

    private lateinit var database: LumioDatabase
    private lateinit var session: VaultSession
    private lateinit var registry: Registry
    private lateinit var requests: SiteTransactionRequests

    @Before
    fun open() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                val method = Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                if (method in unavailable) return MockResponse.Builder().code(503).build()
                val asked = if (method == "eth_getTransactionCount" && "\"latest\"" in body) "latest" else method
                val result = answers[asked] ?: return MockResponse.Builder().code(400).build()
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
            }
        }
        server.start()
        answers["eth_getBalance"] = "\"${hex(BigInteger.TEN.pow(18))}\""
        answers["eth_getTransactionCount"] = "\"0x7\""
        answers["latest"] = "\"0x5\""
        answers["eth_feeHistory"] = "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
        answers["eth_maxPriorityFeePerGas"] = "\"0x3b9aca00\""
        answers["eth_estimateGas"] = "\"0x186a0\""
        answers["eth_chainId"] = "\"0x1\""
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "tx.db"))
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        registry = lenslyRegistry(RuntimeEnvironment.getApplication().assets)
        requests = transactionRequests(MarketApps.listed(debug = true))
    }

    private fun transactionRequests(apps: List<MarketApp>) = SiteTransactionRequests(
        session = session,
        reads = testReads(EvmSettings(rpc = mapOf(1L to rpcInUse(server.url("/").toString())))),
        attempts = TxAttemptStore(database.attempts(), TxKeys.from(session)),
        chainOf = { ethereum.takeIf { chain -> chain.chainId == it } },
        signerOf = { SiteSigner("Demo 0", 3, 9L, "wallet").takeIf { _ -> it == from } },
        registry = { registry },
        tokenIconOf = { _, _, symbol -> AssetIconSpec.Letter(symbol.take(1)) },
        apps = apps,
    )

    // A trading key (#3876): setTradingDelegate(address) of gTrade, and addSubaccount(address) of GMX.
    private val agent = "0x5FbDB2315678afecb367f032d93F642f64180aa3"
    private val delegate = "0x604755cf" + word(agent)
    private val subaccount = "0x3914f217" + word(agent)

    private fun batch(call: String): String {
        val inner = InnerCall(null, null, null, Numeric.hexStringToByteArray(call), null, null)
        return Numeric.toHexString(encodeMulticall(MulticallShape.BYTES_ARRAY, null, listOf(inner))!!)
    }

    /** A request that grants a key on gains.trade, read with the trading key allowed on every listed site. */
    private fun allowedGrant(data: String, value: String = "0x0"): SiteSignJob {
        requests = transactionRequests(MarketApps.listed(debug = true).map { it.copy(tradingKeyAllowed = true) })
        val site = assertNotNull(SiteOrigin.of("https://gains.trade"))
        return jobOf(SiteRequest.SignTransaction(site, 1L, from, params("""[{"to":"$to","data":"$data","value":"$value"}]""")))
    }

    @Test
    fun aTransactionThatGrantsAKeyIsRefusedForLensly() {
        for (method in listOf("sign", "send")) {
            for (data in listOf(delegate, subaccount, batch(subaccount))) {
                val json = params("""[{"to":"$to","data":"$data"}]""")
                val request =
                    if (method == "sign") SiteRequest.SignTransaction(origin, 1L, from, json) else SiteRequest.SendTransaction(origin, 1L, from, json)

                val job = jobOf(request)

                assertNull(job.request, "$method $data")
                assertEquals(0, server.requestCount, "a grant is refused before the network is read")
                sheetOf(job)
                assertShows("Trading Key Refused", "From app.aave.com", "Lumio does not allow that request from this site")
                assertHides("Show to Lensly")
            }
        }
    }

    @Test
    fun aListedSiteThatMayHaveAKeyGetsTheWarningOfALoneGrant() {
        EvmSentNonces.add(session, "wallet", 1L, from, 7L)

        val job = allowedGrant(delegate)

        assertNotNull(job.request)
        sheetOf(job)
        assertShows(
            "Allow Trading Without Lensly?", "Requested by gains.trade",
            "After you sign, whoever holds this key can trade for your account without asking Lensly. Those trades can lose your funds.",
            "Demo 0", "Trading key", "Lumio has not checked what else this key can do.", "Show to Lensly", "Refuse",
        )
        // The transaction's own warnings and rows stay on the sheet.
        assertShows(
            "Lumio cannot read this request", "This send uses nonce 7", "Ethereum", "Contract", "Data · 36 bytes", delegate, "Network Fee",
            "Lensly refuses a call it cannot read if its Unknown Contract Calls setting is Refuse.",
        )
        assertHides("Lensly does not read this call")
    }

    @Test
    fun aGrantThatSendsAValueOrSitsInABatchIsRefusedAlsoWhereAKeyIsAllowed() {
        for (job in listOf(allowedGrant(delegate, "0x1"), allowedGrant(batch(delegate)))) {
            assertNull(job.request)
            assertEquals(0, server.requestCount)
            sheetOf(job)
            assertShows("Trading Key Refused")
        }
    }

    @After
    fun close() {
        server.close()
        database.close()
    }

    private fun hex(value: BigInteger) = "0x" + value.toString(16)

    private fun word(value: BigInteger) = value.toString(16).padStart(64, '0')

    private fun word(address: String) = address.substring(2).lowercase().padStart(64, '0')

    /** execute(commands, inputs, deadline) of the Universal Router with one command, and the sender and 0.1 ETH as its input. */
    private fun execute(command: String): String = "0x3593564c" + word(BigInteger.valueOf(96)) + word(BigInteger.valueOf(160)) +
        word(BigInteger.valueOf(1_900_000_000)) + word(BigInteger.ONE) + command.padEnd(64, '0') + word(BigInteger.ONE) +
        word(BigInteger.valueOf(32)) + word(BigInteger.valueOf(64)) + word(BigInteger.ONE) + word(tenthEther)

    private val unknownData = "0x3593564c" + "00".repeat(224)

    private fun params(json: String) = Json.parseToJsonElement(json).jsonArray

    private fun signRequest(json: String) = SiteRequest.SignTransaction(origin, 1L, from, params(json))

    /** The job of [request]. A request that is refused waits for "Back", so it fails here with what its sheet says. */
    private fun jobOf(request: SiteRequest.Signing): SiteSignJob = runBlocking {
        val reading = async(Dispatchers.Default) { requests.job(request) }
        withTimeout(30_000) {
            while (!reading.isCompleted && requests.refused == null) delay(10)
        }
        requests.refused?.let { requests.close(); throw AssertionError(it.reason) }
        assertNotNull(reading.await())
    }

    private fun jobOf(transaction: String): SiteSignJob = jobOf(signRequest("[$transaction]"))

    private var screen by mutableStateOf<@Composable () -> Unit>({})
    private var composed = false

    private fun show(content: @Composable () -> Unit) {
        screen = content
        if (composed) return
        composed = true
        compose.setContent { CompositionLocalProvider(LocalReducedMotion provides true) { ClearAirTheme { screen() } } }
    }

    private fun sheetOf(job: SiteSignJob) = show { job.sheet!!.invoke({}, {}) }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun assertShows(vararg texts: String) = assertEquals(emptyList(), texts.filterNot(::shows))

    private fun assertHides(vararg texts: String) = assertEquals(emptyList(), texts.filter(::shows))

    /** The sign request that the codes of [job] carry. */
    private fun requestOf(job: SiteSignJob): EthSignRequest {
        val scanner = UrScanner()
        for (frame in assertNotNull(job.request).parts(ByteArray(16))) if (scanner.result() == null) scanner.receive(frame)
        return (EthSignRequest.decode(assertNotNull(scanner.result())) as EthSignRequest.Result.Ok).request
    }

    private fun signed(payload: ByteArray): ByteArray {
        val signature = Sign.signMessage(Hash.sha3(payload), key, false)
        return signature.r + signature.s + byteArrayOf((signature.v[0] - 27).toByte())
    }

    private fun await(condition: () -> Boolean) = compose.waitUntil(10_000) { condition() }

    @Test
    fun aSendIsShownFromItsBytesAndGoesToLensly() {
        val job = jobOf("""{"to":"$to","value":"${hex(tenthEther)}"}""")
        val request = requestOf(job)
        assertEquals("app.aave.com", request.origin)
        assertEquals(from, Keys.toChecksumAddress(Numeric.toHexString(request.address!!)))
        assertEquals(EvmWallet.pathOf(3), request.derivationPath)
        assertEquals(listOf<Any?>(9, 1L, DataType.TYPED_TRANSACTION), listOf(request.sourceFingerprint, request.chainId, request.dataType))

        sheetOf(job)

        assertShows(
            "Sign a Request from app.aave.com?", "This sends your ETH to the address below.", "Demo 0", "Ethereum", "0.1 ETH", "Network Fee",
            "These come from the transaction itself, not from the page.", "Check the address and the amount on Lensly before you sign.", "Show to Lensly", "Refuse",
        )
        assertHides("Contract", "Unknown Contract Calls")
        // #4169: the signing account's whole address stands on the sheet.
        assertShows("Account Address", AddressGroups.group(canonicalAddress(from)))
        val answer = job.answer(signed(request.signData)) as SiteAnswer.Signed
        val raw = Numeric.hexStringToByteArray((answer.result as JsonPrimitive).content)
        assertEquals(2, raw[0].toInt())
    }

    @Test
    fun aTokenTransferShowsItsTokenAndTheReadersRows() {
        sheetOf(jobOf("""{"to":"$usdc","data":"0xa9059cbb${word(to)}${word(BigInteger.valueOf(100_000_000))}"}"""))

        assertShows("transfer", "Token", "USDC", "100 USDC", "Contract", "Check the contract and the amount on Lensly before you sign.")
        assertHides("Sends", "Calldata", "Selector", "Word 1")
    }

    @Test
    fun aCallThatPaysShowsWhatItSendsAndLeavesOutTheRawBytes() {
        // WRAP_ETH (0x0b) of 0.1 ETH for the sender, which the signed package approves.
        sheetOf(jobOf("""{"to":"$router","value":"${hex(tenthEther)}","data":"${execute("0b")}"}"""))

        assertShows("execute", "Sends", "0.1 ETH", "These come from the transaction itself, not from the page.")
        assertHides("Calldata", "Selector", "Word 1", "Unknown Contract Calls")
    }

    @Test
    fun anUnknownCallSaysThatLenslyCanRefuseItAndWarnsOnce() {
        sheetOf(jobOf("""{"to":"$to","data":"$unknownData"}"""))

        assertShows(
            "Lumio cannot read this request", "Sends", "0 ETH", "Data · 228 bytes", unknownData,
            "Lensly refuses a call it cannot read if its Unknown Contract Calls setting is Refuse.", "Check the contract on Lensly before you sign.",
        )
        assertHides("Lensly does not read this call", "These come from")
    }

    @Test
    fun aListedCallReadInPartDoesNotSayThatLenslyCanRefuseIt() {
        val data = Numeric.hexStringToByteArray(unknownData)
        val tx = UnsignedTx(
            type = TxType.EIP1559, chainId = BigInteger.ONE, nonce = BigInteger.valueOf(7), maxPriorityFeePerGas = BigInteger.ONE, maxFeePerGas = BigInteger.TEN,
            gasPrice = null, gasLimit = BigInteger.valueOf(150_000), to = router, value = BigInteger.ZERO, data = unknownData,
        )
        val partly = SiteTransaction(
            ethereum, from, tx, ByteArray(1), 5L, BigInteger.TEN, TransactionDetails.Unread(router, data, null), "Lumio cannot read this request.", null,
            listOf("Lensly cannot read this call."), null,
        )

        show { SiteTransactionSheet("app.aave.com", "Demo 0", from, partly, null, null, {}, {}) }

        assertShows("Data · 228 bytes", "Lensly cannot read this call.", "app.aave.com")
        assertHides("Unknown Contract Calls")
        // #4228: the warning's "!" mark and the host's initial in the disc are decorative, so neither is spoken.
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("A", useUnmergedTree = true).assertCountEquals(0)
    }

    /** A row with a value in a section of steps is no step: it takes no number and its value is drawn. */
    @Test
    fun aRowWithAValueAfterTheStepsShowsItsValueAndNoNumber() {
        val tx = UnsignedTx(
            type = TxType.EIP1559, chainId = BigInteger.ONE, nonce = BigInteger.valueOf(7), maxPriorityFeePerGas = BigInteger.ONE, maxFeePerGas = BigInteger.TEN,
            gasPrice = null, gasLimit = BigInteger.valueOf(150_000), to = router, value = BigInteger.ZERO, data = unknownData,
        )
        val rows = listOf(ReviewRow("Swap the tokens", value = null, field = null), ReviewRow("Deadline", DisplayValue.Text("2030-01-01"), field = null))
        val call = TransactionDetails.Call("execute", router, null, listOf(ReviewSection("Steps", rows, SectionStyle.Steps)))
        val transaction = SiteTransaction(ethereum, from, tx, ByteArray(1), 5L, BigInteger.TEN, call, "A warning.", null, emptyList(), null)

        show { SiteTransactionSheet("app.aave.com", "Demo 0", from, transaction, null, null, {}, {}) }

        assertShows("1. Swap the tokens", "Deadline", "2030-01-01")
        assertHides("2. Deadline")
    }

    @Test
    fun aNonceAnOwnPendingSendHoldsIsWarnedAbout() {
        EvmSentNonces.add(session, "wallet", 1L, from, 7L)

        sheetOf(jobOf("""{"to":"$to","value":"0x1"}"""))

        assertShows("This send uses nonce 7, the same as a send you made that is still pending.")
    }

    @Test
    fun aRawHashNeverReachesLenslyAndShowsWhy() = runBlocking {
        val request = SiteRequest.SignHash(origin, 1L, from, params("""["$from","0x${"11".repeat(32)}"]"""))

        assertRefusal(
            request,
            "app.aave.com asked for a signature on a raw hash. Lumio cannot show what a hash stands for, so it did not pass it to Lensly.",
            note = null,
            code = PageProvider.UNSUPPORTED,
        )
    }

    @Test
    fun aNewContractAndAnUnreadableRequestNeverReachLensly() = runBlocking {
        assertRefusal(
            signRequest("""[{"data":"0x60"}]"""),
            "app.aave.com asked to create a new contract. Lensly does not sign that, so Lumio did not pass it to Lensly.",
            "Nothing was signed.",
            PageProvider.UNSUPPORTED,
        )
        assertRefusal(
            signRequest("[]"),
            "Lumio could not read what app.aave.com asked you to sign, so it did not pass it to Lensly.",
            "Nothing was signed.",
            PageProvider.UNSUPPORTED,
        )
    }

    @Test
    fun theApprovalReaderIsAskedFirstAndATransactionItCannotBuildIsRefusedOnScreen() = runBlocking {
        val transaction = """[{"to":"$to","value":"0x1"}]"""
        for (request in listOf(signRequest(transaction), SiteRequest.SendTransaction(origin, 1L, from, params(transaction)))) {
            val approval = SiteSignJob(origin, request = null, answer = { SiteAnswer.Rejected })
            assertSame(approval, requests.jobAfter(request) { approval })
            assertNotNull(requests.jobAfter(request) { null })

            val refusing = async(start = CoroutineStart.UNDISPATCHED) { runCatching { requests.jobAfter(request) { throw IllegalArgumentException("Too little.") } } }
            // A request that is not read as one to refuse fails at once, with nothing on screen.
            withTimeout(20_000) { while (requests.refused == null && !refusing.isCompleted) delay(10) }
            assertEquals("Too little.", requests.refused?.reason, "$request")

            requests.close()

            assertEquals(PageProvider.INTERNAL, (refusing.await().exceptionOrNull() as ProviderFailure).code)
        }
    }

    /** #4224: a permit whose token read fails is refused on screen, and the site is not told the endpoint's words. */
    @Test
    fun aPermitWhoseTokenCannotBeReadIsRefusedOnScreen() = runBlocking {
        val request = SiteRequest.TypedData(origin, 1L, from, JsonArray(listOf(JsonPrimitive(from), JsonPrimitive("{}"))))
        val refusing = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { requests.jobAfter(request) { throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "down") } }
        }
        withTimeout(20_000) { while (requests.refused == null && !refusing.isCompleted) delay(10) }
        assertEquals("Lumio could not read the token of this approval. down", requests.refused?.reason)
        requests.close()
        assertEquals(PageProvider.INTERNAL, (refusing.await().exceptionOrNull() as ProviderFailure).code)
    }

    @Test
    fun aBalanceThatIsTooSmallIsShown() = runBlocking {
        assertRefusal(signRequest("""[{"to":"$to","value":"${hex(BigInteger.TEN.pow(19))}"}]"""), "More than your available 1 ETH", "Nothing was signed.", PageProvider.INTERNAL)
    }

    @Test
    fun anEndpointThatFailsIsShownAndTheSiteIsNotToldItsWords() = runBlocking {
        unavailable += "eth_getTransactionCount"

        val refusing = async(start = CoroutineStart.UNDISPATCHED) { runCatching { requests.job(signRequest("""[{"to":"$to"}]""")) } }
        withTimeout(20_000) { while (requests.refused == null) delay(10) }

        assertTrue(requests.refused!!.reason.startsWith("Lumio did not build the transaction. "), requests.refused!!.reason)
        requests.close()
        assertEquals("Lumio did not build the transaction.", refusing.await().exceptionOrNull()?.message)
    }

    private suspend fun assertRefusal(request: SiteRequest.Signing, reason: String, note: String?, code: Int) = kotlinx.coroutines.coroutineScope {
        val refusing = async(start = CoroutineStart.UNDISPATCHED) { runCatching { requests.job(request) } }
        withTimeout(20_000) { while (requests.refused == null) delay(10) }
        assertEquals(listOf("app.aave.com", reason, note), listOf(requests.refused!!.host, requests.refused!!.reason, requests.refused!!.note))

        requests.close()

        assertEquals(code, (refusing.await().exceptionOrNull() as ProviderFailure).code)
        assertNull(requests.refused)
    }

    @Test
    fun oneRequestIsReadAtATimeAndAnotherDocumentDropsIt() = runBlocking {
        val handler = SheetRequestHandler(SiteSignFlow { false }) { awaitCancellation() }
        val request = signRequest("[{}]")
        val first = async(start = CoroutineStart.UNDISPATCHED) { handler.handle(request) }

        listOf(request, SiteRequest.Connect(origin, 1L)).forEach {
            assertEquals(PageProvider.PENDING, assertFailsWith<ProviderFailure> { handler.handle(it) }.code)
        }
        handler.drop()

        assertEquals(SiteAnswer.Rejected, withTimeout(5_000) { first.await() })
        // The guard is free again.
        val next = async(start = CoroutineStart.UNDISPATCHED) { handler.handle(request) }
        handler.drop()
        assertEquals(SiteAnswer.Rejected, withTimeout(5_000) { next.await() })
    }

    // As the browser hosts it.

    private val visit = BrowserVisit("https://app.aave.com/") { it == "app.aave.com" }
    private val sent = mutableListOf<String>()
    private var overlays by mutableStateOf(true)
    private lateinit var site: SiteSession

    private fun browse() {
        val connections = ConnectionStore(LumioVault(session, database).cache)
        runBlocking { connections.connect("w1", origin, from) }
        show {
            val scope = rememberCoroutineScope()
            if (!this::site.isInitialized) {
                site = SiteSession(
                    connections = connections,
                    readWallet = { SiteWallet("w1", listOf(SiteAccount("Demo 0", from))) },
                    pageUrl = { "https://app.aave.com/" },
                    reads = SiteReads { _, _, _ -> JsonPrimitive("0x0") },
                    scope = scope,
                    blockhashValid = { false },
                    signingJob = requests::job,
                )
            }
            BrowserScreen(
                visit = visit,
                network = "Ethereum",
                networkIcon = AssetIconSpec.Chain(null),
                onClose = {},
                onLock = {},
                onOpenLink = {},
                account = "Demo 0",
                sheet = {
                    if (overlays) SiteSignOverlay(site.signing, visit, onLock = {})
                    if (overlays) SiteRefusal(requests, site, visit)
                },
            ) { Box(it) }
        }
    }

    private fun send(method: String, params: String) = compose.runOnIdle {
        site.receive(PageMessage("""{"id":"1","method":"$method","params":$params}""", origin.value, true), PageChannel { sent.add(it) })
    }

    @Test
    fun aRefusedRequestOfThePageShowsItsSheetUntilBack() {
        browse()
        send("eth_sign", """["$from","0x${"11".repeat(32)}"]""")
        await { shows("Request Refused") }
        assertShows("From app.aave.com")

        compose.onNodeWithText("Back to app.aave.com".breakableHost()).performClick()

        await { sent.any { "4200" in it } && !shows("Request Refused") }
    }

    /** Shows the refusal of a raw hash, and checks that [leave] drops it: the site is answered as for a rejected request. */
    private fun assertDropsTheRefusal(leave: () -> Unit) {
        browse()
        send("eth_sign", """["$from","0x${"11".repeat(32)}"]""")
        await { shows("Request Refused") }

        compose.runOnIdle {
            leave()
            Snapshot.sendApplyNotifications()
        }

        await { sent.any { "4001" in it } && requests.refused == null }
    }

    @Test
    fun anotherDocumentDropsTheRefusal() = assertDropsTheRefusal { site.documentLeft() }

    @Test
    fun openingAHeldLinkDropsTheRefusal() = assertDropsTheRefusal {
        visit.link("https://other.example/")
        visit.open()
    }

    @Test
    fun anotherSiteInTheViewDropsTheRefusal() = assertDropsTheRefusal { visit.committed("https://other.example/") }

    @Test
    fun leavingTheScreenDropsTheRefusal() = assertDropsTheRefusal { overlays = false }

    @Test
    fun aKeyGrantOfThePageShowsTheRefusalAndRejects() {
        browse()
        send("eth_sendTransaction", """[{"from":"$from","to":"$to","data":"$delegate"}]""")
        await { shows("Trading Key Refused") }
        assertHides("Show to Lensly")
        compose.runOnIdle { assertEquals(emptyList<String>(), site.signing.open?.parts) }

        compose.onNodeWithText("Back to the Site").performClick()

        await { sent.any { "4001" in it } && !shows("Trading Key Refused") }
    }

    @Test
    fun aTransactionOfThePageOpensItsSheetAndRefuseRejectsIt() {
        browse()
        send("eth_sendTransaction", """[{"from":"$from","to":"$to","value":"0x1"}]""")
        await { shows("Sign a Request from app.aave.com?") }

        compose.onNodeWithText("Refuse").performClick()

        await { sent.any { "4001" in it } && !shows("Sign a Request") }
    }
}
