package app.lumio

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.signedFields
import app.lensly.DebugBtcFixture
import app.lensly.app.export.partsOf
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.send.cancel.EvmFee
import app.lumio.ui.send.EvmCancelCopy
import java.io.File
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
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
 * The cancel flow of a pending EVM send (#2805), with Lensly's reply signed here by the test key of the "abandon ... art" mnemonic and a fake network:
 * the review leads to Show This Cancel to Lensly, and reading the whole reply broadcasts the cancel at once, once, with no tap, stores it as the send's
 * CANCEL attempt, and shows Your Cancel Is on Its Way. The words "Signature read" never show, and the way out is Go Back. A reply that signs anything
 * but the cancel is never sent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp-port-420dpi")
class CancelRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val sepolia = EvmChain(11_155_111L, "Sepolia", "ETH", 18, true, "https://sepolia.etherscan.io")
    private val from = AccountAddresses.addressAt(HdWallet(Mnemonic.toSeed(EvmFixtures.artMnemonic)).accountXpub(), 0)
    private val requestId = ByteArray(16) { 7 }
    private val txid = "0x" + "ab".repeat(32)
    private lateinit var database: LumioDatabase
    private lateinit var store: TxAttemptStore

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

    /** The pending send: 0.25 ETH in nonce 41 at 2.4 gwei. */
    private val send = PreparedSend(
        chain = sepolia,
        index = 0,
        from = from,
        to = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2",
        valueWei = BigInteger.valueOf(25).multiply(BigInteger.TEN.pow(16)),
        nonce = 41,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
    )

    /** The send stored as its first attempt, and its cancel at a Fast fee of 14 gwei. */
    private fun cancelOfStoredSend(balance: BigInteger = BigInteger.TEN.pow(18)): Pair<PreparedSend, SendAttempt> {
        runBlocking { store.recordEvmBroadcast(send, "0x" + "11".repeat(32)) }
        val attempts = runBlocking { store.attempts(send.sendId) }
        val fast = EvmFee(BigInteger.valueOf(14_000_000_000L), BigInteger.valueOf(2_000_000_000L))
        return EvmCancel.build(sepolia, 0, from, send.sendId, attempts, fast, BigInteger.valueOf(21_000), balance) to attempts.single()
    }

    /** Lensly's signature of [signed] under the cancel's request ID, as the frames of its code. */
    private fun replySigning(signed: PreparedSend): String = partsOf(
        EthSignatureEncoder.encode(requestId, TxSigner.signatureOf(signed.payload, EvmSigned(signed.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))),
    ).joinToString(" ")

    private fun showFlow(
        cancel: PreparedSend,
        first: SendAttempt,
        broadcasts: AtomicInteger,
        network: () -> String = { txid },
        onLeave: () -> Unit = {},
    ) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    EvmCancelFlow(
                        start = cancel,
                        copyOf = { evmCancelCopyOf(it, first, "PulsarNova", "PulsarNova #5", null) },
                        fingerprint = 0x12345678L,
                        broadcast = {
                            broadcasts.incrementAndGet()
                            network()
                        },
                        attempts = store,
                        explorerUrl = { null },
                        onExplorer = {},
                        onLeave = onLeave,
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                        newRequestId = { requestId.copyOf() },
                    )
                }
            }
        }
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun readingTheReplySendsTheCancelAtOnceAndStoresItAsTheSendsCancel() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, first, broadcasts)

        compose.onNodeWithText("Cancel Your 0.25 ETH Send?").assertExists()
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Show This Cancel to Lensly").assertExists()
        compose.onNodeWithText("Lensly shows: send 0 ETH to \u2068PulsarNova\u2069, nonce 41, max fee 0.000294 ETH.").assertExists()
        compose.onNodeWithText("Go Back").assertExists()
        compose.onAllNodesWithText("Cancel Send").assertCountEquals(0)

        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(cancel)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, broadcasts.get())
        compose.onAllNodesWithText("Signature read. Check the transaction, then send it.").assertCountEquals(0)

        val stored = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        val stop = stored.last()
        assertEquals(txid, stop.txid)
        assertEquals(41L, (stop.slot as AttemptSlot.Evm).nonce)
        assertEquals(from, stop.recipient)
        assertEquals(BigInteger.ZERO, stop.amount)
    }

    /**
     * Change Fee applies the sheet's fees to the cancel and nothing else: a nonce typed in Advanced does not move the cancel out of the send's nonce,
     * so the code, the signature Lumio accepts and the stored attempt keep nonce 41 at the new fee cap.
     */
    @Test
    fun aFeeEditKeepsTheSendsNonceAndAppliesTheFee() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        var left = 0
        showFlow(cancel, first, broadcasts, onLeave = { left++ })

        compose.onNodeWithText("Change Fee").performClick()
        compose.onNodeWithText("Advanced").performClick()
        compose.onNode(hasSetTextAction() and hasText("41")).performTextReplacement("99")
        compose.onNode(hasSetTextAction() and hasText("14")).performTextReplacement("20")
        // Back closes the sheet, which applies a valid edit, as on the send's review.
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(0, left)
        compose.onNodeWithText("Nonce 41").assertExists()

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Lensly shows: send 0 ETH to \u2068PulsarNova\u2069, nonce 41, max fee 0.00042 ETH.").assertExists()
        val edited = EvmCancel.withFees(cancel, cancel.withFees(41, cancel.gasLimit, BigInteger.valueOf(20_000_000_000L), cancel.maxPriorityFeePerGas))
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(edited)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, broadcasts.get())
        val stop = runBlocking { store.attempts(send.sendId) }.last()
        assertEquals(AttemptKind.CANCEL, stop.kind)
        assertEquals(41L, (stop.slot as AttemptSlot.Evm).nonce)
        assertEquals(BigInteger.valueOf(20_000_000_000L), stop.maxFeePerGas)
    }

    /**
     * A cancel whose fee the balance cannot pay is refused as soon as its review loads (#3049, owner ruling 2026-12-09): the review says why and Cancel
     * This Send stays off, so Lensly never signs it. Change Fee stays open, and a fee the balance pays lifts the refusal.
     */
    @Test
    fun aCancelTheBalanceCannotPayIsRefusedAtLoadAndAFeeItCanPayLiftsIt() {
        // 0.0001 ETH: 21,000 gas at the 14 gwei prefill can cost 0.000294 ETH; at 3 gwei it can cost 0.000063 ETH.
        val (cancel, first) = cancelOfStoredSend(balance = BigInteger.TEN.pow(14))
        val broadcasts = AtomicInteger()
        showFlow(cancel, first, broadcasts)
        val refusal = "The balance is 0.0001 ETH, but this cancel can cost up to 0.000294 ETH at these fees."

        compose.onNodeWithText(refusal, substring = true).assertExists()
        compose.onNodeWithText("Cancel This Send").assertIsNotEnabled().performClick()
        compose.onAllNodesWithText("Show This Cancel to Lensly").assertCountEquals(0)

        compose.onNodeWithText("Change Fee").performClick()
        compose.onNodeWithText("Advanced").performClick()
        compose.onNode(hasSetTextAction() and hasText("14")).performTextReplacement("3")
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onAllNodesWithText("The balance is", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Cancel This Send").assertIsEnabled().performClick()
        compose.onNodeWithText("Lensly shows: send 0 ETH to \u2068PulsarNova\u2069, nonce 41, max fee 0.000063 ETH.").assertExists()
        assertEquals(0, broadcasts.get())
    }

    /**
     * A cancel the network did not take says so, never "Your 0 ETH is still in" (decision 2026-12-09). The send may have confirmed while the cancel was
     * signed, so the page never says that nothing left the account or that the send is unchanged (#3153).
     */
    @Test
    fun aCancelTheNetworkDidNotTakeNeverSaysTheSendIsUnchanged() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, first, broadcasts, network = { throw IllegalArgumentException("replacement transaction underpriced") })

        compose.onNodeWithText("Cancel This Send").performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(cancel)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        assertEquals(1, broadcasts.get())
        compose.onNodeWithText(EvmCancelCopy.NOT_SENT).assertExists()
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Nothing Left Your Account").assertCountEquals(0)
        compose.onAllNodesWithText("is still in", substring = true).assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    @Test
    fun aReplyThatSignsTheSendInsteadOfTheCancelIsNeverSent() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, first, broadcasts)

        compose.onNodeWithText("Cancel This Send").performClick()
        // It answers the cancel's request ID, but it signs the send's transaction, so its signer is not the account for the cancel's bytes.
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(send)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("This signature is from a different account.") }
        assertEquals(0, broadcasts.get())
        compose.onAllNodesWithText("Your Cancel Is on Its Way").assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }
}
