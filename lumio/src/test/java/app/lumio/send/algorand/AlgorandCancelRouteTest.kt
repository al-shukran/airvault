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
import app.lensly.DebugBtcFixture
import app.lensly.core.ur.AlgoSignatureEncoder
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.send.Landing
import app.lumio.send.SendAccountName
import java.io.File
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The cancel flow of a pending Algorand send (#2797, T2), with Lensly's reply signed here by a test key and a fake network: the review shows the send's
 * lease and the cancel's fee with no Change Fee, Show This Cancel to Lensly leads to the scan, and reading the whole reply broadcasts the cancel at once,
 * once, stores it as the send's CANCEL attempt in the same lease, and shows Your Cancel Is on Its Way. A reply that signs anything but the cancel is never
 * sent, and a broadcast whose outcome is unknown is never followed by words that call the cancel expired.
 */
@RunWith(RobolectricTestRunner::class)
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
        val account = AlgorandSlot.Account(ALGORAND_TESTNET, address, signer, 1L, 0)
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

    private fun showFlow(cancel: AlgorandPaymentPlan, broadcasts: AtomicInteger, network: () -> String = { txid }) {
        val copy = AlgorandCancel.copyOf(cancel, runBlocking { store.attempts(send.sendId) }, SendAccountName("Algo 0", null), null, "Algorand Testnet")
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AlgorandCancelFlow(
                        cancel = cancel,
                        copy = copy,
                        broadcast = {
                            broadcasts.incrementAndGet()
                            network()
                        },
                        attempts = store,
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
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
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
        assertEquals(txid, stop.txid)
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

        compose.onNodeWithText("We Couldn't Confirm It Was Sent").assertExists()
        compose.onAllNodesWithText("expired", substring = true, ignoreCase = true).assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }
}
