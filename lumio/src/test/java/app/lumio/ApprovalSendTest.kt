package app.lumio

import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.evm.signer.EthSignRequest
import app.lensly.app.export.PairingCodec
import app.lensly.app.testVaultGate
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.navigation.GateOutcome
import app.lumio.data.db.LumioDatabase
import app.lumio.evm.EvmSentNonces
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.evm.rpcInUse
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.SiteSend
import app.lumio.market.sign.SiteSignFlow
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.tokens.Erc20
import app.lumio.tokens.Reply
import app.lumio.ui.market.SheetRequestHandler
import app.lumio.ui.market.SolanaSiteSigning
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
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
import org.robolectric.annotation.Config
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

/**
 * A token approval of a site (#3982), from its request through [approvalJobs] and Lensly's reply: Lumio broadcasts the one the site asked it
 * to send and answers with its hash, and only signs the one the site asked it to sign.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class ApprovalSendTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()

    /** The signed bytes of every broadcast the endpoint read. */
    private val broadcasts = CopyOnWriteArrayList<String>()
    private val signerSeed = Mnemonic.toSeed(EvmFixtures.artMnemonic)
    private val from = PairFixtures.address(signerSeed, 0)
    private val key = ECKeyPair.create(EvmFixtures.artKey)
    private val usdc = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
    private val data = Erc20.approve("0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2", BigInteger.TEN)
    private val app = ApplicationProvider.getApplicationContext<LumioApp>()
    private val database by lazy { LumioDatabase.open(app, File(tmp.root, "lumio.db")) }
    private lateinit var vault: LumioVault

    @Before
    fun open() {
        server.dispatcher = rpc()
        server.start()
        val gate = testVaultGate(Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF), attach = { LumioVault(it, database) })
        runBlocking { assertEquals(GateOutcome.Opened, createFirstVault(gate, OPENER.toCharArray())) }
        vault = gate.sessionAttachment() as LumioVault
        val account = PairFixtures.ethereumAccount(0, "Art 0", seed = signerSeed)
        PairedWallets.save(vault.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(PairFixtures.payloadOf(listOf(account)), null))), nowMs = 100L)
        EvmSettingsStore.write(vault.session, EvmSettings(addressCount = 1, enabled = setOf(1L), rpc = mapOf(1L to rpcInUse(server.url("/").toString()))))
    }

    @After
    fun close() {
        server.close()
        database.close()
    }

    @Test
    fun anApprovalTheSiteAsksLumioToSendIsBroadcastAndAnsweredWithItsHash() = runBlocking<Unit> {
        val answer = signed(this) { SiteRequest.SendTransaction(ORIGIN, 1L, from, it) }

        val raw = broadcasts.single()
        assertTrue(raw.contains(data.removePrefix("0x")), raw)
        assertEquals(Numeric.toHexString(Hash.sha3(Numeric.hexStringToByteArray(raw))), answer)
        assertEquals(1, vault.attempts.attemptsOf(from).size)
        assertEquals(true, EvmSentNonces.holds(vault.session, 1L, from, 7L))
    }

    @Test
    fun anApprovalTheSiteAsksLumioToSignIsNotBroadcast() = runBlocking<Unit> {
        val answer = signed(this) { SiteRequest.SignTransaction(ORIGIN, 1L, from, it) }

        assertTrue(answer.startsWith("0x02") && answer.contains(data.removePrefix("0x")), answer)
        assertEquals(emptyList(), broadcasts.toList())
    }

    @Test
    fun aSendRecordThatCannotBeKeptStillGivesTheApprovalItsUnreadableNonceWarning() = runBlocking<Unit> {
        // A send the network has used up: reading the approval drops it from the record, which writes the record.
        val wallet = PairedWallets.list(vault.session).single()
        EvmSentNonces.add(vault.session, wallet.id, 1L, from, 3L)
        val records = File(tmp.root, "lumio-vault").walkTopDown().filter { it.isDirectory }.toList()
        records.forEach { it.setWritable(false) }
        try {
            val request = SiteRequest.SendTransaction(ORIGIN, 1L, from, Json.parseToJsonElement("""[{"from":"$from","to":"$usdc","data":"$data"}]""").jsonArray)

            val job = checkNotNull(approvalJobs(app, vault, NetworkSelection())(request)) { "No approval for the send." }

            assertTrue(job.send != null)
        } finally {
            records.forEach { it.setWritable(true) }
        }
    }

    /** The site's answer to the approval request [of] makes, once Lensly's signature of it is read back. */
    private suspend fun signed(scope: CoroutineScope, of: (kotlinx.serialization.json.JsonArray) -> SiteRequest.Signing): String {
        val approvals = approvalJobs(app, vault, NetworkSelection())
        val flow = SiteSignFlow { false }
        val solana = SolanaSiteSigning(flow, scope, wallet = { null }) { error("Nothing is sent.") }
        val handler = SheetRequestHandler(flow, SiteSend(scope), solana) { (it as? SiteRequest.Signing)?.let { signing -> approvals(signing) } }
        val request = of(Json.parseToJsonElement("""[{"from":"$from","to":"$usdc","data":"$data"}]""").jsonArray)
        val answer = scope.async { handler.handle(request) }
        withTimeout(30_000) { while (flow.open == null && !answer.isCompleted) delay(10) }
        val open = checkNotNull(flow.open) { "No request opened: ${answer.await()}" }
        val scanner = UrScanner()
        for (frame in open.parts) if (scanner.result() == null) scanner.receive(frame)
        val payload = (EthSignRequest.decode(scanner.result()!!) as EthSignRequest.Result.Ok).request.signData
        flow.show()
        flow.scan()
        val signature = Sign.signMessage(payload, key)
        val reply = UrScanner()
        reply.receive(EthSignatureEncoder.encode(open.requestId, signature.r + signature.s + byteArrayOf((signature.v[0] - 27).toByte())).first())
        flow.reply(reply.result()!!)
        val given = withTimeout(30_000) { answer.await() } as SiteAnswer.Signed
        return (given.result as JsonPrimitive).content
    }

    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            val result = when (val method = Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1)) {
                "eth_call" -> "\"0x${if (Erc20.DECIMALS in body) Reply.uint(6) else Reply.text("USDC")}\""
                "eth_getBalance" -> "\"0xde0b6b3a7640000\""
                "eth_feeHistory" -> "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
                "eth_maxPriorityFeePerGas" -> "\"0x3b9aca00\""
                "eth_estimateGas" -> "\"0x186a0\""
                "eth_chainId" -> "\"0x1\""
                "eth_getTransactionCount" -> "\"0x7\""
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
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
        val ORIGIN = SiteOrigin.of("https://app.aave.com")!!
    }
}
