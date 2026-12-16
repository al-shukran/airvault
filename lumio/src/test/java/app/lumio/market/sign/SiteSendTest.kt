package app.lumio.market.sign

import app.airvault.chains.evm.signer.EthSignRequest
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.db.LumioDatabase
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSentNonces
import app.lumio.evm.EvmSettings
import app.lumio.evm.rpcInUse
import app.lumio.evm.testReads
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.transaction.lenslyRegistry
import app.lumio.send.SubmitState
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.SheetRequestHandler
import app.lumio.ui.market.SolanaSiteSigning
import app.lumio.ui.market.SiteSigner
import app.lumio.ui.market.SiteTransactionRequests
import com.sparrowwallet.hummingbird.URDecoder
import java.io.File
import java.math.BigInteger
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

/**
 * A site's signed transaction (#3872), from its request through Lensly's reply to the network and the site's answer: what is sent, what is said
 * and what the site is told when the network accepts it, does not take it, or gives no clear answer.
 */
@RunWith(RobolectricTestRunner::class)
class SiteSendTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private enum class Network { ACCEPTS, REFUSES, SILENT }

    private val server = MockWebServer()

    /** What the endpoint does with the next broadcasts. */
    @Volatile
    private var network = Network.ACCEPTS

    /** When set, the endpoint answers a broadcast only once this is counted down. */
    @Volatile
    private var held: CountDownLatch? = null

    /** The signed bytes of every broadcast the endpoint read. */
    private val broadcasts = CopyOnWriteArrayList<String>()

    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val origin = SiteOrigin.of("https://app.aave.com")!!
    private val key = ECKeyPair.create(BigInteger.valueOf(12345))
    private val from = Keys.toChecksumAddress(Keys.getAddress(key))
    private val to = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
    private val usdc = Keys.toChecksumAddress("0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48")

    private lateinit var database: LumioDatabase
    private lateinit var session: VaultSession
    private lateinit var attempts: TxAttemptStore
    private lateinit var requests: SiteTransactionRequests

    @Before
    fun open() {
        val answers = mapOf(
            "eth_getBalance" to "\"0xde0b6b3a7640000\"",
            "eth_feeHistory" to "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}",
            "eth_maxPriorityFeePerGas" to "\"0x3b9aca00\"",
            "eth_estimateGas" to "\"0x186a0\"",
            "eth_chainId" to "\"0x1\"",
            "eth_getTransactionCount" to "\"0x7\"",
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                val method = Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                if (method != "eth_sendRawTransaction") return result(answers[method] ?: return MockResponse.Builder().code(400).build())
                val raw = Regex("\"params\":\\[\"(0x[0-9a-f]+)\"").find(body)!!.groupValues[1]
                broadcasts += raw
                held?.await(10, TimeUnit.SECONDS)
                return when (network) {
                    Network.ACCEPTS -> result("\"${hashOf(raw)}\"")
                    Network.REFUSES -> MockResponse.Builder()
                        .body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"insufficient funds for gas * price + value"}}""")
                        .build()
                    Network.SILENT -> MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
                }
            }
        }
        server.start()
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "tx.db"))
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        attempts = TxAttemptStore(database.attempts(), TxKeys.from(session))
        val registry = lenslyRegistry(RuntimeEnvironment.getApplication().assets)
        requests = SiteTransactionRequests(
            session = session,
            reads = testReads(EvmSettings(rpc = mapOf(1L to rpcInUse(server.url("/").toString())))),
            attempts = attempts,
            chainOf = { ethereum.takeIf { chain -> chain.chainId == it } },
            signerOf = { SiteSigner("Demo 0", 3, 9L, "wallet").takeIf { _ -> it == from } },
            registry = { registry },
            tokenIconOf = { _, _, symbol -> AssetIconSpec.Letter(symbol.take(1)) },
        )
    }

    @After
    fun close() {
        server.close()
        database.close()
    }

    private fun result(json: String) = MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$json}""").build()

    private fun hashOf(raw: String) = Numeric.toHexString(Hash.sha3(Numeric.hexStringToByteArray(raw)))

    /** One visit of the browser: the hand-off, the sends and the handler of the site's requests. */
    private inner class Visit(scope: CoroutineScope) {
        val flow = SiteSignFlow { false }
        val sends = SiteSend(scope)
        val solana = SolanaSiteSigning(flow, scope, wallet = { null }) { error("Nothing is sent.") }
        val handler = SheetRequestHandler(flow, sends, solana) { (it as? SiteRequest.Signing)?.let { signing -> requests.job(signing) } }
    }

    private fun request(method: String, transaction: String = """{"to":"$to","value":"0x1"}"""): SiteRequest.Signing {
        val params = Json.parseToJsonElement("[$transaction]").jsonArray
        return if (method == "eth_sendTransaction") {
            SiteRequest.SendTransaction(origin, 1L, from, params)
        } else {
            SiteRequest.SignTransaction(origin, 1L, from, params)
        }
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(30_000) { while (!condition()) delay(10) }

    /** Shows the open request to Lensly and reads Lensly's signature of it back. */
    private suspend fun Visit.sign() {
        until { flow.open != null }
        val open = flow.open!!
        val scanner = UrScanner()
        for (frame in open.parts) if (scanner.result() == null) scanner.receive(frame)
        val payload = (EthSignRequest.decode(scanner.result()!!) as EthSignRequest.Result.Ok).request.signData
        val signature = Sign.signMessage(Hash.sha3(payload), key, false)
        val bytes = signature.r + signature.s + byteArrayOf((signature.v[0] - 27).toByte())
        flow.show()
        flow.scan()
        flow.reply(URDecoder.decode(EthSignatureEncoder.encode(open.requestId, bytes).first()))
    }

    /** The site's answer to [request] once Lensly signed it, or why it got none. */
    private suspend fun CoroutineScope.asked(visit: Visit, request: SiteRequest.Signing): Deferred<Result<SiteAnswer>> {
        val answer = async { runCatching { visit.handler.handle(request) } }
        visit.sign()
        return answer
    }

    private fun Visit.failed() = sends.sending?.machine?.state?.value as? SubmitState.Failed

    private fun hashIn(answer: Result<SiteAnswer>) = ((answer.getOrThrow() as SiteAnswer.Signed).result as JsonPrimitive).content

    private fun messageOf(answer: Result<SiteAnswer>) = (answer.exceptionOrNull() as ProviderFailure).message

    @Test
    fun anAcceptedSendIsSaidAsSentAndAnswersTheSiteWithTheHash() = runBlocking<Unit> {
        val visit = Visit(this)

        val answer = asked(visit, request("eth_sendTransaction")).await()

        assertEquals(hashOf(broadcasts.single()), hashIn(answer))
        assertEquals("app.aave.com" to "Ethereum", visit.sends.sent!!.let { it.host to it.network })
        assertNull(visit.sends.sending)
        // The line says what became of the send, not that the site has a signature.
        assertNull(visit.flow.signedFor)
        val stored = attempts.attemptsOf(from).single()
        assertEquals(listOf<Any?>(hashIn(answer), BigInteger.ONE, "ETH", to), listOf(stored.txid, stored.amount, stored.asset?.symbol, stored.recipient))
        assertEquals(Numeric.cleanHexPrefix(broadcasts.single()), stored.raw)
        assertEquals(true, EvmSentNonces.holds(session, 1L, from, 7L))
    }

    @Test
    fun aRefusedSendSaysTheNetworkDidNotTakeItAndRecordsNothing() = runBlocking<Unit> {
        network = Network.REFUSES
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))

        until { visit.failed() != null }

        assertFalse(answer.isCompleted)
        val failed = visit.failed()!!
        assertFalse(failed.unknown)
        assertTrue(failed.retryable)
        assertEquals(JsonRpc.INSUFFICIENT_FUNDS_MESSAGE, failed.message)
        assertNull(visit.sends.sent)
        assertEquals(emptyList(), attempts.attemptsOf(from))
        assertEquals(false, EvmSentNonces.holds(session, 1L, from, 7L))
        visit.sends.leave()
        assertNull(visit.sends.sending)
        assertEquals("Ethereum did not take the transaction.", messageOf(answer.await()))
    }

    @Test
    fun aRefusedSendThatTryAgainGetsAcceptedAnswersTheSiteWithTheHash() = runBlocking<Unit> {
        network = Network.REFUSES
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))
        until { visit.failed() != null }
        assertFalse(answer.isCompleted)

        network = Network.ACCEPTS
        visit.sends.tryAgain()

        assertEquals(hashOf(broadcasts.first()), hashIn(answer.await()))
        assertEquals(1, broadcasts.toSet().size)
    }

    @Test
    fun leavingBeforeTryAgainRunsSendsNothing() = runBlocking<Unit> {
        network = Network.REFUSES
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))
        until { visit.failed() != null }
        val machine = visit.sends.sending!!.machine

        network = Network.ACCEPTS
        visit.sends.tryAgain()
        visit.sends.leave()
        yield()

        assertTrue(machine.state.value is SubmitState.Failed)
        assertEquals("Ethereum did not take the transaction.", messageOf(answer.await()))
    }

    /** The page of the failed send can still take a tap as the retry starts: the bytes are on their way, so the send is not given up. */
    @Test
    fun leavingWhileARetryIsOnItsWayDoesNotAnswerTheSite() = runBlocking<Unit> {
        network = Network.REFUSES
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))
        until { visit.failed() != null }

        val gate = CountDownLatch(1)
        held = gate
        network = Network.ACCEPTS
        visit.sends.tryAgain()
        until { broadcasts.size == 2 }
        visit.sends.leave()

        assertNotNull(visit.sends.sending)
        assertFalse(answer.isCompleted)
        gate.countDown()
        assertEquals(hashOf(broadcasts.first()), hashIn(answer.await()))
    }

    @Test
    fun noAnswerNeverSaysTheSendFailedAndTheSiteIsAnsweredOnlyOnLeaving() = runBlocking<Unit> {
        network = Network.SILENT
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))

        until { visit.failed() != null }

        assertTrue(visit.failed()!!.unknown)
        assertEquals("", visit.failed()!!.message)
        assertNull(visit.sends.sent)
        assertFalse(answer.isCompleted)
        assertEquals(1, attempts.attemptsOf(from).size)
        assertEquals(true, EvmSentNonces.holds(session, 1L, from, 7L))
        visit.sends.leave()
        assertEquals("Lumio could not confirm that the transaction was sent. It may have reached Ethereum.", messageOf(answer.await()))
    }

    @Test
    fun closingTheSendingPageAnswersTheSiteNotConfirmedAndTheSendGoesOn() = runBlocking<Unit> {
        val gate = CountDownLatch(1)
        held = gate
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))
        until { broadcasts.size == 1 && visit.sends.sending != null }

        visit.sends.close()

        assertNull(visit.sends.sending)
        assertEquals("Lumio could not confirm that the transaction was sent. It may have reached Ethereum.", messageOf(answer.await()))
        gate.countDown()
        until { visit.sends.sent != null }
        assertEquals(1, broadcasts.size)
    }

    @Test
    fun closingTheSendingPageOfAFailedSendAnswersAsLeavingDoes() = runBlocking<Unit> {
        network = Network.REFUSES
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))
        until { visit.failed() != null }

        visit.sends.close()

        assertNull(visit.sends.sending)
        assertEquals("Ethereum did not take the transaction.", messageOf(answer.await()))
    }

    @Test
    fun aSecondSendWaitsWhileTheBytesOfAClosedSendAreOnTheirWay() = runBlocking<Unit> {
        val gate = CountDownLatch(1)
        held = gate
        val visit = Visit(this)
        val first = asked(visit, request("eth_sendTransaction"))
        until { broadcasts.size == 1 && visit.sends.sending != null }
        visit.sends.close()
        assertEquals(true, visit.sends.busy)

        val second = runCatching { visit.handler.handle(request("eth_sendTransaction")) }

        assertEquals(PageProvider.alreadyOpen().message, messageOf(second))
        // Whoever calls the send itself is turned away too, and cannot overwrite the line of the first.
        val direct = runCatching { visit.sends.send("evil.example", SiteBroadcast("Ethereum") { error("Nothing is sent.") }) }
        assertEquals(PageProvider.alreadyOpen().message, messageOf(direct))
        assertEquals(1, broadcasts.size)
        gate.countDown()
        until { visit.sends.sent != null }
        assertEquals("app.aave.com", visit.sends.sent!!.host)
        assertEquals(false, visit.sends.busy)
        first.await()
    }

    @Test
    fun closeDoesNothingWhenNoSendIsOpen() = runBlocking<Unit> {
        Visit(this).sends.close()
    }

    @Test
    fun tryAgainSendsTheSameBytesWithNoNewSignature() = runBlocking<Unit> {
        network = Network.SILENT
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))
        until { visit.failed() != null }

        network = Network.ACCEPTS
        visit.sends.tryAgain()

        assertEquals(hashOf(broadcasts.first()), hashIn(answer.await()))
        assertEquals(2, broadcasts.size)
        assertEquals(1, broadcasts.toSet().size)
        assertNull(visit.flow.open)
        assertNull(visit.sends.sending)
        assertNotNull(visit.sends.sent)
        assertEquals(1, attempts.attemptsOf(from).size)
    }

    @Test
    fun aRefusalAfterNoAnswerStillSaysTheSendIsNotConfirmed() = runBlocking<Unit> {
        network = Network.SILENT
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))
        until { visit.failed() != null }
        val first = visit.failed()

        network = Network.REFUSES
        visit.sends.tryAgain()
        until { visit.failed().let { it != null && it !== first } }

        assertTrue(visit.failed()!!.unknown)
        assertFalse(answer.isCompleted)
        visit.sends.leave()
        assertTrue(messageOf(answer.await()).startsWith("Lumio could not confirm"))
    }

    @Test
    fun aSignOnlyRequestIsNeverBroadcast() = runBlocking<Unit> {
        val visit = Visit(this)

        val answer = asked(visit, request("eth_signTransaction")).await()

        assertTrue(hashIn(answer).startsWith("0x02"))
        assertEquals(emptyList(), broadcasts.toList())
        assertNull(visit.sends.sending)
        assertNull(visit.sends.sent)
        assertEquals("app.aave.com", visit.flow.signedFor)
        assertEquals(emptyList(), attempts.attemptsOf(from))
    }

    @Test
    fun noOtherRequestIsTakenWhileASendIsOpen() = runBlocking<Unit> {
        network = Network.SILENT
        val visit = Visit(this)
        val answer = asked(visit, request("eth_sendTransaction"))
        until { visit.failed() != null }

        val solana = SiteRequest.SignSolanaTransaction(origin, "account", ByteArray(1), send = true)
        listOf(request("eth_signTransaction"), solana, SiteRequest.Connect(origin, 1L), SiteRequest.UnknownNetwork(origin, 5L)).forEach {
            val refused = runCatching { withTimeout(5_000) { visit.handler.handle(it) } }.exceptionOrNull()
            assertTrue(refused is ProviderFailure, "$it: $refused")
            assertEquals(PageProvider.PENDING, refused.code, "$it")
        }

        visit.sends.leave()
        answer.await()
    }

    @Test
    fun theNonceIsRecordedWhenTheAttemptStoreFails() = runBlocking<Unit> {
        database.openHelper.writableDatabase.execSQL("DROP TABLE tx_attempt")

        asked(Visit(this), request("eth_sendTransaction")).await().getOrThrow()

        // A later send with this nonce warns, though the history lacks the attempt.
        assertEquals(true, EvmSentNonces.holds(session, 1L, from, 7L))
    }

    @Test
    fun aContractCallIsStoredWithoutAnAmountOrRecipient() = runBlocking<Unit> {
        val visit = Visit(this)
        val data = "0xa9059cbb" + to.substring(2).lowercase().padStart(64, '0') + "1".padStart(64, '0')

        asked(visit, request("eth_sendTransaction", """{"to":"$usdc","data":"$data"}""")).await()

        val stored = attempts.attemptsOf(from).single()
        assertEquals(listOf<Any?>(null, null, null), listOf(stored.amount, stored.asset, stored.recipient))
    }
}
