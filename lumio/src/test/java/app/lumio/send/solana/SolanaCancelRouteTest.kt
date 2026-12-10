package app.lumio.send.solana

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.DebugBtcFixture
import app.lensly.core.ur.SolSignatureEncoder
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.data.tx.recordBroadcast
import app.lumio.send.FAILED_AFTER_UNKNOWN
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SendAccountName
import app.lumio.ui.kit.addressLineText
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
 * The cancel flow of a pending Solana send (#2805 T3), with Lensly's reply signed here by a test key and a fake network: the review shows the send and the
 * cancel's nonce account, Show This Cancel to Lensly leads to the scan, and reading the whole reply broadcasts the cancel at once, once, with no step to
 * tap, stores it as the send's CANCEL attempt in the same nonce, and shows Your Cancel Is on Its Way. A reply that signs anything but the cancel is never
 * sent, and the network's refusal of a nonce that has moved says the send is no longer pending, with no Try Again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp-port-420dpi")
class SolanaCancelRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val key: ByteArray = privateKey.generatePublicKey().encoded
    private val account = SolanaSendAccount(index = 0, key = key, sourceFingerprint = 0x1234)
    private val nonceValue = ByteArray(32) { 0x17 }
    private val requestId = ByteArray(16) { 2 }
    private val balance = BigInteger.valueOf(3_000_000_000_000L)
    private val signature = "C".repeat(87)
    private lateinit var database: LumioDatabase
    private lateinit var store: TxAttemptStore

    /** The pending send: 2,400 SOL with the Priority Fee on, at the account's nonce. */
    private val send = SolanaSend.plan(SOLANA_DEVNET, account, ByteArray(32) { 0x21 }, 2_400_000_000_000L, balance, nonceValue, ByteArray(16) { 1 }, true)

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

    private fun planOf(priority: Boolean): SolanaSendPlan {
        val attempts = runBlocking { store.attempts(send.sendId) }
        return SolanaCancel.plan(SOLANA_DEVNET, account, attempts, balance, nonceValue, priority, requestId.copyOf())
    }

    /** The send stored as its first attempt, and its cancel with the Priority Fee on. */
    private fun cancelOfStoredSend(): SolanaSendPlan {
        runBlocking { store.recordSolanaBroadcast(send, setup = false, txid = "S".repeat(87), shown = SolanaAssets.native) }
        return planOf(true)
    }

    /** Lensly's signature of [message] under the cancel's request ID, as its code's first frame, which holds the whole reply. */
    private fun replySigning(message: ByteArray): String {
        val engine = Ed25519Signer()
        engine.init(true, privateKey)
        engine.update(message, 0, message.size)
        return SolSignatureEncoder.encode(requestId, engine.generateSignature()).first()
    }

    private fun showFlow(cancel: SolanaSendPlan, broadcasts: AtomicInteger, network: () -> String = { signature }) {
        val attempts = runBlocking { store.attempts(send.sendId) }
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SolanaCancelFlow(
                        start = cancel,
                        planAt = ::planOf,
                        copyOf = { SolanaCancel.copyOf(it, attempts, SendAccountName("Sol 0", "Sol 0"), null, "Solana Devnet") },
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
                    )
                }
            }
        }
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun scanReply(reply: String) {
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Show This Cancel to Lensly").assertExists()
        // The code page says what Lensly shows, naming the account by its address (PR #3292 review).
        compose.onNodeWithText("Lensly shows: send 0 SOL back to this account (${addressLineText(send.senderAddress)}), nonce account", substring = true).assertExists()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
    }

    @Test
    fun readingTheReplySendsTheCancelAtOnceAndStoresItInTheSendsNonce() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts)

        compose.onNodeWithText("Cancel Your 2,400 SOL Send?").assertExists()
        compose.onNodeWithText("Same Nonce").assertExists()
        compose.onNodeWithText("If the Cancel Lands First").assertExists()
        compose.onNodeWithText("Change Fee").assertExists()
        scanReply(replySigning(cancel.message))

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, broadcasts.get())
        compose.onAllNodesWithText("Signature read. Check the transaction, then send it.").assertCountEquals(0)
        compose.onNodeWithText("Only one can land: your send or this cancel.").assertExists()
        val stored = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        val stop = stored.last()
        assertEquals(signature, stop.txid)
        assertEquals(stored.first().slot, stop.slot, "the cancel holds the send's nonce value")
        assertEquals(account.address, stop.recipient)
        assertEquals(BigInteger.ZERO, stop.amount)
    }

    @Test
    fun aReplyThatSignsTheSendInsteadOfTheCancelIsNeverSent() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts)

        scanReply(replySigning(send.message))

        compose.waitUntil(timeoutMillis = 10_000) { shown("This signature does not match the account.") }
        assertEquals(0, broadcasts.get())
        compose.onAllNodesWithText("Your Cancel Is on Its Way").assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    @Test
    fun aRefusalOfTheMovedNonceSaysTheSendIsNoLongerPending() {
        val cancel = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, broadcasts, network = { throw ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE) })

        scanReply(replySigning(cancel.message))

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Send Is No Longer Pending") }
        assertEquals(1, broadcasts.get())
        compose.onNodeWithText(SolanaCancel.NONCE_USED).assertExists()
        // The cancel never left, so the page does not say it may have reached the network.
        compose.onNodeWithText(NO_LONGER_SENDABLE).assertExists()
        compose.onAllNodesWithText(FAILED_AFTER_UNKNOWN).assertCountEquals(0)
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * Another send stored under another ID names the same nonce value, as a send from a second paired phone can: the cancel is still stored under the send
     * it was planned for, never as that other send's attempt (DeepSeek, #3279).
     */
    @Test
    fun aCancelIsStoredUnderItsOwnSendWhenAnotherSendNamesTheSameNonce() {
        val cancel = cancelOfStoredSend()
        runBlocking {
            store.recordBroadcast(
                "other-send", send.senderAddress, send.network, "O".repeat(87), BigInteger.valueOf(send.feeLamports), AttemptSlot.Solana(nonceValue.toHex()),
            )
            store.recordSolanaBroadcast(cancel, setup = false, txid = signature, shown = SolanaAssets.native, cancel = true)
        }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts("other-send") }.map { it.kind })
    }
}
