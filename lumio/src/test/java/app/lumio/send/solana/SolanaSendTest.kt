package app.lumio.send.solana

import app.airvault.chains.solana.signer.SolCluster
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignResponse
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessage
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.solana.SolanaNonce
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.lensly.core.solana.SolanaTransaction
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.SolSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.core.wallet.Mnemonic
import app.lensly.core.wallet.toHex
import app.lumio.BroadcastRecorder
import app.lumio.acceptedSignature
import app.lumio.data.MonotonicClock
import app.lumio.data.config.ProviderConfig
import app.lumio.data.provider.Http
import app.lumio.data.provider.MAX_SOLANA_HISTORY
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.SolanaAccountState
import app.lumio.data.provider.solana.CustomSolanaRpc
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.sched.Scheduler
import app.lumio.send.Landing
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.outcomeUnknown
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.random.Random
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The Solana send against the shapes the endpoint gives. The keys come from the public BIP39 test phrase, and the signatures are the ones Lensly
 * would make, with the same derivation, so the checks run on real bytes. Lumio holds no wallet key: the tests sign only to play Lensly's part. No test reaches
 * a network, and waits are recorded rather than slept.
 */

@OptIn(ExperimentalCoroutinesApi::class)
class SolanaSendTest {
    private val server = MockWebServer()
    private val waits = mutableListOf<Long>()
    private val seed = Mnemonic.of(PHRASE.split(' ')).use { it.deriveSeed("") }
    private val accountIndex = 2
    private val sender = SolanaAccount.publicKey(seed, accountIndex)
    private val wallet = listOf(SolanaAccount.publicKey(seed, 0), SolanaAccount.publicKey(seed, 1), sender)
    private val recipient = Base58.decode(RECIPIENT)
    private val blockhash = Base58.decode(BLOCKHASH)
    private val requestId = ByteArray(16) { (it + 1).toByte() }
    private val account = SolanaSendAccount(index = accountIndex, key = sender, sourceFingerprint = 0x0BADF00D)
    private val lamports = 1_000_000_000L
    private val neededBalance = BigInteger.valueOf(lamports + SOLANA_FEE_LAMPORTS + SOLANA_RENT_RESERVE_LAMPORTS)
    private val window = SetupWindow(lastValidBlockHeight = 100L)

