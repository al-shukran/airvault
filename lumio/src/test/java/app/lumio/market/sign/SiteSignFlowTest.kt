package app.lumio.market.sign

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.wallet.EvmWallet
import kotlinx.serialization.json.JsonArray
import app.lumio.market.provider.SiteRequest
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.SolSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.core.solana.SolanaAccount
import app.lumio.CborRobolectricRunner
import app.lumio.LumioVault
import app.lumio.data.db.LumioDatabase
import app.lumio.market.ConnectionStore
import app.lumio.market.provider.EvmProvider
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteReads
import app.lumio.market.provider.SiteWallet
import app.lumio.ui.market.SheetRequestHandler
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.Sign
import org.web3j.crypto.TransactionEncoder
import org.web3j.utils.Numeric

/** The hand-off of a site's request: what reaches the site, and what never does. */
@RunWith(CborRobolectricRunner::class)
class SiteSignFlowTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val seed = ByteArray(64) { it.toByte() }
    private val solanaKey = privateKey(0)
    private val publicKey = Ed25519Signer.publicKeyOf(solanaKey)
    private val evmKey = ECKeyPair.create(BigInteger.valueOf(7_654_321L))
    private val evmAddress = Keys.toChecksumAddress(Keys.getAddress(evmKey))
    private val transaction = TransactionEncoder.encode(
        RawTransaction.createEtherTransaction(
            1L,
            BigInteger.ONE,
            BigInteger.valueOf(21_000L),
            "0x70997970C51812dc3A010C7d01b50e0d17dc79C8",
            BigInteger.TEN,
            BigInteger.ONE,
            BigInteger.valueOf(100L),
        ),
    )
    private val origin = SiteOrigin.of("https://app.aave.com")!!

    /** A plain message with a recent blockhash, which runs out, and a send from a durable nonce, which does not. */
    private val message = timingMessage(publicKey, NORMAL_TRANSACTION_BYTES)
    private val nonceMessage = SolanaNonce.cancelMessage(publicKey, ByteArray(32) { 9 })

    private val answered = mutableListOf<ByteArray>()
    private var valid: suspend (ByteArray) -> Boolean = { true }
    private val flow = SiteSignFlow { valid(it) }

    private lateinit var database: LumioDatabase
    private lateinit var connections: ConnectionStore

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "sign.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        connections = ConnectionStore(LumioVault(session, database).cache)
    }

    @After
    fun close() = database.close()

    private fun privateKey(index: Int): ByteArray = SolanaAccount.node(seed, index).use { it.privateKey() }

    private fun job(request: LenslyRequest, sheet: Boolean = true) = SiteSignJob(
        origin = origin,
        request = request,
        answer = {
            answered += it
            SiteAnswer.Signed(JsonNull)
        },
        sheet = if (sheet) { { _, _ -> } } else null,
    )

    private fun solana(bytes: ByteArray = message) = LenslyRequest.Solana(0, publicKey, 1L, bytes, origin.shown)

    private fun ethereum() = LenslyRequest.Ethereum(evmAddress, 0, 1L, 1L, transaction, origin.shown)

    private fun scanned(frame: String): UR {
        val scanner = UrScanner()
        assertTrue(scanner.receive(frame))
        return assertNotNull(scanner.result())
    }

    private fun solanaReply(id: ByteArray, signature: ByteArray) = scanned(SolSignatureEncoder.encode(id, signature).first())

    private fun solanaSignature(bytes: ByteArray = message, key: ByteArray = solanaKey) = Ed25519Signer.sign(key, bytes)

    private fun evmReply(id: ByteArray, bytes: ByteArray = transaction, key: ECKeyPair = evmKey): UR {
        val data = Sign.signMessage(bytes, key)
        return scanned(EthSignatureEncoder.encode(id, data.r + data.s + byteArrayOf((data.v[0] - 27).toByte())).first())
    }

    /** [ur] with an extra map key that no Lensly today writes. */
    private fun withUnknownKey(ur: UR, key: Long = 1000L): UR {
        val dict = assertIs<Cbor.Dict>(Cbor.decode(ur.cborBytes))
        return UR(ur.type, Cbor.encode(Cbor.Dict(dict.entries + (Cbor.Uint(key) to Cbor.Uint(0)))))
    }

    /** Opens [job] and walks to the scan, as the two buttons do. */
    private fun CoroutineScope.scanning(job: SiteSignJob): Deferred<Result<SiteAnswer>> {
        val answer = async(start = CoroutineStart.UNDISPATCHED) { runCatching { flow.handOff(job) } }
        flow.show()
        flow.scan()
        assertEquals(SignPage.SCAN, flow.page)
        return answer
    }

    @Test
    fun aSolanaReplyForThisRequestAccountAndBytesReachesTheSite() = runBlocking {
        val answer = scanning(job(solana()))
        val signature = solanaSignature()

        flow.reply(solanaReply(flow.open!!.requestId, signature))

        assertEquals(SiteAnswer.Signed(JsonNull), answer.await().getOrThrow())
        assertContentEquals(signature, answered.single())
        assertEquals("app.aave.com", flow.signedFor)
        assertNull(flow.open)
    }

    @Test
    fun aSolanaReplyOfAnotherRequestAccountOrBytesNeverReachesTheSite() = runBlocking {
        val answer = scanning(job(solana()))
        val id = flow.open!!.requestId
        val replies = listOf(
            "different request" to solanaReply(ByteArray(16) { 1 }, solanaSignature()),
            "does not match the account" to solanaReply(id, solanaSignature(key = privateKey(1))),
            "does not match the account" to solanaReply(id, solanaSignature(bytes = message + byteArrayOf(0))),
            "does not match the account" to solanaReply(id, ByteArray(64) { 5 }),
            "not a signature from Lensly" to evmReply(id),
        )
        for ((words, reply) in replies) {
            flow.reply(reply)

            assertTrue(words in flow.notice.orEmpty(), "${flow.notice}")
            assertEquals(SignPage.SCAN, flow.page)
            assertTrue(answer.isActive)
        }
        assertTrue(answered.isEmpty())
        assertNull(flow.signedFor)
        flow.cancel()
        assertEquals(SiteAnswer.Rejected, answer.await().getOrThrow())
    }

    @Test
    fun anEthereumReplyMustAnswerThisRequestFromTheConnectedAccount() = runBlocking {
        val answer = scanning(job(ethereum()))
        val id = flow.open!!.requestId
        val replies = listOf(
            "different request" to evmReply(ByteArray(16) { 1 }),
            "does not match the account" to evmReply(id, key = ECKeyPair.create(BigInteger.valueOf(99L))),
            "does not match the account" to evmReply(id, bytes = transaction + byteArrayOf(0)),
            "does not match the account" to scanned(EthSignatureEncoder.encode(id, ByteArray(65) { 0 }).first()),
        )
        for ((words, reply) in replies) {
            flow.reply(reply)

            assertTrue(words in flow.notice.orEmpty(), "${flow.notice}")
            assertTrue(answer.isActive)
        }
        assertTrue(answered.isEmpty())

        flow.reply(evmReply(id))

        assertEquals(SiteAnswer.Signed(JsonNull), answer.await().getOrThrow())
        assertEquals(65, answered.single().size)
    }

    @Test
    fun aReplyAfterTheTimeLimitGivesTheSiteAnErrorAndShowsTheExpiredPage() = runBlocking {
        valid = { false }
        val answer = scanning(job(solana()))

        flow.reply(solanaReply(flow.open!!.requestId, solanaSignature()))

        val failure = answer.await().exceptionOrNull() as ProviderFailure
        assertEquals(PageProvider.INTERNAL, failure.code)
        assertEquals("app.aave.com", flow.expiredFor)
        assertNull(flow.open)
        assertNull(flow.signedFor)
        assertTrue(answered.isEmpty())
    }

    @Test
    fun aReplyWhoseTimeLimitCannotBeCheckedIsScannedAgain() = runBlocking {
        valid = { error("offline") }
        val answer = scanning(job(solana()))
        val reply = solanaReply(flow.open!!.requestId, solanaSignature())

        flow.reply(reply)

        assertEquals("Lumio could not check the time limit. Scan the reply again.", flow.notice)
        assertTrue(answer.isActive)
        assertTrue(answered.isEmpty())
        valid = { true }
        flow.reply(reply)
        assertEquals(SiteAnswer.Signed(JsonNull), answer.await().getOrThrow())
    }

    @Test
    fun aDurableNonceTransactionHasNoTimeLimitToCheck() = runBlocking {
        valid = { false }
        val answer = scanning(job(solana(nonceMessage)))

        flow.reply(solanaReply(flow.open!!.requestId, solanaSignature(nonceMessage)))

        assertEquals(SiteAnswer.Signed(JsonNull), answer.await().getOrThrow())
    }

    @Test
    fun cancelWhileTheTimeLimitIsCheckedDropsTheReply() = runBlocking {
        val gate = CompletableDeferred<Boolean>()
        valid = { gate.await() }
        val answer = scanning(job(solana()))
        val reply = solanaReply(flow.open!!.requestId, solanaSignature())
        val checking = launch(start = CoroutineStart.UNDISPATCHED) { flow.reply(reply) }

        flow.cancel()
        gate.complete(true)
        checking.join()

        assertEquals(SiteAnswer.Rejected, answer.await().getOrThrow())
        assertTrue(answered.isEmpty())
        assertNull(flow.signedFor)
    }

    @Test
    fun aTimeLimitCheckThatEndsAfterAnotherRequestOpenedLeavesThatOneAlone() = runBlocking {
        val gate = CompletableDeferred<Boolean>()
        valid = { gate.await() }
        val first = scanning(job(solana()))
        val reply = solanaReply(flow.open!!.requestId, solanaSignature())
        val checking = launch(start = CoroutineStart.UNDISPATCHED) { flow.reply(reply) }
        flow.cancel()
        first.await()
        val second = scanning(job(solana()))
        val open = flow.open

        gate.complete(false)
        checking.join()

        assertSame(open, flow.open)
        assertNull(flow.expiredFor)
        assertTrue(second.isActive)
        flow.cancel()
        second.await()
        Unit
    }

    @Test
    fun backWhileTheTimeLimitIsCheckedDropsTheReply() = runBlocking {
        val gate = CompletableDeferred<Boolean>()
        valid = { gate.await() }
        val answer = scanning(job(solana()))
        val reply = solanaReply(flow.open!!.requestId, solanaSignature())
        val checking = launch(start = CoroutineStart.UNDISPATCHED) { flow.reply(reply) }

        flow.back()
        gate.complete(true)
        checking.join()

        assertEquals(SignPage.SHOW, flow.page)
        assertTrue(answer.isActive)
        assertTrue(answered.isEmpty())
        flow.cancel()
        answer.await()
        Unit
    }

    /** What Lensly reads from an Ethereum request: the bytes, the chain and the key of the connected account. */
    @Test
    fun theEthereumRequestNamesTheBytesTheChainAndTheAccount() {
        val id = ByteArray(16) { 7 }
        val parts = LenslyRequest.Ethereum(evmAddress, 3, 0x89ABCDEFL, 1L, transaction, origin.shown).parts(id)

        val scanner = UrScanner()
        for (part in parts) if (scanner.result() == null) scanner.receive(part)
        val request = (EthSignRequest.decode(assertNotNull(scanner.result())) as EthSignRequest.Result.Ok).request

        assertContentEquals(id, request.requestId)
        assertContentEquals(transaction, request.signData)
        assertEquals(2, request.signData[0].toInt())
        assertEquals(DataType.TYPED_TRANSACTION, request.dataType)
        assertEquals(1L, request.chainId)
        assertEquals(EvmWallet.pathOf(3), request.derivationPath)
        assertEquals(0x89ABCDEF.toInt(), request.sourceFingerprint)
        assertContentEquals(Numeric.hexStringToByteArray(evmAddress), request.address)
        assertEquals(origin.shown, request.origin)
    }

    /** The view can leave a document after the read of its request ended and before the sheet of that request opens. */
    @Test
    fun aRequestWhoseDocumentIsLeftAsItsReadEndsOpensNoSheet() = runTest {
        val read = CompletableDeferred<SiteSignJob>()
        val handler = SheetRequestHandler(flow) { read.await() }
        val answer = async { handler.handle(SiteRequest.SignTransaction(origin, 1L, evmAddress, JsonArray(emptyList()))) }
        runCurrent()
        // The drop runs between the end of the read and the resumption of the code that waits for it.
        read.complete(job(ethereum()))
        launch { handler.drop() }
        runCurrent()

        assertNull(flow.open)
        assertEquals(SiteAnswer.Rejected, answer.await())
    }

    @Test
    fun aSecondRequestIsRefusedWhileOneIsOpen() = runBlocking {
        val answer = scanning(job(solana()))

        val failure = assertFailsWith<ProviderFailure> { flow.handOff(job(solana())) }

        assertEquals(PageProvider.PENDING, failure.code)
        flow.cancel()
        answer.await()
        Unit
    }

    /** One request is open at a time, over the sheets of the browser and the hand-off. */
    @Test
    fun noOtherRequestOpensWhileAHandOffOrASheetIsOpen() = runBlocking {
        val handler = SheetRequestHandler(flow) { job(solana()) }
        val signing = SiteRequest.SignTransaction(origin, 1L, evmAddress, JsonArray(emptyList()))
        val connect = SiteRequest.Connect(origin, 1L)

        val handedOff = async(start = CoroutineStart.UNDISPATCHED) { handler.handle(signing) }
        listOf(connect, SiteRequest.UnknownNetwork(origin, 5L), signing).forEach { second ->
            assertEquals(PageProvider.PENDING, assertFailsWith<ProviderFailure> { handler.handle(second) }.code)
        }
        flow.cancel()
        assertEquals(SiteAnswer.Rejected, handedOff.await())

        val connecting = async(start = CoroutineStart.UNDISPATCHED) { handler.handle(connect) }
        assertEquals(PageProvider.PENDING, assertFailsWith<ProviderFailure> { handler.handle(signing) }.code)
        assertNull(flow.open)
        handler.decline()
        assertEquals(SiteAnswer.Rejected, connecting.await())
    }

    @Test
    fun backGoesFromTheScanToTheCodeToTheSheetAndAnAnsweredSheetStaysClosed() = runBlocking {
        val answer = scanning(job(solana()))

        flow.back()
        assertEquals(SignPage.SHOW, flow.page)
        flow.back()
        assertEquals(SignPage.SHEET, flow.page)
        flow.back()

        assertNull(flow.open)
        flow.back()
        flow.show()
        assertNull(flow.open)
        assertEquals(SiteAnswer.Rejected, answer.await().getOrThrow())
    }

    @Test
    fun aRequestWithoutASheetStartsAtTheCodeAndBackCancelsIt() = runBlocking {
        val answer = async(start = CoroutineStart.UNDISPATCHED) { flow.handOff(job(solana(), sheet = false)) }
        assertEquals(SignPage.SHOW, flow.page)

        flow.back()

        assertEquals(SiteAnswer.Rejected, answer.await())
    }

    @Test
    fun cancelRequestAnswersTheSiteWithError4001() = droppedRequest { flow.cancel() }

    @Test
    fun theLockAnswersTheSiteWithError4001() = droppedRequest { it.cancel() }

    /** A signing request of a connected page, dropped by [drop], which is given the coroutine that serves the page, as the browser's scope holds it. */
    private fun droppedRequest(drop: (kotlinx.coroutines.Job) -> Unit) = runBlocking {
        connections.connect("w1", origin, evmAddress)
        val provider = EvmProvider(
            connections = connections,
            wallet = { SiteWallet("w1", listOf(SiteAccount("Demo 0", evmAddress))) },
            chainId = { 1L },
            pageUrl = { "https://app.aave.com/" },
            reads = SiteReads { _, _, _ -> JsonNull },
            handler = SheetRequestHandler(flow) { job(ethereum()) },
        )
        val sent = mutableListOf<String>()
        val serving = launch {
            provider.onMessage(PageMessage("""{"id":"1","method":"eth_signTransaction","params":[{}]}""", origin.value, true), PageChannel { sent += it })
        }
        while (flow.open == null) kotlinx.coroutines.delay(10)
        flow.show()

        drop(serving)
        serving.join()

        assertTrue("\"code\":4001" in sent.single(), sent.toString())
        assertNull(flow.open)
        assertTrue(answered.isEmpty())
    }

    @Test
    fun theTimingRequestsHaveTheirSizesAndLenslySignsThem() {
        for (size in listOf(NORMAL_TRANSACTION_BYTES, LARGEST_TRANSACTION_BYTES)) {
            val bytes = timingMessage(publicKey, size)
            val scanner = UrScanner()
            val frames = timingRequest(publicKey, 1L, size).parts(ByteArray(16))
            for (frame in frames) if (scanner.result() == null) scanner.receive(frame)
            val request = (SolSignRequest.decode(assertNotNull(scanner.result())) as SolSignRequest.Result.Ok).request

            assertEquals("Lumio", request.origin)
            assertEquals(size, 1 + 64 + bytes.size)
            assertContentEquals(bytes, request.signData)
            val checked = SolanaRequestCheck.check(request, listOf(publicKey))
            assertTrue(checked !is SolanaRequestCheck.Result.Refused, checked.toString())
        }
    }

    @Test
    fun bytesThatAreNoTransactionNeverReachLensly() {
        assertFailsWith<IllegalArgumentException> { solana(byteArrayOf(1, 2, 3)).parts(ByteArray(16)) }
    }

    /** A site request's reply with an unknown map key is refused unless the wallet's Lensly announced pairing feature 2. */
    @Test
    fun anUnknownMapKeyIsRefusedUnlessTheRequestAllowsIt() {
        val id = ByteArray(16) { 7 }

        val strictEth = ethereum()
        val announcedEth = LenslyRequest.Ethereum(evmAddress, 0, 1L, 1L, transaction, origin.shown, mayAddSignatureKeys = true)
        val ethReply = evmReply(id)
        val expectedEth = strictEth.signature(id, ethReply)
        val ethUnknown = withUnknownKey(ethReply)
        assertEquals(
            "This code is not a signature from Lensly.",
            assertFailsWith<IllegalArgumentException> { strictEth.signature(id, ethUnknown) }.message,
        )
        assertContentEquals(expectedEth, announcedEth.signature(id, ethUnknown))

        val strictSol = solana()
        val announcedSol = LenslyRequest.Solana(0, publicKey, 1L, message, origin.shown, mayAddSignatureKeys = true)
        val solReply = solanaReply(id, solanaSignature())
        val expectedSol = strictSol.signature(id, solReply)
        val solUnknown = withUnknownKey(solReply)
        assertEquals(
            "This code is not a signature from Lensly.",
            assertFailsWith<IllegalArgumentException> { strictSol.signature(id, solUnknown) }.message,
        )
        assertContentEquals(expectedSol, announcedSol.signature(id, solUnknown))
    }
}
