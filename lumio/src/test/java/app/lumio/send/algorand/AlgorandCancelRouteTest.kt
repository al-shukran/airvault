package app.lumio.send.algorand

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.bytesToSign
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.DebugBtcFixture
import app.lensly.core.ur.AlgoSignatureEncoder
import app.lensly.core.wallet.toHex
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.CborRobolectricRunner
import app.lumio.NotPartScan
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.send.Landing
import app.lumio.send.SendAccountName
import app.lumio.ui.send.AlgorandCancelCopy
import app.lumio.ui.send.EvmCancelCopy
import java.io.File
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking
import app.lumio.ui.send.namedWithAddress
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The cancel flow of a pending Algorand send (#2797, T2), with Lensly's reply signed here by a test key and a fake network: the review shows the send's
 * lease and the cancel's fee with no Change Fee, Show This Cancel to Lensly leads to the scan, and reading the whole reply broadcasts the cancel at once,
 * once, stores it as the send's CANCEL attempt in the same lease, and shows Your Cancel Is on Its Way. A reply that signs anything but the cancel is never
 * sent, and a broadcast whose outcome is unknown is never followed by words that call the cancel expired.
 */
@RunWith(CborRobolectricRunner::class)
@Config(qualifiers = "w411dp-h2000dp-port-420dpi")
class AlgorandCancelRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val signer: ByteArray = privateKey.generatePublicKey().encoded
    private val address = AlgoAddress.encode(signer)
    private val recipient = ByteArray(32) { 0x42 }
    private val requestId = ByteArray(16) { 7 }
    private val txid = "C".repeat(52)
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = ByteArray(32) { 1 },
        lastRound = 50_000_000L,
        feePerByte = 0L,
        minFee = 1_000L,
    )
    private val funds = AlgorandFunds(BigInteger.valueOf(100_000_000_000L), params)
    private val account = AlgorandSlot.Account(ALGORAND_TESTNET, address, signer, 1L, 0)
    private lateinit var database: LumioDatabase
    private lateinit var store: TxAttemptStore

    /** The pending send: 18,000 ALGO at the minimum fee, with its own lease. */
    private val send = AlgorandSend.plan(ALGORAND_TESTNET, funds, 1L, 0, signer, recipient, BigInteger.valueOf(18_000_000_000L))

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "tx.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() })
        store = TxAttemptStore(database.attempts(), TxKeys.from(session))
        DebugBtcFixture.take()
    }

    @After
    fun close() {
        DebugBtcFixture.take()
        database.close()
    }

    /** The send stored as its first attempt, and its cancel. */
    private fun cancelOfStoredSend(): AlgorandPaymentPlan {
        runBlocking { store.recordAlgorandBroadcast(send, AlgorandAssets.native, "S".repeat(52)) }
        val attempts = runBlocking { store.attempts(send.sendId) }
        return runBlocking { AlgorandCancel.build(attempts, account, funds) { Landing.PENDING } }
    }

    private fun sign(message: ByteArray): ByteArray {
        val engine = Ed25519Signer()
        engine.init(true, privateKey)
        engine.update(message, 0, message.size)
        return engine.generateSignature()
    }

    /** Lensly's signature of [signed] under the cancel's request ID, as its code's first frame, which holds the whole reply. */
    private fun replySigning(signed: AlgorandSendPlan): String =
        AlgoSignatureEncoder.encode(requestId, sign(bytesToSign(signed.txnBytes)), signer).first()

    private fun showFlow(cancel: AlgorandPaymentPlan, broadcasts: AtomicInteger, network: () -> String = { txid }, confirmed: () -> Boolean = { false }) {
        val attempts = runBlocking { store.attempts(send.sendId) }
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AlgorandCancelFlow(
                        start = cancel,
                        planAbove = { least -> AlgorandCancel.planOf(attempts, account, funds, least) },
                        copyOf = { plan -> AlgorandCancel.copyOf(plan, attempts, SendAccountName("Algo 0", null), null, "Algorand Testnet") },
                        broadcast = {
                            broadcasts.incrementAndGet()
                            network()
                        },
                        attempts = store,
                        sendConfirmed = { confirmed() },
                        onExplorer = {},
                        onLeave = {},
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                        newRequestId = { requestId.copyOf() },
                    )
                }
            }
        }
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun scanReply(reply: String) {
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Show This Cancel to Lensly").assertExists()
        // The code page says what Lensly shows (PR #3292 review).
        compose.onNodeWithText("Lensly shows: send 0 ALGO, fee", substring = true).assertExists()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
    }

    /** #3695: on the real Algorand cancel route, a code that is not part of Lensly's reply shows the line and Start Scan Again, which starts the scan again. */
    @Test
    fun aCodeThatIsNotPartOfTheReplyShowsStartScanAgain() {
        showFlow(cancelOfStoredSend(), AtomicInteger())
        scanReply(NotPartScan.REPLY)
        NotPartScan.assertStartScanAgain(compose)
    }

    @Test
    fun readingTheReplySendsTheCancelAtOnceAndStoresItInTheSendsLease() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts)

        compose.onNodeWithText("Cancel Your 18,000 ALGO Send?").assertExists()
        compose.onNodeWithText("Same Lease").assertExists()
        compose.onNodeWithText("0.01 ALGO").assertExists()
        compose.onNodeWithText("Above your send's 0.001 ALGO").assertExists()
        compose.onAllNodesWithText("Change Fee").assertCountEquals(0)
        scanReply(replySigning(cancel))

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, broadcasts.get())
        val stored = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        val stop = stored.last()
        // Stored under the ID of its bytes, with the bytes, so Pending Send can send them again (#3422).
        assertEquals(AlgoSignedTxn.txid(cancel.txnBytes), stop.txid)
        assertEquals(AlgoSignedTxn.assemble(cancel.txnBytes, sign(bytesToSign(cancel.txnBytes))).toHex(), stop.raw)
        assertEquals(stored.first().slot, stop.slot, "the cancel holds the send's lease and rounds")
        assertEquals(address, stop.recipient)
        assertEquals(BigInteger.ZERO, stop.amount)
        assertEquals(BigInteger.valueOf(10_000L), stop.plannedFee)
        val sent = AlgoTxnDecoder.decode(cancel.txnBytes) as Payment
        assertEquals((stop.slot as AttemptSlot.Algorand).lastValid, sent.lastValid.toLong())
    }

    @Test
    fun aReplyThatSignsTheSendInsteadOfTheCancelIsNeverSent() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts)

        scanReply(replySigning(send))

        compose.waitUntil(timeoutMillis = 10_000) { shown("This signature does not match this transaction.") }
        assertEquals(0, broadcasts.get())
        compose.onAllNodesWithText("Your Cancel Is on Its Way").assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /** An unknown outcome, then Try Again past the cancel's last round: the page says it could not confirm, and no word says expired (#3135). */
    @Test
    fun anUnknownBroadcastThenAnExpiryNeverReadsAsExpired() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts, network = {
            if (broadcasts.get() == 1) throw ProviderError.Unreadable("The answer does not have the documented shape.") else throw AlgorandSendExpired()
        })

        scanReply(replySigning(cancel))
        compose.waitUntil(timeoutMillis = 10_000) { shown("We Couldn't Confirm It Was Sent") }
        compose.onNodeWithText("Try Again").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { broadcasts.get() == 2 && shown(AlgorandCancel.NO_LONGER_SENDABLE) }

        // Past the last valid round, neither the send nor the cancel can confirm from now on, whatever the first try did (#3157).
        compose.onNodeWithText(EvmCancelCopy.USED_HEADING).assertExists()
        compose.onAllNodesWithText("expired", substring = true, ignoreCase = true).assertCountEquals(0)
        compose.onAllNodesWithText("not sent", substring = true, ignoreCase = true).assertCountEquals(0)
        // The first try's unknown outcome stored the cancel, which the network may hold (#3422); the expiry stores nothing more.
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * A cancel the node refuses may have lost to the send, which confirmed while the cancel was signed: the page never says that nothing left the account
     * or that the send is unchanged (#3153).
     */
    @Test
    fun aCancelTheNodeRefusesNeverSaysTheSendIsUnchanged() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts, network = { throw ProviderError.Fatal("TransactionPool.Remember: transaction already in ledger") })

        scanReply(replySigning(cancel))
        compose.waitUntil(timeoutMillis = 10_000) { shown(AlgorandCancelCopy.NOT_SENT_HEADING) }

        compose.onNodeWithText(AlgorandCancelCopy.NOT_SENT).assertExists()
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Nothing Left Your Account").assertCountEquals(0)
        compose.onNodeWithText("Try Again").assertExists()
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * #3294 (Algorand): the node's own refusal of a cancel signed on Lensly keeps its bytes with the send, so the cancel opened again is planned at least
     * 1 microAlgo above it, never the refused transaction.
     */
    @Test
    fun theNodesRefusalOfACancelSignedOnLenslyStaysWithTheSend() {
        val cancel = cancelOfStoredSend()
        showFlow(cancel, AtomicInteger(), network = { throw ProviderError.BroadcastRefused() })

        scanReply(replySigning(cancel))
        compose.waitUntil(timeoutMillis = 10_000) { shown(AlgorandCancelCopy.NOT_SENT_HEADING) }

        val attempts = runBlocking { store.attempts(send.sendId) }
        val refused = refusedCancelsOf(attempts)
        assertContentEquals(AlgoSignedTxn.assemble(cancel.txnBytes, sign(bytesToSign(cancel.txnBytes))), refused.single())
        val next = AlgorandCancel.unlike(cancel, refused) { least -> AlgorandCancel.planOf(attempts, account, funds, least) }
        assertEquals(cancel.fee + BigInteger.ONE, next.fee)
        assertSame(next, AlgorandCancel.unlike(next, refused) { error("not planned again") })
    }

    /**
     * The send confirmed while the cancel was signed, so the node refuses the cancel: the page says an attempt confirmed and offers no Try Again, which
     * could only send the same refused cancel again (#3193).
     */
    @Test
    fun aCancelRefusedAfterAnAttemptConfirmedIsFinal() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        val reads = AtomicInteger()
        showFlow(
            cancel,
            broadcasts,
            network = { throw ProviderError.Fatal("TransactionPool.Remember: transaction $txid using an overlapping lease") },
            confirmed = { reads.incrementAndGet() > 0 },
        )

        scanReply(replySigning(cancel))
        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.USED_HEADING) }

        compose.onNodeWithText(AlgorandCancel.CONFIRMED).assertExists()
        compose.onNodeWithText(AlgorandCancel.NO_LONGER_SENDABLE).assertExists()
        compose.onNodeWithText(AlgorandCancel.CHECK_ACTIVITY).assertExists()
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
        compose.onAllNodesWithText(AlgorandCancelCopy.NOT_SENT_HEADING).assertCountEquals(0)
        compose.onAllNodesWithText(AlgorandCancel.ROUND_PASSED).assertCountEquals(0)
        assertEquals(1, broadcasts.get())
        assertEquals(1, reads.get())
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * A cancel past its last valid round: the send has the same last round, so the page says the send is no longer pending, gives a cancel's next step,
     * and offers no Try Again and no "Start the send again" (#3157).
     */
    @Test
    fun aCancelPastItsLastRoundSaysTheSendIsNoLongerPending() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts, network = { throw AlgorandSendExpired() })

        scanReply(replySigning(cancel))
        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.USED_HEADING) }

        compose.onNodeWithText(AlgorandCancel.ROUND_PASSED).assertExists()
        compose.onNodeWithText(AlgorandCancel.NO_LONGER_SENDABLE).assertExists()
        compose.onNodeWithText(AlgorandCancel.CHECK_ACTIVITY).assertExists()
        compose.onAllNodesWithText("Start the send again", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
        assertEquals(1, broadcasts.get())
    }

    /**
     * The send stored as its first attempt with the cancel Lensly signed with it (#2806), read back as Cancel reads it, and the flow showing it first.
     * [network] answers the stored cancel's broadcasts, counted in [storedBroadcasts]; flow A's go to [broadcasts].
     */
    private fun showStored(broadcasts: AtomicInteger, storedBroadcasts: AtomicInteger, network: () -> String = { txid }): AlgorandSignedCancel {
        val presigned = assertNotNull(AlgorandCancel.presigned(send, funds, signsCancel = true))
        val kept = AlgorandSignedCancel(presigned, sign(bytesToSign(presigned.txnBytes)), 0L)
        runBlocking { store.recordAlgorandBroadcast(send, AlgorandAssets.native, "S".repeat(52), presigned = kept) }
        val attempts = runBlocking { store.attempts(send.sendId) }
        val stored = assertNotNull(AlgorandCancel.stored(attempts, account, funds))
        val cancel = runBlocking { AlgorandCancel.build(attempts, account, funds) { Landing.PENDING } }
        val copyOf = { plan: AlgorandPaymentPlan, at: Long? -> AlgorandCancel.copyOf(plan, attempts, SendAccountName("Algo 0", null), null, "Algorand Testnet", at) }
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AlgorandCancelFlow(
                        start = cancel,
                        planAbove = { least -> AlgorandCancel.planOf(attempts, account, funds, least) },
                        copyOf = { plan -> copyOf(plan, null) },
                        broadcast = {
                            broadcasts.incrementAndGet()
                            txid
                        },
                        attempts = store,
                        sendConfirmed = { false },
                        onExplorer = {},
                        onLeave = {},
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                        newRequestId = { requestId.copyOf() },
                        stored = stored,
                        storedCopy = copyOf(stored.plan, stored.signedAtMs),
                        broadcastStored = {
                            storedBroadcasts.incrementAndGet()
                            network()
                        },
                    )
                }
            }
        }
        return stored
    }

    /** Cancel This Send on the cancel Lensly signed with the send sends it at once, with no trip to Lensly, and stores it as the send's CANCEL (#2806). */
    @Test
    fun theStoredCancelIsSentTheMomentTheOwnerTaps() {
        val broadcasts = AtomicInteger()
        val storedBroadcasts = AtomicInteger()
        val stored = showStored(broadcasts, storedBroadcasts)

        compose.onNodeWithText("Lensly signed this cancel with your send at", substring = true).assertExists()
        compose.onAllNodesWithText("Change Fee").assertCountEquals(0)
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, storedBroadcasts.get())
        assertEquals(0, broadcasts.get())
        compose.onAllNodesWithText("Show This Cancel to Lensly").assertCountEquals(0)
        val attempts = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), attempts.map { it.kind })
        assertEquals(AlgoSignedTxn.txid(stored.plan.txnBytes), attempts.last().txid)
        assertEquals(AlgoSignedTxn.assemble(stored.plan.txnBytes, stored.signature).toHex(), attempts.last().raw)
        assertEquals(stored.plan.fee, attempts.last().plannedFee)
        assertEquals(attempts.first().slot, attempts.last().slot, "the cancel holds the send's lease and rounds")
    }

    /**
     * The node's own refusal of the stored cancel drops it from the send's attempt, and Try Again opens a new cancel for Lensly to sign whose bytes are
     * not the refused ones (#3295 rule): a reply that signs the refused bytes is never sent, and the new cancel, 1 microAlgo above, is.
     */
    @Test
    fun theNodesRefusalDropsTheStoredCancelAndTryAgainNeverAsksForTheRefusedBytes() {
        val broadcasts = AtomicInteger()
        val storedBroadcasts = AtomicInteger()
        val stored = showStored(broadcasts, storedBroadcasts, network = { throw ProviderError.BroadcastRefused() })

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(AlgorandCancelCopy.NOT_SENT_HEADING) }
        assertEquals(1, storedBroadcasts.get())
        assertNull(runBlocking { store.attempts(send.sendId) }.single().presignedCancel, "the refused bytes are dropped")
        compose.onNodeWithText(EvmCancelCopy.START_NEW, substring = true).assertExists()

        compose.onNodeWithText("Try Again").performClick()
        compose.onNodeWithText("Cancel This Send").assertExists()
        compose.onAllNodesWithText("Lensly signed this cancel with your send at", substring = true).assertCountEquals(0)
        scanReply(replySigning(stored.plan))
        compose.waitUntil(timeoutMillis = 10_000) { shown("This signature does not match this transaction.") }
        assertEquals(0, broadcasts.get())

        val next = AlgorandCancel.planOf(runBlocking { store.attempts(send.sendId) }, account, funds, stored.plan.fee + BigInteger.ONE)
        compose.onNodeWithText("Go Back").performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(next)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, broadcasts.get())
        assertEquals(1, storedBroadcasts.get())
        assertEquals(stored.plan.fee + BigInteger.ONE, runBlocking { store.attempts(send.sendId) }.last().plannedFee)
    }

    /**
     * A timeout, then the pool's answer to the same bytes on Try Again, never drops the stored cancel (PR #3303 review, lane B): after an unknown outcome no
     * later answer is read as the node's refusal of these bytes, so Try Again stays on them. algod answers a transaction its pool already holds with
     * "TransactionPool.Remember: transaction already in ledger: …", which is a success
     * ([app.lumio.data.provider.algorand.AlgorandAlgodSendTest.aBroadcastThatIsAlreadyInTheLedgerAnswersWithTheTransactionIdOfTheSignedBytes]); here the
     * second answer is even read as the node's refusal.
     */
    @Test
    fun aTimeoutThenThePoolsAnswerOnTryAgainKeepsTheStoredCancel() {
        val broadcasts = AtomicInteger()
        val storedBroadcasts = AtomicInteger()
        showStored(broadcasts, storedBroadcasts, network = {
            when (storedBroadcasts.get()) {
                1 -> throw ProviderError.Transient()
                2 -> throw ProviderError.BroadcastRefused()
                else -> txid
            }
        })

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        compose.onNodeWithText("Try Again").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { storedBroadcasts.get() == 2 && shown("Try Again") }
        // The timeout stored the cancel, which the network may hold (#3422); the send keeps the cancel Lensly signed with it.
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
        assertNotNull(runBlocking { store.attempts(send.sendId) }.first().presignedCancel, "the stored cancel is kept after the pool's answer")
        compose.onAllNodesWithText(EvmCancelCopy.START_NEW, substring = true).assertCountEquals(0)

        compose.onNodeWithText("Try Again").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(3, storedBroadcasts.get())
        assertEquals(0, broadcasts.get())
        val kinds = runBlocking { store.attempts(send.sendId) }.map { it.kind }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), kinds, "Try Again keeps one attempt")
    }

    /**
     * #3422: a cancel whose broadcast had an unknown outcome may be on the network, so it is stored as the send's CANCEL attempt with its bytes, and a
     * later cancel pays above it. Try Again of the same bytes then keeps that one attempt.
     */
    @Test
    fun aCancelWithAnUnknownOutcomeIsStoredOnceWithItsBytes() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts, network = {
            if (broadcasts.get() == 1) throw ProviderError.Unreadable(UNREADABLE) else AlgoSignedTxn.txid(cancel.txnBytes)
        })

        scanReply(replySigning(cancel))
        compose.waitUntil(timeoutMillis = 10_000) { shown("We Couldn't Confirm It Was Sent") }
        compose.onNodeWithText("may have left ${namedWithAddress("Algo 0", address)}.", substring = true).assertExists()
        val unknown = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), unknown.map { it.kind })
        assertEquals(AlgoSignedTxn.txid(cancel.txnBytes), unknown.last().txid)
        assertEquals(AlgoSignedTxn.assemble(cancel.txnBytes, sign(bytesToSign(cancel.txnBytes))).toHex(), unknown.last().raw)

        compose.onNodeWithText("Try Again").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(2, broadcasts.get())
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /** #3422: the cancel Lensly signed with the send is stored with its bytes after an unknown outcome too. */
    @Test
    fun aStoredCancelWithAnUnknownOutcomeIsStoredWithItsBytes() {
        val broadcasts = AtomicInteger()
        val storedBroadcasts = AtomicInteger()
        val stored = showStored(broadcasts, storedBroadcasts, network = { throw ProviderError.Unreadable(UNREADABLE) })

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        val attempts = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), attempts.map { it.kind })
        assertEquals(AlgoSignedTxn.txid(stored.plan.txnBytes), attempts.last().txid)
        assertEquals(AlgoSignedTxn.assemble(stored.plan.txnBytes, stored.signature).toHex(), attempts.last().raw)
    }

    /** Any failure but the node's own refusal keeps the stored bytes: Try Again sends the same signed cancel again, with no trip to Lensly. */
    @Test
    fun aFailureThatIsNotTheNodesRefusalKeepsTheStoredCancel() {
        val broadcasts = AtomicInteger()
        val storedBroadcasts = AtomicInteger()
        showStored(broadcasts, storedBroadcasts, network = {
            if (storedBroadcasts.get() == 1) throw ProviderError.Fatal("The provider answered HTTP 400.") else txid
        })

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        assertNotNull(runBlocking { store.attempts(send.sendId) }.single().presignedCancel)
        compose.onNodeWithText("Try Again").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(2, storedBroadcasts.get())
        assertEquals(0, broadcasts.get())
    }

    private companion object {
        const val UNREADABLE = "The answer does not have the documented shape."
    }
}