    @Before
    fun start() {
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    /** The owner's devnet RPC set to the local server, with the waits recorded. */
    private fun scheduler(): Scheduler = Scheduler(
        providers = listOf(CustomSolanaRpc("devnet", allowLocalHttp = true, pause = { waits += it })),
        configs = { mapOf(CustomSolanaRpc.idFor("devnet") to ProviderConfig(baseUrl = server.url("/").toString())) },
        http = Http(JsonRpc.newHttp(timeoutMs = 2_000L).client),
        clock = MonotonicClock,
        random = Random(4),
        scope = CoroutineScope(Dispatchers.Default),
    )

    private fun answer(result: String) = MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()

    /** A one-time setup of the test account, with a balance that covers the rent. */
    private fun setupPlan(window: SetupWindow): SolanaSendPlan = SolanaSend.setupPlan(
        SOLANA_DEVNET,
        account,
        1_447_680L,
        BigInteger.valueOf(10_000_000_000L),
        blockhash,
        requestId,
        window,
    )

    private fun plan(): SolanaSendPlan = SolanaSend.plan(
        network = SOLANA_DEVNET,
        account = account,
        recipient = recipient,
        lamports = lamports,
        balance = neededBalance,
        nonceValue = blockhash,
        requestId = requestId,
    )

    /** The 32-byte private key of account [index] as Lensly derives it. The caller zeroes it. */
    private fun privateKeyOf(index: Int): ByteArray = SolanaAccount.node(seed, index).use { it.privateKey() }

    /** The UR of Lensly's answer for [signature], read through the scanner as the camera reads it. */
    private fun answerOf(id: ByteArray, signature: ByteArray): UR {
        val scanner = UrScanner()
        assertTrue(scanner.receive(SolSignatureEncoder.encode(id, signature).first()))
        return assertNotNull(scanner.result())
    }

    /** [ur] with an extra map key that no Lensly today writes. */
    private fun withUnknownKey(ur: UR, key: Long = 1000L): UR {
        val dict = assertIs<Cbor.Dict>(Cbor.decode(ur.cborBytes))
        return UR(ur.type, Cbor.encode(Cbor.Dict(dict.entries + (Cbor.Uint(key) to Cbor.Uint(0)))))
    }

    /** A submit of [plan] whose broadcast failed with [failure], as the route holds it once the owner has submitted it. */
    private fun failedSubmit(plan: SolanaSendPlan, setup: Boolean, failure: Throwable): SolanaSendStep.Submit = runBlocking {
        val machine = SubmitMachine<SolanaSignedSend, String>(
            signed = SolanaSignedSend(plan, raw = ByteArray(0), signature = "sig"),
            broadcast = { throw failure },
            describe = { e, unknown -> solanaFailure(e, setup, unknown) },
        )
        machine.submit()
        SolanaSendStep.Submit(plan, listOf("part"), machine, setup)
    }

    /** The UR that the frames of a request complete, read as a scanner reads them. */
    private fun urOfParts(parts: List<String>): UR {
        val scanner = UrScanner()
        for (part in parts) assertTrue(scanner.receive(part), part)
        return assertNotNull(scanner.result())
    }

    @Test
    fun aRecipientIsA32ByteAddressOrASolanaLinkThatHoldsOne() {
        assertContentEquals(recipient, SolanaSendInput.recipient("  $RECIPIENT "))
        assertContentEquals(recipient, SolanaSendInput.recipient("solana:$RECIPIENT?amount=1&label=demo"))
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.recipient("") }
        // A zero is not in the base58 alphabet.
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.recipient("0" + RECIPIENT.drop(1)) }
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.recipient(RECIPIENT + "2") }
        // Forty-four characters that decode to 33 bytes are not a key.
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.recipient("z".repeat(44)) }
    }

    @Test
    fun anAmountIsAnExactCountOfLamportsWithAtMostNineDecimals() {
        assertEquals(100_000_000L, SolanaSendInput.lamports("0.1"))
        assertEquals(1_000_000_000L, SolanaSendInput.lamports("1"))
        assertEquals(1L, SolanaSendInput.lamports("0.000000001"))
        assertEquals(1_500_000_000L, SolanaSendInput.lamports(" 1.5 "))
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.lamports("0.0000000001") }
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.lamports("0") }
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.lamports("0.000") }
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.lamports("1e3") }
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.lamports("-1") }
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.lamports("") }
        assertFailsWith<IllegalArgumentException> { SolanaSendInput.lamports("9".repeat(20)) }
    }

    @Test
    fun theAmountIsShownWithoutTrailingZeros() {
        assertEquals("0.00089088", SolanaSendInput.format(BigInteger.valueOf(SOLANA_RENT_RESERVE_LAMPORTS)))
        assertEquals("1", SolanaSendInput.format(BigInteger.valueOf(1_000_000_000L)))
        assertEquals("0", SolanaSendInput.format(BigInteger.ZERO))
    }

    @Test
    fun theMaxLeavesTheFeeAndTheRentReserveInTheSender() {
        assertEquals(1_000_000_000L - SOLANA_FEE_LAMPORTS - SOLANA_RENT_RESERVE_LAMPORTS, SolanaSend.maxLamports(BigInteger.valueOf(1_000_000_000L)))
        // The fee and the reserve are 895880 lamports together, so one more lamport is the only amount that can go.
        assertNull(SolanaSend.maxLamports(BigInteger.valueOf(895_879L)))
        assertNull(SolanaSend.maxLamports(BigInteger.valueOf(895_880L)))
        assertEquals(1L, SolanaSend.maxLamports(BigInteger.valueOf(895_881L)))
    }

    /** With an existing nonce account there is no setup, so the max takes no rent, and the send of the max passes its plan. */
    @Test
    fun theMaxWithAnExistingNonceAccountTakesNoSetup() {
        val balance = BigInteger.valueOf(lamports)
        val max = assertNotNull(SolanaSend.maxLamports(balance, setupRentLamports = null))
        assertEquals(lamports - SOLANA_FEE_LAMPORTS - SOLANA_RENT_RESERVE_LAMPORTS, max)
        SolanaSend.plan(SOLANA_DEVNET, account, recipient, max, balance, blockhash, requestId)
    }

    /**
     * While the setup is pending, the max keeps its rent and its fee back. It passes the setup's funds check, and once the setup has paid its rent and
     * fee, the send of the max passes its plan, which one lamport more does not.
     */
    @Test
    fun theMaxWithASetupPendingKeepsTheRentAndTheSetupFeeBack() {
        val rent = 1_447_680L
        val balance = BigInteger.valueOf(10_000_000_000L)
        val max = assertNotNull(SolanaSend.maxLamports(balance, setupRentLamports = rent))
        assertEquals(10_000_000_000L - rent - 2 * SOLANA_FEE_LAMPORTS - SOLANA_RENT_RESERVE_LAMPORTS, max)
        SolanaSend.checkSetupFunds(balance, rent)
        val afterSetup = balance - BigInteger.valueOf(rent + SOLANA_FEE_LAMPORTS)
        SolanaSend.plan(SOLANA_DEVNET, account, recipient, max, afterSetup, blockhash, requestId)
        assertFailsWith<IllegalArgumentException> {
            SolanaSend.plan(SOLANA_DEVNET, account, recipient, max + 1, afterSetup, blockhash, requestId)
        }
    }

    @Test
    fun anAmountMoreThanTheBalanceIsRefusedWithTheBalanceNamed() {
        val refused = assertFailsWith<IllegalArgumentException> {
            SolanaSend.plan(SOLANA_DEVNET, account, recipient, 2_000_000_000L, BigInteger.valueOf(1_500_000_000L), blockhash, requestId)
        }
        assertEquals("More than your available 1.5 SOL", refused.message)
    }

    @Test
    fun aSendNeedsTheAmountTheFeeAndTheRentReserveInTheBalance() {
        assertFailsWith<IllegalArgumentException> {
            SolanaSend.plan(SOLANA_DEVNET, account, recipient, lamports, neededBalance - BigInteger.ONE, blockhash, requestId)
        }
        assertFailsWith<IllegalArgumentException> {
            SolanaSend.plan(SOLANA_DEVNET, account, recipient, 0L, neededBalance, blockhash, requestId)
        }

        val exact = plan()

        assertEquals(SOLANA_FEE_LAMPORTS, exact.feeLamports)
        assertContentEquals(SolanaNonce.transferMessage(sender, recipient, lamports, blockhash), exact.message)
        assertIs<SolanaMessage.Result.Ok>(SolanaMessage.decode(exact.message))
    }

    /**
     * The Priority Fee switch adds SetComputeUnitPrice right after the nonce advance, and the fee the plan charges is the fee Lensly's review shows for
     * that message: the price of 100000 micro-lamports times the 9000 default units of the advance, the transfer and the price instruction itself, which is 900 lamports. Off, the
     * message is the one the send always made.
     */
    @Test
    fun thePrioritySwitchAddsASetComputeUnitPriceThatLensliReviewsAtTheSameFee() {
        val priced = SolanaSend.plan(
            SOLANA_DEVNET,
            account,
            recipient,
            lamports,
            BigInteger.valueOf(lamports + SOLANA_FEE_LAMPORTS + 900L + SOLANA_RENT_RESERVE_LAMPORTS),
            blockhash,
            requestId,
            priority = true,
        )
        assertEquals(900L, priced.priorityFeeLamports)
        assertContentEquals(SolanaNonce.transferMessage(sender, recipient, lamports, blockhash, priority = true), priced.message)

        val review = reviewOf(priced, wallet)
        assertIs<SolanaInstruction.AdvanceNonce>(review.instructions.first())
        assertEquals(100_000uL, review.instructions.filterIsInstance<SolanaInstruction.SetComputeUnitPrice>().single().microLamports)
        assertEquals(900uL, review.priorityFeeLamports)
        assertTrue(review.priorityFeeIsBound)

        val plain = plan()
        assertEquals(0L, plain.priorityFeeLamports)
        assertContentEquals(SolanaNonce.transferMessage(sender, recipient, lamports, blockhash), plain.message)
        assertEquals(0uL, reviewOf(plain, wallet).priorityFeeLamports)
    }

    @Test
    fun thePrioritySwitchTakesItsFeeFromTheMostThatCanBeSent() {
        assertEquals(
            1_000_000_000L - SOLANA_FEE_LAMPORTS - 900L - SOLANA_RENT_RESERVE_LAMPORTS,
            SolanaSend.maxLamports(BigInteger.valueOf(1_000_000_000L), priority = true),
        )
    }

    /**
     * The one-time setup pays the rent into the sender's nonce account, which is the plan's recipient, and it names the setup message. The balance
     * must cover the rent, the fee and the reserve.
     */
    @Test
    fun theSetupPaysTheRentIntoTheNonceAccountOfTheSender() {
        val rent = 1_447_680L
        val needed = BigInteger.valueOf(rent + SOLANA_FEE_LAMPORTS + SOLANA_RENT_RESERVE_LAMPORTS)
        assertFailsWith<IllegalArgumentException> {
            SolanaSend.setupPlan(SOLANA_DEVNET, account, rent, needed - BigInteger.ONE, blockhash, requestId, window)
        }

        val setup = SolanaSend.setupPlan(SOLANA_DEVNET, account, rent, needed, blockhash, requestId, window)

        assertEquals(rent, setup.lamports)
        assertEquals(SOLANA_FEE_LAMPORTS, setup.feeLamports)
        assertContentEquals(SolanaNonce.accountOf(account.key), setup.recipient)
        assertContentEquals(SolanaNonce.setupMessage(account.key, blockhash, rent), setup.message)
        assertIs<SolanaMessage.Result.Ok>(SolanaMessage.decode(setup.message))
        assertSame(window, setup.window)
    }

    /** The setup is read at "confirmed", and its window keeps the last valid height and the moment of the fetch. */
    @Test
    fun theSetupIsBuiltAtTheConfirmedBlockhashAndKeepsItsWindow() = runBlocking {
        server.enqueue(answer("""{"context":{"slot":1},"value":{"blockhash":"$BLOCKHASH","lastValidBlockHeight":250}}"""))
        server.enqueue(answer("""{"context":{"slot":1},"value":5000000000}"""))

        val setup = SolanaSend.setupAt(scheduler(), SOLANA_DEVNET, account, 1_447_680L)

        val setupWindow = assertNotNull(setup.window)
        assertEquals(250L, setupWindow.lastValidBlockHeight)
        assertContentEquals(blockhash, setup.blockhash)
        val fetch = server.takeRequest().body?.utf8().orEmpty()
        assertTrue(fetch.contains("\"method\":\"getLatestBlockhash\""))
        assertTrue(fetch.contains("[{\"commitment\":\"confirmed\"}]"))
    }

    /** A blockhash is accepted at its last valid height, and only a later height runs it out. */
    @Test
    fun aBlockhashIsValidAtItsLastValidHeightAndNotAfter() {
        assertFalse(SolanaSend.expired(height = 100L, lastValidBlockHeight = 100L))
        assertTrue(SolanaSend.expired(height = 101L, lastValidBlockHeight = 100L))
    }

    /** Before a setup is sent, the chain's height is read. A height past the last valid one sends nothing, and the words say so. */
    @Test
    fun anExpiredSetupIsNotSentAndSaysSo() = runBlocking {
        server.enqueue(answer("101"))

        val expired = assertFailsWith<BlockhashExpired> {
            SolanaSend.requireUnexpired(scheduler(), SOLANA_DEVNET, SetupWindow(lastValidBlockHeight = 100L))
        }
        val failure = solanaFailure(expired, setup = true, unknown = false)

        assertEquals(SETUP_EXPIRED, failure.message)
        assertFalse(failure.retryable)
        assertEquals(1, server.requestCount)
        assertTrue(server.takeRequest().body?.utf8().orEmpty().contains("\"method\":\"getBlockHeight\""))
    }

    /** A height read that times out or answers a server error sent nothing, so the page must not call the outcome unknown. */
    @Test
    fun aFailedHeightReadIsNotAnUnknownOutcome() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse.Builder().code(500).build()
        }

        val failure = assertFailsWith<ProviderError.Transient> {
            SolanaSend.requireUnexpired(scheduler(), SOLANA_DEVNET, SetupWindow(lastValidBlockHeight = 100L))
        }

        assertFalse(outcomeUnknown(failure))
    }

    /**
     * Back from a setup that the network refused for its blockhash goes to its review, not its request: the request names the blockhash that aged out, so
     * a signature scanned from it could never land. The review fetches a fresh blockhash when it is shown.
     */
    @Test
    fun aSetupRefusedForItsBlockhashLeavesToItsReview() {
        val plan = setupPlan(window)
        for (refusal in listOf(BlockhashExpired(), ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE))) {
            val review = assertIs<SolanaSendStep.SetupReview>(unsentExit(failedSubmit(plan, setup = true, failure = refusal)))
            assertEquals(plan.recipientAddress, review.nonceAccount)
            assertEquals(plan.lamports, review.rentLamports)
        }
    }

    /**
     * Back from a send that the network refused for its nonce goes to its form, not its request: the request names the nonce that moved, so a
     * signature scanned from it would be refused again. Making the send again reads the nonce that the network holds now.
     */
    @Test
    fun aSendRefusedForItsNonceLeavesToItsForm() {
        assertIs<SolanaSendStep.Amount>(
            unsentExit(failedSubmit(plan(), setup = false, failure = ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE))),
        )
    }

    /** A setup that failed for another reason, and a send that failed for another reason, keep their request as before. */
    @Test
    fun otherFailuresLeaveToTheirRequest() {
        assertIs<SolanaSendStep.Request>(unsentExit(failedSubmit(setupPlan(window), setup = true, failure = ProviderError.Transient())))
        assertIs<SolanaSendStep.Request>(unsentExit(failedSubmit(plan(), setup = false, failure = ProviderError.Transient())))
    }

    /** A setup that the owner has not submitted yet goes back to its request, since nothing has been refused. */
    @Test
    fun aSetupNotYetSubmittedLeavesToItsRequest() {
        val machine = SubmitMachine<SolanaSignedSend, String>(
            signed = SolanaSignedSend(setupPlan(window), raw = ByteArray(0), signature = "sig"),
            broadcast = { it.signature },
            describe = { e, unknown -> solanaFailure(e, setup = true, unknown = unknown) },
        )
        assertIs<SolanaSendStep.Request>(unsentExit(SolanaSendStep.Submit(setupPlan(window), listOf("part"), machine, setup = true)))
    }

    /** A setup still inside its window is checked, and then sent as it was signed. */
    @Test
    fun aSetupInsideItsWindowIsSentAfterTheCheck() = runBlocking {
        val plan = setupPlan(SetupWindow(lastValidBlockHeight = 100L))
        val signed = SolanaSend.signed(plan, answerOf(requestId, Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)))
        server.enqueue(answer("100"))
        server.enqueue(answer("\"${signed.value.signature}\""))

        SolanaSend.requireUnexpired(scheduler(), SOLANA_DEVNET, assertNotNull(plan.window))

        assertEquals(signed.value.signature, SolanaSend.broadcast(scheduler(), signed))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun theOneTimeSetupSaysWhatToDoAndHowSoon() {
        assertEquals("One-time setup. Sign and scan back within about a minute.", SETUP_SIGN_TEXT)
    }

    @Test
    fun theSignRequestIsOneThatLensCanReadAndCheckForTheSendersAccount() {
        val request = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(urOfParts(SolanaSend.requestParts(plan())))).request

        assertContentEquals(requestId, request.requestId)
        assertContentEquals(plan().message, request.signData)
        assertEquals(listOf(PathStep(44, true), PathStep(501, true), PathStep(accountIndex, true)), request.derivationPath)
        assertContentEquals(sender, request.address)
        assertEquals(0x0BADF00D, request.sourceFingerprint)
        assertEquals("Lumio", request.origin)
        assertEquals(SolSignType.TRANSACTION, request.signType)
        assertEquals(SolCluster.DEVNET, request.cluster)
        // Lensly's own check takes the request for account 2 of the wallet's keys, in account order.
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request, wallet)).review
        assertEquals(accountIndex, review.accountIndex)
        assertEquals(SolCluster.DEVNET, review.cluster)
    }

    /** The request states the cluster of the send's network, so a mainnet send says mainnet-beta and not devnet. */
    @Test
    fun theSignRequestStatesTheClusterOfTheNetworkOfTheSend() {
        val mainnet = SolanaSend.plan(SOLANA_MAINNET, account, recipient, lamports, neededBalance, blockhash, requestId)

        val request = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(urOfParts(SolanaSend.requestParts(mainnet)))).request

        assertEquals(SolCluster.MAINNET_BETA, request.cluster)
    }

    @Test
    fun aSignatureFromLensOverThePlanIsAssembledIntoTheSignedTransaction() {
        val plan = plan()
        val signature = Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)

        val signed = SolanaSend.signed(plan, answerOf(requestId, signature))

        assertEquals(Ed25519Signer.SIGNATURE_BYTES, signature.size)
        assertEquals(Base58.encode(signature), signed.value.signature)
        assertContentEquals(SolanaTransaction.signed(listOf(signature), plan.message), signed.value.raw)
    }

    /**
     * An unknown map key refuses the answer of a Lensly whose pairing did not announce feature 2, and is ignored when the paired Lensly did: the
     * signature, request ID and account checks of the send still decide.
     */
    @Test
    fun anUnknownMapKeyRefusesTheAnswerUnlessThePairingAnnouncedFeature2() {
        val plan = plan()
        val signature = Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)
        val ur = withUnknownKey(UR(SolSignResponse.UR_TYPE, SolSignResponse.cbor(requestId, signature)))

        val refusal = assertFailsWith<IllegalArgumentException> { SolanaSend.signed(plan, ur) }
        assertEquals("This code is not a signature from Lensly.", refusal.message)
        val signed = SolanaSend.signed(plan, ur, allowUnknownKeys = true).value
        assertEquals(Base58.encode(signature), signed.signature)
    }

    @Test
    fun aSignatureForAnotherRequestIsRefused() {
        val plan = plan()
        val signature = Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)
        val otherRequest = ByteArray(16) { 0x33 }

        val refusal = assertFailsWith<IllegalArgumentException> { SolanaSend.signed(plan, answerOf(otherRequest, signature)) }

        assertTrue(refusal.message.orEmpty().contains("different request"))
    }

    @Test
    fun aSignatureByAnotherKeyIsRefusedBeforeAnythingIsSent() {
        val plan = plan()
        val byAccountZero = Ed25519Signer.sign(privateKeyOf(0), plan.message)

        val refusal = assertFailsWith<IllegalArgumentException> { SolanaSend.signed(plan, answerOf(requestId, byAccountZero)) }

        assertTrue(refusal.message.orEmpty().contains("does not match the account"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aSignatureOverOtherBytesIsRefusedEvenByTheRightKey() {
        val plan = plan()
        val overOtherBytes = Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message + byteArrayOf(0))

        assertFailsWith<IllegalArgumentException> { SolanaSend.signed(plan, answerOf(requestId, overOtherBytes)) }
    }

    @Test
    fun aCodeThatIsNotASignatureIsRefused() {
        val request = urOfParts(SolanaSend.requestParts(plan()))

        val refusal = assertFailsWith<IllegalArgumentException> { SolanaSend.signed(plan(), request) }

        assertTrue(refusal.message.orEmpty().contains("not a signature from Lensly"))
    }

    @Test
    fun theSignedTransactionIsSentAsBase64() = runBlocking {
        val plan = plan()
        val signed = SolanaSend.signed(plan, answerOf(requestId, Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)))
        server.enqueue(answer("\"${signed.value.signature}\""))

        val reported = SolanaSend.broadcast(scheduler(), signed)

        assertEquals(signed.value.signature, reported)
        val body = server.takeRequest().body?.utf8().orEmpty()
        assertTrue(body.contains("\"method\":\"sendTransaction\""))
        assertTrue(body.contains("[\"${Base64.getEncoder().encodeToString(signed.value.raw)}\",{\"encoding\":\"base64\"}]"))
    }

    /** An accepted value that holds plan B with the signed bytes of plan A is never sent: nothing reaches the network. */
    @Test
    fun aSignedSendOfAnotherPlanIsNeverSent() = runBlocking {
        val planA = plan()
        val planB = SolanaSend.plan(SOLANA_MAINNET, account, recipient, lamports - 1, neededBalance, blockhash, requestId)
        val signedA = SolanaSend.signed(planA, answerOf(requestId, Ed25519Signer.sign(privateKeyOf(accountIndex), planA.message)))
        val recorder = BroadcastRecorder { signedA.value.signature }
        val planBWithBytesOfA = acceptedSignature(SolanaSignedSend(planB, signedA.value.raw, signedA.value.signature))

        assertFailsWith<IllegalStateException> { SolanaSend.broadcast(recorder.scheduler(this), planBWithBytesOfA) }

        assertEquals(0, recorder.sent.size)
    }

    /** The broadcast goes to the network of the plan the signature was accepted for, here mainnet-beta. */
    @Test
    fun theBroadcastUsesTheNetworkOfItsPlan() = runBlocking {
        val plan = SolanaSend.plan(SOLANA_MAINNET, account, recipient, lamports, neededBalance, blockhash, requestId)
        val signed = SolanaSend.signed(plan, answerOf(requestId, Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)))
        val recorder = BroadcastRecorder { signed.value.signature }

        SolanaSend.broadcast(recorder.scheduler(this), signed)

        assertEquals(SOLANA_MAINNET, recorder.sent.single().net)
    }

    @Test
    fun aNetworkThatReportsAnotherSignatureIsNotTrusted() {
        val plan = plan()
        val signed = SolanaSend.signed(plan, answerOf(requestId, Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)))
        server.enqueue(answer("\"${"2".repeat(88)}\""))

        runBlocking {
            assertFailsWith<IllegalArgumentException> { SolanaSend.broadcast(scheduler(), signed) }
        }
    }

    @Test
    fun anExpiredBlockhashIsReportedWithTheWordsForTheOwner() = runBlocking {
        val plan = plan()
        val signed = SolanaSend.signed(plan, answerOf(requestId, Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)))
        server.enqueue(
            MockResponse.Builder().body(
                """{"jsonrpc":"2.0","id":1,"error":{"code":-32002,"message":"Transaction simulation failed: Blockhash not found","data":{}}}""",
            ).build(),
        )

        val failure = assertFailsWith<ProviderError.Fatal> { SolanaSend.broadcast(scheduler(), signed) }

        assertEquals(JsonRpc.BLOCKHASH_REFUSED_MESSAGE, failure.message)
    }

    @Test
    fun aSetupRefusedForAnAgedOutBlockhashSaysToStartItAgainAndOffersNoRetry() {
        val failure = solanaFailure(ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE), setup = true, unknown = false)

        assertEquals(SETUP_EXPIRED, failure.message)
        assertFalse(failure.retryable)
    }

    /**
     * #3141: after a setup broadcast with an unknown outcome, the setup may have made the nonce account. Its expiry on Try Again, read before the send
     * or as the node's refusal, then never says that no account was made.
     */
    @Test
    fun aSetupExpiryAfterAnUnknownOutcomeNeverSaysNoAccountWasMade() = runBlocking {
        for (expiry in listOf(BlockhashExpired(), ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE))) {
            val attempts = AtomicInteger()
            val machine = SubmitMachine<Unit, String>(
                signed = Unit,
                broadcast = { if (attempts.incrementAndGet() == 1) throw ProviderError.Unreadable("unreadable") else throw expiry },
                describe = { e, unknown -> solanaFailure(e, setup = true, unknown = unknown) },
            )
            machine.submit()
            machine.submit()

            val failed = assertIs<SubmitState.Failed>(machine.state.value)
            assertTrue(failed.unknown)
            assertFalse(failed.retryable)
            assertEquals(NO_LONGER_SENDABLE, failed.message)
        }
    }

    @Test
    fun aSendRefusedForAMovedNonceSaysTheNonceMovedAndNeverClaimsAge() {
        val failure = solanaFailure(ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE), setup = false, unknown = false)

        assertEquals("The nonce no longer matches this send. Prepare the send again.", failure.message)
        assertFalse(failure.retryable)
        assertFalse(failure.message.contains("too old"))
    }

    @Test
    fun aFailureThatIsNotARefusedBlockhashKeepsItsWordsAndItsRetry() {
        val failure = solanaFailure(IllegalArgumentException("Enter an amount."), setup = false, unknown = false)

        assertEquals("Enter an amount.", failure.message)
        assertTrue(failure.retryable)
    }

    @Test
    fun theNoncePathIsTheSetupWhileNoNonceAccountExists() {
        assertEquals(SolanaNoncePath.Setup, SolanaSend.noncePath(null, sender))
    }

    @Test
    fun theStoredNonceOfAnInitializedNonceAccountOfThisAccountIsTheDurablePath() {
        val stored = ByteArray(32) { (it * 3 + 1).toByte() }
        val state = SolanaAccountState(owner = Base58.encode(ByteArray(32)), data = nonceAccount(authority = sender, nonce = stored))

        val path = assertIs<SolanaNoncePath.Durable>(SolanaSend.noncePath(state, sender))

        assertContentEquals(stored, path.nonceValue)
    }

    @Test
    fun aNonceAccountOwnedByAnotherProgramOrAuthorisedByAnotherKeyIsRefused() {
        val stored = ByteArray(32) { 7 }
        val other = SolanaAccount.publicKey(seed, 0)
        val byOtherOwner = SolanaAccountState(owner = Base58.encode(other), data = nonceAccount(authority = sender, nonce = stored))
        val byOtherAuthority = SolanaAccountState(owner = Base58.encode(ByteArray(32)), data = nonceAccount(authority = other, nonce = stored))

        assertFailsWith<IllegalArgumentException> { SolanaSend.noncePath(byOtherOwner, sender) }
        assertFailsWith<IllegalArgumentException> { SolanaSend.noncePath(byOtherAuthority, sender) }
    }

    /**
     * A send whose nonce its confirmed cancel took is dropped only on the second poll in a row that finds the nonce moved and the network without the
     * send.
     */
    @Test
    fun aSendWhoseNonceMovedIsRefusedOnlyOnTheSecondPollThatSeesIt() = runBlocking {
        val moved = ByteArray(32) { 9 }
        val watch = SolanaSendLanding(scheduler(), plan()) { listOf(storedSend(SIGNATURE, blockhash), storedSend(OTHER_SIGNATURE, blockhash)) }
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, watch.landing(SIGNATURE))

        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        server.enqueue(confirmed)
        assertEquals(Landing.DROPPED, watch.landing(SIGNATURE))
    }

    /** A stored broadcast of the same nonce with no status, or a confirmed one of another nonce, does not show that another transaction took it. */
    @Test
    fun onlyAConfirmedBroadcastOfTheSameNonceDropsASend() = runBlocking {
        val moved = ByteArray(32) { 9 }
        val unconfirmed = SolanaSendLanding(scheduler(), plan()) { listOf(storedSend(OTHER_SIGNATURE, blockhash)) }
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, unconfirmed.landing(SIGNATURE))
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        server.enqueue(emptyHistory)
        assertEquals(Landing.PENDING, unconfirmed.landing(SIGNATURE))

        val otherNonce = SolanaSendLanding(scheduler(), plan()) { listOf(storedSend(OTHER_SIGNATURE, moved)) }
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, otherNonce.landing(SIGNATURE))
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        server.enqueue(emptyHistory)
        assertEquals(Landing.PENDING, otherNonce.landing(SIGNATURE))
    }

    /** A broadcast of [nonce] that Lumio stored for the account, as [signature]: here a cancel. */
    private fun storedSend(signature: String, nonce: ByteArray) = SendAttempt(
        index = 1,
        kind = AttemptKind.CANCEL,
        txid = signature,
        plannedFee = BigInteger.valueOf(5_000L),
        sentAtMs = 0L,
        status = AttemptStatus.PENDING,
        chain = "solana-devnet",
        slot = AttemptSlot.Solana(nonce.toHex()),
    )

    /** One lagging status does not refuse a send: the second poll re-reads the status before it refuses, and here the network now has it. */
    @Test
    fun aLaggingStatusDoesNotRefuseASendThatLanded() = runBlocking {
        val moved = ByteArray(32) { 9 }
        val watch = SolanaSendLanding(scheduler(), plan())
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, watch.landing(SIGNATURE))

        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        server.enqueue(confirmed)
        assertEquals(Landing.LANDED, watch.landing(SIGNATURE))
    }

    /**
     * A moved nonce with no status does not show that another transaction took the nonce: the send's own landing moves it too, and a status read can
     * miss a send that landed. Without a confirmed broadcast of the same nonce, the send stays pending (Decision 2026-12-10).
     */
    @Test
    fun aMovedNonceWithNoStatusAloneDoesNotDropASend() = runBlocking {
        val moved = ByteArray(32) { 9 }
        val watch = SolanaSendLanding(scheduler(), plan())
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, watch.landing(SIGNATURE))

        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        server.enqueue(emptyHistory)
        assertEquals(Landing.PENDING, watch.landing(SIGNATURE))
    }

    /**
     * #3359: a transaction Lumio did not store used the send's nonce. The chain shows it: it touched the nonce account and names the send's nonce
     * value as its recent blockhash, so the send is no longer pending. A later transaction of the moved nonce is not the one that took it.
     */
    @Test
    fun aTransactionLumioDidNotStoreThatUsedTheNonceMakesTheSendNoLongerPending() = runBlocking {
        val moved = ByteArray(32) { 9 }
        val watch = SolanaSendLanding(scheduler(), plan())
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, watch.landing(SIGNATURE))

        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        enqueueNonceHistory(THIRD_SIGNATURE to moved, OTHER_SIGNATURE to blockhash)
        assertEquals(Landing.TAKEN, watch.landing(SIGNATURE))

        // The history read is of the account's nonce account, not of the account itself.
        val history = List(server.requestCount) { server.takeRequest().body?.utf8().orEmpty() }.single { it.contains("\"method\":\"getSignaturesForAddress\"") }
        assertTrue(history.contains("\"params\":[\"${Base58.encode(SolanaNonce.accountOf(sender))}\",{\"limit\":$MAX_SOLANA_HISTORY}]"), history)
    }

    /**
     * A transaction Lumio stored for the account (here a cancel) that the chain shows used the send's nonce drops the send as a confirmed stored
     * broadcast does, even while its own status read lags: Lumio sent it, so the send is not "No Longer Pending" because of another transaction.
     */
    @Test
    fun aStoredBroadcastTheChainShowsUsedTheNonceDropsTheSendWhileItsStatusLags() = runBlocking {
        val moved = ByteArray(32) { 9 }
        val watch = SolanaSendLanding(scheduler(), plan()) { listOf(storedSend(OTHER_SIGNATURE, blockhash)) }
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, watch.landing(SIGNATURE))

        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        enqueueNonceHistory(OTHER_SIGNATURE to blockhash)
        assertEquals(Landing.DROPPED, watch.landing(SIGNATURE))
    }

    /**
     * #3359: the send's own landing moves the nonce too, and a status read can miss it. The chain shows the send itself used the nonce, so it is
     * not "no longer pending": it stays pending, as does a send whose nonce history names its value nowhere.
     */
    @Test
    fun theSendItselfUsingTheNonceDoesNotReadAsNoLongerPending() = runBlocking {
        val moved = ByteArray(32) { 9 }
        for (history in listOf(listOf(THIRD_SIGNATURE to moved, SIGNATURE to blockhash), listOf(OTHER_SIGNATURE to moved))) {
            val watch = SolanaSendLanding(scheduler(), plan())
            server.enqueue(nonceAnswer(moved))
            server.enqueue(noStatus)
            assertEquals(Landing.PENDING, watch.landing(SIGNATURE))

            server.enqueue(nonceAnswer(moved))
            server.enqueue(noStatus)
            server.enqueue(noStatus)
            enqueueNonceHistory(*history.toTypedArray())
            assertEquals(Landing.PENDING, watch.landing(SIGNATURE))
        }
    }

    /**
     * #3359: a nonce history that cannot be read decides nothing. The read throws, and the watch counts a failed read as pending
     * (SendArrivalsTest.aFailedReadCountsAsPendingAndIsReadAgain).
     */
    @Test
    fun aNonceHistoryThatCannotBeReadDoesNotEndTheSend() = runBlocking {
        val moved = ByteArray(32) { 9 }
        val watch = SolanaSendLanding(scheduler(), plan())
        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, watch.landing(SIGNATURE))

        server.enqueue(nonceAnswer(moved))
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        server.enqueue(answer("""[{"signature":"$OTHER_SIGNATURE","slot":5,"err":null,"blockTime":null}]"""))
        server.enqueue(answer("null"))
        assertFailsWith<ProviderError> { watch.landing(SIGNATURE) }
        Unit
    }

    /**
     * The nonce account's history as `getSignaturesForAddress` and then `getTransaction` answer it, newest first: each of [uses] is a signature and the
     * recent blockhash its message names.
     */
    private fun enqueueNonceHistory(vararg uses: Pair<String, ByteArray>) {
        val nonceAddress = Base58.encode(SolanaNonce.accountOf(sender))
        server.enqueue(answer(uses.joinToString(",", "[", "]") { (signature, _) -> """{"signature":"$signature","slot":5,"err":null,"blockTime":null}""" }))
        for ((signature, nonce) in uses) {
            server.enqueue(
                answer(
                    """{"slot":5,"blockTime":null,"meta":{"err":null,"fee":5000,"preBalances":[1],"postBalances":[1],"loadedAddresses":null},""" +
                        """"transaction":{"message":{"accountKeys":["$nonceAddress"],"recentBlockhash":"${Base58.encode(nonce)}"},"signatures":["$signature"]}}""",
                ),
            )
        }
    }

    @Test
    fun aSendWhoseNonceIsStillItsOwnIsPending() = runBlocking {
        server.enqueue(nonceAnswer(blockhash))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, SolanaSendLanding(scheduler(), plan()).landing(SIGNATURE))
    }

    /** A one-time setup is refused only on the second poll in a row that finds the block height past its window and the network without it. */
    @Test
    fun aSetupIsRefusedOnlyOnTheSecondPollAfterItsWindow() = runBlocking {
        val watch = SolanaSendLanding(scheduler(), setupPlan(window))
        server.enqueue(answer("101"))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, watch.landing(SIGNATURE))

        server.enqueue(answer("101"))
        server.enqueue(noStatus)
        server.enqueue(noStatus)
        assertEquals(Landing.DROPPED, watch.landing(SIGNATURE))
    }

    @Test
    fun aSetupAtItsLastValidHeightIsPending() = runBlocking {
        server.enqueue(answer("100"))
        server.enqueue(noStatus)
        assertEquals(Landing.PENDING, SolanaSendLanding(scheduler(), setupPlan(window)).landing(SIGNATURE))
    }

    /** The `getAccountInfo` answer of this account's nonce account, which holds [nonce]. */
    private fun nonceAnswer(nonce: ByteArray): MockResponse = answer(
        """{"context":{"slot":1},"value":{"data":["${Base64.getEncoder().encodeToString(nonceAccount(sender, nonce))}","base64"],""" +
            """"owner":"11111111111111111111111111111111","lamports":1,"executable":false,"rentEpoch":0,"space":80}}""",
    )

    /** A nonce account history that names no transaction. */
    private val emptyHistory = answer("[]")

    private val noStatus = answer("""{"context":{"slot":1},"value":[null]}""")

    private val confirmed = answer("""{"context":{"slot":1},"value":[{"slot":1,"confirmations":null,"err":null,"confirmationStatus":"confirmed"}]}""")

    /** An initialized nonce account's 80 bytes: version 1, state 1, the authority, the nonce value, then a fee of 5000 lamports per signature. */
    private fun nonceAccount(authority: ByteArray, nonce: ByteArray): ByteArray =
        ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(1).put(authority).put(nonce).putLong(5_000L).array()

    private val pairingCases = 200

    /**
     * P4 for Lumio's Solana answer. The answer is accepted only for the request the plan made and with the key of the paired account. For every seed
     * the answer is by another key of the wallet, answers another request, or names no request. Each is refused before anything is sent.
     */
    @Test
    fun aSignatureWithoutItsPairingIsRefusedForEverySeed() {
        val plan = plan()
        for (seed in 0 until pairingCases) {
            val random = Random(seed)
            val at = random.nextInt(requestId.size)
            val otherRequest = requestId.copyOf().also { it[at] = (it[at] + 1 + random.nextInt(255)).toByte() }
            try {
                val cases = listOf(
                    Triple("a key of another account of the wallet", answerOf(requestId, Ed25519Signer.sign(privateKeyOf(random.nextInt(2)), plan.message)), "does not match the account"),
                    Triple("another request", answerOf(otherRequest, Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)), "different request"),
                    Triple("no request ID", withoutRequestId(answerOf(requestId, Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message))), "not a signature from Lensly"),
                )
                for ((case, answer, expected) in cases) {
                    val refusal = assertFailsWith<IllegalArgumentException>(case) { SolanaSend.signed(plan, answer) }
                    assertTrue(refusal.message.orEmpty().contains(expected), "$case: ${refusal.message}")
                }
                assertEquals(0, server.requestCount, "A refused answer reached the network.")
            } catch (failure: AssertionError) {
                throw AssertionError("The pairing property failed at seed $seed: ${failure.message}", failure)
            }
        }
    }

    /** The answer [ur] with its request ID field taken out: a message that names no request. */
    private fun withoutRequestId(ur: UR): UR {
        val fields = (Cbor.decode(ur.cborBytes) as Cbor.Dict).entries.filterNot { (field, _) -> (field as Cbor.Uint).value == 1L }
        return UR(ur.type, Cbor.encode(Cbor.Dict(fields)))
    }

    /** The unaltered answer of the paired account, for the plan's own request, is assembled, so the property above is not vacuous. */
    @Test
    fun theUnalteredAnswerOfItsPairingIsAcceptedAsTheControl() {
        val plan = plan()
        val signed = SolanaSend.signed(plan, answerOf(requestId, Ed25519Signer.sign(privateKeyOf(accountIndex), plan.message)))
        assertTrue(signed.value.raw.isNotEmpty())
    }

    @Test
    fun theExplorerLinkNamesTheDevnetClusterAndNamesNoClusterOnMainnet() {
        assertEquals("https://explorer.solana.com/tx/$SIGNATURE?cluster=devnet", SolanaSend.explorerTxUrl(SOLANA_DEVNET, SIGNATURE))
        assertEquals("https://explorer.solana.com/tx/$SIGNATURE", SolanaSend.explorerTxUrl(SOLANA_MAINNET, SIGNATURE))
    }

    private companion object {
        /** The 24-word BIP39 test vector of 256 zero bits, the phrase of the debug pairing fixture. */
        val PHRASE = "abandon ".repeat(23) + "art"
        const val RECIPIENT = "7tark5iZaRrMfGKtKy1aqpGuRgoxbE6ec7Z5Qa4Jc5xr"
        const val BLOCKHASH = "3K2oo9odsrvknS7gMzJ4eLBnjd3UG14yPuJc8DiviJqY"
        val SIGNATURE = "B".repeat(88)
        val OTHER_SIGNATURE = "C".repeat(88)
        val THIRD_SIGNATURE = "D".repeat(88)
    }
}
