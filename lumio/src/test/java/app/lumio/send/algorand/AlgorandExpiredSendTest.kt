package app.lumio.send.algorand

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import app.airvault.chains.algorand.bytesToSign
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.acceptedSignature
import app.lumio.data.MonotonicClock
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.Http
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.provider.algorand.AlgorandAlgod
import app.lumio.data.sched.Scheduler
import app.lumio.send.FAILED_AFTER_UNKNOWN
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.ui.send.SignedSendSteps
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A signed Algorand send held past its last valid round (#2975): at a Last Chance of 0 s the page waits for Send Now without limit, and the network
 * moves on. The submission the route makes ([algorandSubmit]) reads the round first and does not send bytes the network can never accept, and the
 * failure page offers no retry of the same bytes. A local algod answers the round and counts every broadcast.
 */
@RunWith(RobolectricTestRunner::class)
class AlgorandExpiredSendTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val server = MockWebServer()
    private val schedulerScope = CoroutineScope(SupervisorJob())
    private val broadcasts = AtomicInteger()

    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val signer: ByteArray = privateKey.generatePublicKey().encoded
    private val plan: AlgorandSendPlan = AlgorandSend.plan(
        ALGORAND_TESTNET,
        AlgorandFunds(
            balance = BigInteger.valueOf(2_000_000L),
            params = AlgorandSuggestedParams("testnet-v1.0", java.util.Base64.getDecoder().decode(GENESIS_HASH), FIRST_ROUND, 0L, 1_000L),
        ),
        fingerprint = 0x1234_5678L,
        accountIndex = 0,
        signer = signer,
        to = ByteArray(32) { 0x42 },
        amount = BigInteger.valueOf(1_000_000L),
    )

    // The round the local algod reports now.
    @Volatile private var round = FIRST_ROUND

    // When set, the local algod refuses a broadcast with these words and moves its round to [roundAfterRefusal].
    @Volatile private var refusal: String? = null

    @Volatile private var roundAfterRefusal = FIRST_ROUND

    // The count of round reads the local algod fails (HTTP 500) after it refuses a broadcast, and the count still to fail.
    @Volatile private var failedReadsAfterRefusal = 0

    @Volatile private var failingReads = 0

    // When set, the local algod takes a broadcast with an answer that cannot be read, and moves its round to [roundAfterRefusal].
    @Volatile private var unreadableAnswer = false

    @Before
    fun start() {
        server.dispatcher = algod()
        server.start()
    }

    @After
    fun stop() {
        schedulerScope.cancel()
        server.close()
    }

    @Test
    fun anExpiredSignedSendIsNotBroadcastAndTryAgainDoesNotSendTheSameBytes() {
        assertEquals(FIRST_ROUND.toULong() + AlgorandSend.VALID_ROUNDS.toULong(), plan.lastValid)
        round = plan.lastValid.toLong() + 1 // the page waited past the window
        val reviews = AtomicInteger()
        val machine = submit()
        show(machine, onReview = { reviews.incrementAndGet() })

        compose.onNodeWithText("Send Now").performClick()
        awaitText("Nothing Left Your Account")

        assertEquals(0, broadcasts.get())
        assertFalse(assertIs<SubmitState.Failed>(machine.state.value).retryable)
        compose.onAllNodesWithText("This signed transaction can no longer be sent. Start the send again, and Lensly signs it afresh.").assertCountEquals(1)
        compose.onAllNodesWithText("Try Again sends the same signed transaction", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("The transaction expired before the network received it.").assertCountEquals(1)
        compose.onAllNodesWithText("Check the balance, then try again.", substring = true).assertCountEquals(0)

        compose.onNodeWithText("Try Again").performClick()
        compose.waitForIdle()

        assertEquals(0, broadcasts.get())
        assertEquals(1, reviews.get())
    }

    /** The network refuses a transaction from the round after its last valid round: a round equal to it is already too late. */
    @Test
    fun aSendAtItsLastValidRoundIsNotSentAndOneRoundEarlierIs(): Unit = runBlocking {
        round = plan.lastValid.toLong()
        val late = submit()
        late.submit()
        assertEquals(0, broadcasts.get())
        assertFalse(assertIs<SubmitState.Failed>(late.state.value).retryable)

        round = plan.lastValid.toLong() - 1
        val inTime = submit()
        inTime.submit()
        assertEquals(1, broadcasts.get())
        assertIs<SubmitState.Sent<String>>(inTime.state.value)
    }

    /**
     * The round read passes, but the node that takes the broadcast is a round ahead and refuses the transaction as dead. The round, read again, is past
     * the window, so the refusal is the expiry: no retry of the same bytes. A refusal for another reason inside the window stays retryable.
     */
    @Test
    fun aNodeRefusalOnceTheRoundHasPassedTheWindowOffersNoRetry(): Unit = runBlocking {
        round = plan.lastValid.toLong() - 1
        roundAfterRefusal = plan.lastValid.toLong() + 1
        refusal = "TransactionPool.Remember: txn dead: round ${roundAfterRefusal} outside of ${FIRST_ROUND}--${plan.lastValid}"
        val dead = submit()
        dead.submit()
        assertEquals(1, broadcasts.get())
        assertFalse(assertIs<SubmitState.Failed>(dead.state.value).retryable)
        dead.submit()
        assertEquals(1, broadcasts.get())

        round = plan.lastValid.toLong() - 1
        roundAfterRefusal = round
        refusal = "overspend"
        val refused = submit()
        refused.submit()
        assertEquals(2, broadcasts.get())
        assertTrue(assertIs<SubmitState.Failed>(refused.state.value).retryable)
    }

    /**
     * The node refuses the transaction as dead, and the round cannot be read again, even on a second try. The node said the transaction is past its
     * last valid round, so the same bytes are not offered again.
     */
    @Test
    fun aDeadRefusalWhoseRoundCannotBeReadAgainOffersNoRetry(): Unit = runBlocking {
        round = plan.lastValid.toLong() - 1
        roundAfterRefusal = plan.lastValid.toLong() + 1
        failedReadsAfterRefusal = Int.MAX_VALUE
        refusal = "TransactionPool.Remember: txn dead: round ${roundAfterRefusal} outside of ${FIRST_ROUND}--${plan.lastValid}"
        val dead = submit()
        dead.submit()

        val failed = assertIs<SubmitState.Failed>(dead.state.value)
        assertEquals(1, broadcasts.get())
        assertFalse(failed.retryable)
        assertFalse(failed.unknown)
        assertEquals("The transaction expired before the network received it.", failed.message)
        dead.submit()
        assertEquals(1, broadcasts.get())
    }

    /** The first read of the round after a refusal fails and the second shows the round past the window: the refusal is the expiry. */
    @Test
    fun aRefusalIsReadAsTheExpiryWhenTheRoundIsReadOnTheSecondTry(): Unit = runBlocking {
        round = plan.lastValid.toLong() - 1
        roundAfterRefusal = plan.lastValid.toLong() + 1
        failedReadsAfterRefusal = SCHEDULER_ATTEMPTS
        refusal = "overspend"
        val machine = submit()
        machine.submit()

        assertEquals(1, broadcasts.get())
        assertFalse(assertIs<SubmitState.Failed>(machine.state.value).retryable)
    }

    /**
     * A refusal that does not say the transaction is past its last valid round stays retryable when the round cannot be read again: a refusal for
     * another reason, and a "txn dead" refusal from a node that is behind the first valid round.
     */
    @Test
    fun aRefusalThatIsNotTheExpiryStaysRetryableWhenTheRoundCannotBeRead(): Unit = runBlocking {
        round = plan.lastValid.toLong() - 1
        roundAfterRefusal = round
        failedReadsAfterRefusal = Int.MAX_VALUE
        for (words in listOf("overspend", "TransactionPool.Remember: txn dead: round 5 outside of ${FIRST_ROUND}--${plan.lastValid}")) {
            refusal = words
            failingReads = 0
            val machine = submit()
            machine.submit()
            val failed = assertIs<SubmitState.Failed>(machine.state.value)
            assertTrue(failed.retryable, words)
            assertFalse(failed.unknown, words)
        }
        assertEquals(2, broadcasts.get())
    }

    /**
     * A broadcast whose answer cannot be read may have been taken by the network, even when the round then passes the window: the failure is not read
     * as the expiry, so the page keeps the unknown outcome.
     */
    @Test
    fun anUnreadableAnswerIsNotReadAsTheExpiry(): Unit = runBlocking {
        round = plan.lastValid.toLong() - 1
        roundAfterRefusal = plan.lastValid.toLong() + 1
        unreadableAnswer = true
        val machine = submit()
        machine.submit()

        val failed = assertIs<SubmitState.Failed>(machine.state.value)
        assertEquals(1, broadcasts.get())
        assertTrue(failed.unknown)
        assertTrue(failed.retryable)
    }

    /**
     * #3141: the first broadcast gets an answer that cannot be read, so the network may hold the transaction, and Try Again runs after the last valid
     * round. The failure is the expiry, but its What Happened line says only that these bytes can no longer be sent, never that the network did not
     * receive the transaction.
     */
    @Test
    fun anExpiryAfterAnUnreadableAnswerNeverSaysTheNetworkDidNotReceiveIt() {
        round = plan.lastValid.toLong() - 1
        roundAfterRefusal = plan.lastValid.toLong() + 1
        unreadableAnswer = true
        val machine = submit()
        show(machine, onReview = {})

        compose.onNodeWithText("Send Now").performClick()
        awaitText("We Couldn't Confirm It Was Sent")
        compose.onNodeWithText("Try Again").performClick()
        awaitText(NO_LONGER_SENDABLE)

        val failed = assertIs<SubmitState.Failed>(machine.state.value)
        assertEquals(1, broadcasts.get())
        assertTrue(failed.unknown)
        assertFalse(failed.retryable)
        assertEquals(NO_LONGER_SENDABLE, failed.message)
        compose.onAllNodesWithText("We Couldn't Confirm It Was Sent").assertCountEquals(1)
        compose.onAllNodesWithText("received it", substring = true).assertCountEquals(0)
    }

    /**
     * #3145: the first broadcast gets an answer that cannot be read, so the network may hold the transaction, and the node refuses Try Again inside the
     * valid window. The refusal of the second try does not show that the first was not taken, so the What Happened line never says the network did
     * not accept the transaction.
     */
    @Test
    fun aRefusalAfterAnUnreadableAnswerNeverSaysTheNetworkDidNotAcceptIt() {
        round = plan.lastValid.toLong() - 10
        roundAfterRefusal = round
        unreadableAnswer = true
        val machine = submit()
        show(machine, onReview = {})

        compose.onNodeWithText("Send Now").performClick()
        awaitText("We Couldn't Confirm It Was Sent")
        unreadableAnswer = false
        refusal = "fee too small"
        compose.onNodeWithText("Try Again").performClick()
        awaitText(FAILED_AFTER_UNKNOWN)

        val failed = assertIs<SubmitState.Failed>(machine.state.value)
        assertEquals(2, broadcasts.get())
        assertTrue(failed.unknown)
        assertTrue(failed.retryable)
        assertEquals(FAILED_AFTER_UNKNOWN, failed.message)
        compose.onAllNodesWithText("We Couldn't Confirm It Was Sent").assertCountEquals(1)
        compose.onAllNodesWithText("did not accept", substring = true).assertCountEquals(0)
    }

    /** A round that could not be read is no reason to give up the send: nothing was sent, and the same bytes can be sent again. */
    @Test
    fun aRoundThatCouldNotBeReadLeavesTheSendRetryableAndNotUnknown(): Unit = runBlocking {
        round = UNREADABLE
        val machine = submit()
        machine.submit()

        val failed = assertIs<SubmitState.Failed>(machine.state.value)
        assertEquals(0, broadcasts.get())
        assertTrue(failed.retryable)
        assertFalse(failed.unknown)
    }

    /**
     * Leaving a submit that cannot be retried starts the send again from its form, whose review plans from the current round. A failure that can be
     * retried, and a submit that was never tapped, go back to the review of the same plan.
     */
    @Test
    fun leavingAnExpiredSubmitStartsTheSendAgainFromItsForm(): Unit = runBlocking {
        suspend fun leaving(failure: Exception?): AlgorandSendStep {
            val machine = SubmitMachine<Unit, String>(signed = Unit, broadcast = { throw checkNotNull(failure) }, describe = ::algorandFailure)
            if (failure != null) machine.submit()
            return unsentExit(AlgorandSendStep.Submit(plan, ByteArray(16), listOf("part"), machine))
        }
        assertEquals(AlgorandSendStep.Amount, leaving(AlgorandSendExpired()))
        assertEquals(plan, assertIs<AlgorandSendStep.Review>(leaving(ProviderError.Fatal("overspend"))).plan)
        assertEquals(plan, assertIs<AlgorandSendStep.Review>(leaving(null)).plan)
    }

    private fun submit() = algorandSubmit(scheduler(), acceptedSignature(AlgorandSignedSend(plan, sign(bytesToSign(plan.txnBytes))))) { it() }

    private fun show(machine: SubmitMachine<*, String>, onReview: () -> Unit) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                SignedSendSteps(
                    machine = machine,
                    headline = "Your ALGO Is on Its Way",
                    amount = "1 ALGO",
                    recipient = "FelixStone",
                    address = plan.toAddress,
                    network = "Algorand Testnet",
                    timing = "Waiting for the network to confirm the transaction.",
                    fromName = "Account 1",
                    arrival = null,
                    explorerUrl = { null },
                    onExplorer = {},
                    onSent = {},
                    onStop = {},
                    onDone = {},
                    onReview = onReview,
                    backLabel = "Review",
                    lastChanceSeconds = 0,
                    offline = null,
                    onLock = {},
                    onCancel = {},
                )
            }
        }
    }

    private fun sign(message: ByteArray): ByteArray {
        val engine = Ed25519Signer()
        engine.init(true, privateKey)
        engine.update(message, 0, message.size)
        return engine.generateSignature()
    }

    private fun awaitText(text: String) {
        runCatching {
            compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    private fun scheduler(): Scheduler = Scheduler(
        providers = listOf(AlgorandAlgod(mapOf("testnet" to server.url("/").toString().trimEnd('/')))),
        configs = { ProviderCatalog.withDefaults(emptyMap()) },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(7),
        scope = schedulerScope,
    )

    /** Answers the round as algod does, and takes every broadcast with the ID of the plan's transaction. */
    private fun algod(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when {
            request.target == "/v2/transactions/params" && round == UNREADABLE -> MockResponse.Builder().code(500).build()
            request.target == "/v2/transactions/params" && failingReads > 0 -> {
                failingReads--
                MockResponse.Builder().code(500).build()
            }
            request.target == "/v2/transactions/params" -> MockResponse.Builder().body(
                """{"genesis-id":"testnet-v1.0","genesis-hash":"$GENESIS_HASH","last-round":$round,"fee":0,"min-fee":1000}""",
            ).build()
            request.target == "/v2/transactions" && refusal != null -> {
                broadcasts.incrementAndGet()
                round = roundAfterRefusal
                failingReads = failedReadsAfterRefusal
                MockResponse.Builder().code(400).body("""{"message":"$refusal"}""").build()
            }
            request.target == "/v2/transactions" && unreadableAnswer -> {
                broadcasts.incrementAndGet()
                round = roundAfterRefusal
                MockResponse.Builder().body("""{"txId":"not an ID"}""").build()
            }
            request.target == "/v2/transactions" -> {
                broadcasts.incrementAndGet()
                MockResponse.Builder().body("""{"txId":"${AlgoSignedTxn.txid(plan.txnBytes)}"}""").build()
            }
            else -> MockResponse.Builder().code(404).build()
        }
    }

    private companion object {
        const val GENESIS_HASH = "SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="
        const val FIRST_ROUND = 61_000_000L
        const val UNREADABLE = -1L
        const val WAIT_MS = 10_000L

        // The attempts the scheduler makes at one read before it gives up (Scheduler.MAX_ATTEMPTS).
        const val SCHEDULER_ATTEMPTS = 3
    }
}
