package app.lumio

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.signedFields
import app.lensly.DebugBtcFixture
import app.lensly.app.export.partsOf
import app.lensly.app.isolated
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirType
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
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmSignedCancel
import app.lumio.evm.RpcFailure
import app.lumio.evm.toRpcFailure
import app.lumio.data.provider.ProviderError
import app.lumio.evm.StoredCancel
import app.lumio.ui.kit.addressLineText
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.clockOf
import app.lensly.core.wallet.toHex
import org.web3j.crypto.Hash
import org.web3j.utils.Numeric
import kotlin.test.assertContentEquals
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.send.cancel.EvmFee
import app.lumio.send.cancel.ReplacementFee
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The cancel flow of a pending EVM send (#2805), with Lensly's reply signed here by the test key of the "abandon ... art" mnemonic and a fake network:
 * the review leads to Show This Cancel to Lensly, and reading the whole reply broadcasts the cancel at once, once, with no tap, stores it as the send's
 * CANCEL attempt, and shows Your Cancel Is on Its Way. The words "Signature read" never show, and the way out is Go Back. A reply that signs anything
 * but the cancel is never sent.
 */
@RunWith(CborRobolectricRunner::class)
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
    private val signedAtMs = 1_765_000_000_000L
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
        return EvmCancel.build(sepolia, 0, from, send.sendId, attempts, emptyList(), fast, BigInteger.valueOf(21_000), balance) to attempts.single()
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
        stored: StoredCancel? = null,
        storedCopy: EvmCancelCopy? = null,
        broadcastStored: suspend (StoredCancel) -> String = { error("No stored cancel.") },
        confirmed: () -> Long = { 41 },
    ) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    EvmCancelFlow(
                        start = cancel,
                        least = ReplacementFee.evmMinimum(listOf(first)),
                        copyOf = { evmCancelCopyOf(it, first, "PulsarNova", "PulsarNova #5", null) },
                        fingerprint = 0x12345678L,
                        broadcast = {
                            broadcasts.incrementAndGet()
                            network()
                        },
                        confirmedNonce = { confirmed() },
                        attempts = store,
                        explorerUrl = { null },
                        onExplorer = {},
                        onLeave = onLeave,
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                        newRequestId = { requestId.copyOf() },
                        stored = stored,
                        storedCopy = storedCopy,
                        broadcastStored = broadcastStored,
                    )
                }
            }
        }
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** The cancel Lensly signed with the send: nonce 41 at 14 gwei and a 2 gwei tip, 21,000 gas, read at [signedAtMs]. */
    private val presigned = PreparedSend(
        sepolia, 0, from, from, BigInteger.ZERO, 41, BigInteger.valueOf(21_000), BigInteger.valueOf(14_000_000_000L), BigInteger.valueOf(2_000_000_000L),
        BigInteger.TEN.pow(18), sendId = send.sendId,
    )

    /** The send stored as its only attempt with the cancel Lensly signed with it, and that cancel as Lumio reads it back from the store. */
    private fun storedSendWithItsCancel(): Pair<SendAttempt, StoredCancel> {
        val signature = TxSigner.signatureOf(presigned.payload, EvmSigned(presigned.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))
        val signed = EvmSignedCancel(presigned, signature, checkNotNull(presigned.tx.encodeSigned(signature)), signedAtMs)
        runBlocking { store.recordEvmBroadcast(send, "0x" + "11".repeat(32), cancel = signed) }
        val attempts = runBlocking { store.attempts(send.sendId) }
        return attempts.single() to checkNotNull(EvmCancel.stored(sepolia, 0, from, attempts, emptyList(), BigInteger.valueOf(21_000), BigInteger.TEN.pow(18)))
    }

    /**
     * Shows the flow of the send with its stored cancel, whose fee is low when blocks take [blocksTake] per gas, and sends it through
     * [EvmCancel.sendStored] with the account's confirmed transaction count [confirmed] and the endpoint [network]. It returns the bytes sent.
     */
    private fun showStoredFlow(
        broadcasts: AtomicInteger,
        confirmed: Long = 41,
        blocksTake: BigInteger = BigInteger.valueOf(10_000_000_000L),
        network: (ByteArray) -> String = { raw -> "0x" + Hash.sha3(raw).toHex() },
        confirmedAfter: () -> Long = { confirmed },
        countRead: () -> Long = { confirmed },
        freshFee: EvmFee = EvmFee(BigInteger.valueOf(15_000_000_000L), BigInteger.valueOf(2_000_000_000L)),
    ): Pair<StoredCancel, MutableList<ByteArray>> {
        val (first, stored) = storedSendWithItsCancel()
        val fresh = EvmCancel.build(sepolia, 0, from, send.sendId, listOf(first), emptyList(), freshFee, BigInteger.valueOf(21_000), BigInteger.TEN.pow(18))
        val sent = mutableListOf<ByteArray>()
        showFlow(
            fresh, first, broadcasts,
            stored = stored,
            storedCopy = evmCancelCopyOf(stored.cancel, first, "PulsarNova", "PulsarNova #5", null, stored.signedAtMs, blocksTake),
            broadcastStored = { kept ->
                EvmCancel.sendStored(kept, confirmedNonce = { countRead() }) { raw ->
                    broadcasts.incrementAndGet()
                    sent += raw
                    network(raw)
                }
            },
            confirmed = confirmedAfter,
        )
        return stored to sent
    }

    /** The node's own JSON-RPC refusal of a broadcast, as [app.lumio.evm.EvmReads] passes it on: its words, with the error that names it as the cause. */
    private fun nodeRefusal(words: String) = RpcFailure(RpcFailure.Reason.ERROR, words, ProviderError.JsonRpcError(words))

    /** #2806 T5: Cancel This Send on a stuck send sends the cancel Lensly signed with it at once, as it is, with no trip to Lensly. */
    @Test
    fun aStuckSendsStoredCancelIsSentAtOnceAndStoredAsItsCancel() {
        val broadcasts = AtomicInteger()
        val (stored, sent) = showStoredFlow(broadcasts)
        val at = clockOf(signedAtMs)

        compose.onNodeWithText("Lensly signed this cancel with your send at $at. Lumio sends it the moment you tap.").assertExists()
        compose.onNodeWithText("Set at $at, when Lensly signed it").assertExists()
        compose.onAllNodesWithText("Change Fee").assertCountEquals(0)
        compose.onAllNodesWithText(EvmCancelCopy.LOW_TITLE).assertCountEquals(0)
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, broadcasts.get())
        assertContentEquals(stored.raw, sent.single())
        compose.onAllNodesWithText("Show This Cancel to Lensly").assertCountEquals(0)

        val attempts = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), attempts.map { it.kind })
        val stop = attempts.last()
        assertEquals("0x" + Hash.sha3(stored.raw).toHex(), stop.txid)
        assertEquals(41L, (stop.slot as AttemptSlot.Evm).nonce)
        assertEquals(from, stop.recipient)
        assertEquals(BigInteger.ZERO, stop.amount)
        assertEquals(BigInteger.valueOf(14_000_000_000L), stop.maxFeePerGas)
    }

    /**
     * A send whose nonce a confirmed transaction already uses is not cancelled: the stored cancel is never broadcast, and nothing is stored. The send is
     * no longer pending, so the page never says it is unchanged or that nothing left the account, and offers no new cancel at that nonce.
     */
    @Test
    fun aConfirmedSendsStoredCancelIsNeverSent() {
        val broadcasts = AtomicInteger()
        showStoredFlow(broadcasts, confirmed = 42)

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Send Is No Longer Pending") }
        assertEquals(0, broadcasts.get())
        compose.onNodeWithText("Nonce 41 is already used by a confirmed transaction.").assertExists()
        compose.onNodeWithText(
            "The cancel was not sent. Your send, or another transaction in its place, already confirmed, so nothing is left to cancel.",
        ).assertExists()
        compose.onAllNodesWithText("Your Cancel Was Not Sent").assertCountEquals(0)
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Start the send again", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * #3162: an endpoint that refuses the stored cancel's fixed gas limit says so in its own words, through the failure page. The same bytes are never
     * sent again: Try Again opens the review of a new cancel, signed on Lensly at a gas limit the network takes.
     */
    @Test
    fun aStoredCancelTheEndpointRefusesForItsGasOffersANewCancelOnLensly() {
        val broadcasts = AtomicInteger()
        val refusal = "intrinsic gas too low: gas 21000, minimum needed 21531"
        showStoredFlow(broadcasts, network = { throw nodeRefusal(refusal) })

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Was Not Sent") }
        compose.onNodeWithText(refusal).assertExists()
        compose.onNodeWithText("The cancel changed nothing about your send.").assertExists()
        compose.onNodeWithText("This signed transaction can no longer be sent. Try Again opens a new cancel for Lensly to sign.").assertExists()
        compose.onAllNodesWithText("Start the send again", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Try Again").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Change Fee") }
        assertEquals(1, broadcasts.get())
        compose.onNodeWithText(EvmCancelCopy.NEXT).assertExists()
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Show This Cancel to Lensly").assertExists()
        assertEquals(1, broadcasts.get())
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * #3294: when the fee suggestion has not moved, the cancel this flow plans is the stored cancel's transaction. After the node refused the stored cancel,
     * Try Again never asks Lensly to sign it again (RFC 6979 would give the refused bytes): the new cancel's fee cap is 1 wei higher, and Lumio sends a
     * reply that signs it. The refused bytes stay with the send's attempt.
     */
    @Test
    fun tryAgainAfterTheNodeRefusedTheStoredCancelNeverAsksLenslyForItsTransaction() {
        val broadcasts = AtomicInteger()
        val (stored, sent) = showStoredFlow(
            broadcasts,
            network = { throw nodeRefusal("already known") },
            freshFee = EvmFee(presigned.maxFeePerGas, presigned.maxPriorityFeePerGas),
        )
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Was Not Sent") }
        compose.onNodeWithText("Try Again").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Change Fee") }
        compose.onNodeWithText("Cancel This Send").performClick()
        val next = EvmCancel.unlike(presigned, listOf(stored.raw))
        assertEquals(presigned.maxFeePerGas + BigInteger.ONE, next.maxFeePerGas)
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(next)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, sent.size, "the refused bytes were sent once")
        assertEquals(2, broadcasts.get())
        val attempts = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), attempts.map { it.kind })
        assertEquals(listOf(stored.raw.toHex()), attempts.first().refusedCancels)
    }

    /** #3695: on the real EVM cancel route, a code that is not part of Lensly's reply shows the line and Start Scan Again, which starts the scan again. */
    @Test
    fun aCodeThatIsNotPartOfTheReplyShowsStartScanAgain() {
        val (cancel, first) = cancelOfStoredSend()
        showFlow(cancel, first, AtomicInteger())
        compose.onNodeWithText("Cancel This Send").performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", NotPartScan.REPLY))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        NotPartScan.assertStartScanAgain(compose)
    }

    /**
     * PR #3301 review (lanes A and B, finding 1): the node's refusal of a cancel signed on Lensly in this flow keeps its bytes with the send's attempt as
     * refused, so a cancel planned again after a second refusal never asks Lensly to sign those bytes again.
     */
    @Test
    fun aCancelSignedOnLenslyThatTheNodeRefusesStaysWithTheSendAsRefused() {
        val (cancel, first) = cancelOfStoredSend()
        showFlow(cancel, first, AtomicInteger(), network = { throw nodeRefusal("replacement transaction underpriced") })
        compose.onNodeWithText("Cancel This Send").performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(cancel)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Was Not Sent") }

        val signature = TxSigner.signatureOf(cancel.payload, EvmSigned(cancel.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))
        val raw = checkNotNull(cancel.tx.encodeSigned(signature))
        val refused = refusedCancelsOf(runBlocking { store.attempts(send.sendId) })
        assertContentEquals(raw, refused.single())
        assertEquals(cancel.maxFeePerGas + BigInteger.ONE, EvmCancel.unlike(cancel, refused).maxFeePerGas, "the cancel planned again is never these bytes")
    }

    /** Decision 2026-12-07 (frame presign-low): blocks take more than the stored cap, so the review offers a new cancel signed on Lensly first. */
    @Test
    fun aStoredCancelWhoseFeeIsLowNowOffersANewCancelFirst() {
        val broadcasts = AtomicInteger()
        showStoredFlow(broadcasts, blocksTake = BigInteger.valueOf(16_000_000_000L))
        val at = clockOf(signedAtMs)

        compose.onNodeWithText(EvmCancelCopy.LOW_TITLE).assertExists()
        compose.onNodeWithText(
            "Fees rose since $at. Blocks take about 16 gwei now, above this cancel's 14 gwei, so it can wait too. A new cancel signed on Lensly can pay more.",
        ).assertExists()
        compose.onNodeWithText("Lensly signs a new cancel at today's fee.").assertExists()
        compose.onNodeWithText("Send the Signed Cancel Now").assertExists()
        compose.onNodeWithText("Sign a New Cancel on Lensly").performClick()

        compose.onNodeWithText("Change Fee").assertExists()
        compose.onNodeWithText(EvmCancelCopy.NEXT).assertExists()
        assertEquals(0, broadcasts.get())
    }

    @Test
    fun sendTheSignedCancelNowSendsTheStoredCancelWhoseFeeIsLow() {
        val broadcasts = AtomicInteger()
        val (stored, sent) = showStoredFlow(broadcasts, blocksTake = BigInteger.valueOf(16_000_000_000L))

        compose.onNodeWithText("Send the Signed Cancel Now").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertContentEquals(stored.raw, sent.single())
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    @Test
    fun readingTheReplySendsTheCancelAtOnceAndStoresItAsTheSendsCancel() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, first, broadcasts)

        compose.onNodeWithText("Cancel Your 0.25 ETH Send?").assertExists()
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Show This Cancel to Lensly").assertExists()
        compose.onNodeWithText("Lensly shows: send 0 ETH back to this account (${addressLineText(from)}), nonce 41, max fee 0.000294 ETH.").assertExists()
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
        // Stored under the hash of the bytes sent, which a real endpoint reports (EvmSend.reportedHashOf), with those bytes for Send Again (#3379).
        val raw = checkNotNull(cancel.tx.encodeSigned(TxSigner.signatureOf(cancel.payload, EvmSigned(cancel.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))))
        assertEquals(listOf("0x" + Hash.sha3(raw).toHex(), raw.toHex()), listOf(stop.txid, stop.raw))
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
        compose.onNodeWithText("Lensly shows: send 0 ETH back to this account (${addressLineText(from)}), nonce 41, max fee 0.00042 ETH.").assertExists()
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

    /** Closes the fee sheet with Back, which applies a valid edit, as on the send's review. */
    private fun closeSheet() {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /**
     * #2805 T5 (Decision 2026-12-10): the cancel's fee sheet refuses a fee below the replacement minimum over the send, 2.64 gwei for the fee cap and
     * 1.1 gwei for the priority fee of a send at 2.4 and 1 gwei, under each field. Closing the sheet keeps the cancel's fee of 14 gwei.
     */
    @Test
    fun aTypedFeeBelowTheReplacementMinimumIsRefusedInTheCancelsFeeSheet() {
        val (cancel, first) = cancelOfStoredSend()
        showFlow(cancel, first, AtomicInteger())

        compose.onNodeWithText("Change Fee").performClick()
        compose.onNodeWithText("Advanced").performClick()
        compose.onNode(hasSetTextAction() and hasText("2")).performTextReplacement("1")
        compose.onNode(hasSetTextAction() and hasText("14")).performTextReplacement("2.6")
        compose.waitForIdle()
        compose.onNodeWithText("Must be at least 2.64 gwei to replace your pending send.").assertExists()
        compose.onNodeWithText("Must be at least 1.1 gwei to replace your pending send.").assertExists()
        closeSheet()

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Lensly shows: send 0 ETH back to this account (${addressLineText(from)}), nonce 41, max fee 0.000294 ETH.").assertExists()
    }

    /**
     * #2805 T5 (Decision 2026-12-10): the Slow stop of the cancel (13 gwei, priority fee 1 gwei) is below the replacement minimum, so the slider does
     * not offer it; its lowest stop is Normal, the cancel's own fee of 14 gwei.
     */
    @Test
    fun theCancelsFeeSheetOffersNoStopBelowTheReplacementMinimum() {
        val (cancel, first) = cancelOfStoredSend()
        showFlow(cancel, first, AtomicInteger())

        compose.onNodeWithText("Change Fee").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Fast").assertExists()
        compose.onAllNodesWithText("Slow").assertCountEquals(0)
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        closeSheet()

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Lensly shows: send 0 ETH back to this account (${addressLineText(from)}), nonce 41, max fee 0.000294 ETH.").assertExists()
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
        compose.onNodeWithText("Lensly shows: send 0 ETH back to this account (${addressLineText(from)}), nonce 41, max fee 0.000063 ETH.").assertExists()
        assertEquals(0, broadcasts.get())
    }

    /**
     * A cancel the network did not take says so, and that it changed nothing about the send: never "Your 0 ETH is still in" (#2805, #3175). The send
     * may have confirmed while the cancel was signed, so the page never says that nothing left the account or that the send is unchanged (#3153).
     */
    @Test
    fun aCancelTheNetworkDidNotTakeSaysItChangedNothing() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, first, broadcasts, network = { throw IllegalArgumentException("replacement transaction underpriced") })

        compose.onNodeWithText("Cancel This Send").performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(cancel)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Was Not Sent") }
        assertEquals(1, broadcasts.get())
        compose.onNodeWithText("The cancel changed nothing about your send.").assertExists()
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Nothing Left Your Account").assertCountEquals(0)
        compose.onAllNodesWithText("is still in", substring = true).assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /** The page of a send whose nonce a confirmed transaction uses (#3173): no word says the send is unchanged or pending, and no Try Again. */
    private fun assertNonceUsedPage() {
        compose.onNodeWithText("Nonce 41 is already used by a confirmed transaction.").assertExists()
        compose.onNodeWithText(
            "The cancel was not sent. Your send, or another transaction in its place, already confirmed, so nothing is left to cancel.",
        ).assertExists()
        compose.onAllNodesWithText("Your Cancel Was Not Sent").assertCountEquals(0)
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
    }

    /**
     * #3175: the send confirms before its cancel, signed on Lensly (flow A), reaches the network, and the endpoint refuses the cancel for its nonce. The
     * confirmed transaction count is above the nonce, so the page says the send is no longer pending, never that it is unchanged, and offers no new
     * cancel at that nonce.
     */
    @Test
    fun aCancelRefusedAfterTheSendConfirmedSaysTheSendIsNoLongerPending() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, first, broadcasts, network = { throw RpcFailure(RpcFailure.Reason.ERROR, "nonce too low: next nonce 42, tx nonce 41") }, confirmed = { 42 })

        compose.onNodeWithText("Cancel This Send").performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(cancel)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Send Is No Longer Pending") || shown("Your Cancel Was Not Sent") }
        assertEquals(1, broadcasts.get())
        assertNonceUsedPage()
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * #3175: after an unknown outcome the cancel itself may be what confirmed in the send's nonce, so the page never says the cancel was not sent, even
     * when the confirmed count is above the nonce.
     */
    @Test
    fun aCancelWithAnUnknownOutcomeNeverSaysItWasNotSent() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(cancel, first, broadcasts, network = { throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.", ProviderError.Transient()) }, confirmed = { 42 })

        compose.onNodeWithText("Cancel This Send").performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(cancel)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("We Couldn't Confirm It Was Sent") || shown("Your Send Is No Longer Pending") }
        compose.onAllNodesWithText("Your Send Is No Longer Pending").assertCountEquals(0)
        compose.onAllNodesWithText("The cancel was not sent", substring = true).assertCountEquals(0)
        // #3766: the body names the account with its full address after its name, in the address face.
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("may have left", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val body = layouts.single().layoutInput.text
        val run = groupAddress(from)
        assertTrue(body.text.contains("may have left ${isolated("PulsarNova")} ($run)."), "The cancel's body does not name the account with its address: ${body.text}")
        val start = body.text.indexOf(run)
        assertEquals(
            ClearAirType.address.fontFamily,
            body.spanStyles.lastOrNull { it.start <= start && it.end >= start + run.length }?.item?.fontFamily,
            "The account's address in the cancel's body is not in the address face.",
        )
    }

    @Test
    fun theReviewSetsTheAccountsAddressInTheAddressFace() {
        val (cancel, first) = cancelOfStoredSend()
        showFlow(cancel, first, AtomicInteger())

        for (words in listOf("), your own address", "You pay only the cancel's fee")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val text = layouts.single().layoutInput.text
            val run = groupAddress(from)
            val start = text.text.indexOf(run)
            assertEquals(
                ClearAirType.address.fontFamily,
                text.spanStyles.lastOrNull { start >= 0 && it.start <= start && it.end >= start + run.length }?.item?.fontFamily,
                "The account's address is not in the address face: ${text.text}",
            )
        }
    }

    /**
     * #3175: the send confirms after Lumio read its nonce unused and before the stored cancel reaches the endpoint, which refuses it. The confirmed count
     * read after the refusal is above the nonce, so the nonce-used page shows, and Try Again never opens a new cancel at that nonce.
     */
    @Test
    fun aStoredCancelRefusedAfterTheSendConfirmedSaysTheSendIsNoLongerPending() {
        val broadcasts = AtomicInteger()
        showStoredFlow(broadcasts, network = { throw nodeRefusal("nonce too low: next nonce 42, tx nonce 41") }, confirmedAfter = { 42 })

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Send Is No Longer Pending") || shown("Your Cancel Was Not Sent") }
        assertEquals(1, broadcasts.get())
        assertNonceUsedPage()
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * #3175: after a refusal, a confirmed count that cannot be read cannot show that the send is still pending, so the page never says it is unchanged
     * or that nothing left the account.
     */
    @Test
    fun aCancelRefusedWhenTheCountCannotBeReadNeverSaysTheSendIsUnchanged() {
        val (cancel, first) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        showFlow(
            cancel, first, broadcasts,
            network = { throw RpcFailure(RpcFailure.Reason.ERROR, "nonce too low: next nonce 42, tx nonce 41") },
            confirmed = { throw IOException("The count could not be read.") },
        )

        compose.onNodeWithText("Cancel This Send").performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(cancel)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Was Not Sent") || shown("Nothing Left Your Account") }
        compose.onNodeWithText("Your Cancel Was Not Sent").assertExists()
        compose.onNodeWithText("The cancel changed nothing about your send.").assertExists()
        compose.onAllNodesWithText("Nothing Left Your Account").assertCountEquals(0)
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
    }

    /** #3174: a stored cancel the endpoint refused is dropped from the send's attempt, so Cancel, opened again, runs a new cancel signed on Lensly. */
    @Test
    fun aStoredCancelTheEndpointRefusedIsNotOfferedAgain() {
        val broadcasts = AtomicInteger()
        showStoredFlow(broadcasts, network = { throw nodeRefusal("intrinsic gas too low: gas 21000, minimum needed 21531") })

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        val attempts = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND), attempts.map { it.kind })
        assertEquals("0x" + "11".repeat(32), attempts.single().txid)
        assertNull(attempts.single().presignedCancel)
        assertNull(EvmCancel.stored(sepolia, 0, from, attempts, emptyList(), BigInteger.valueOf(21_000), BigInteger.TEN.pow(18)))
    }

    /** #3174: an endpoint that could not be reached refused nothing, so Try Again keeps the same bytes and Cancel still offers them when opened again. */
    @Test
    fun aStoredCancelThatDidNotReachTheEndpointIsOfferedAgain() {
        val broadcasts = AtomicInteger()
        showStoredFlow(broadcasts, network = { throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.") })

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        assertEquals(1, broadcasts.get())
        val attempts = runBlocking { store.attempts(send.sendId) }
        assertNotNull(attempts.single().presignedCancel)
        assertNotNull(EvmCancel.stored(sepolia, 0, from, attempts, emptyList(), BigInteger.valueOf(21_000), BigInteger.TEN.pow(18)))
    }

    /** After a failure that says nothing final about the stored cancel's bytes, Try Again keeps them, and Cancel still offers them when opened again. */
    /**
     * The stored cancel's bytes stay with the send and Try Again stays offered. After a try with an unknown outcome ([mayHaveLeft]) the network may hold
     * the cancel, so it is also stored as the send's CANCEL attempt (#3409), and a new cancel then pays above it in place of offering the stored one.
     */
    private fun assertStoredCancelKept(mayHaveLeft: Boolean = false) {
        compose.onAllNodesWithText("This signed transaction can no longer be sent", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Try Again").assertExists()
        val attempts = runBlocking { store.attempts(send.sendId) }
        val kept = assertNotNull(attempts.first().presignedCancel)
        if (mayHaveLeft) {
            assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), attempts.map { it.kind })
            assertEquals(listOf("0x" + Hash.sha3(Numeric.hexStringToByteArray(kept.raw)).toHex(), kept.raw), listOf(attempts[1].txid, attempts[1].raw))
        } else {
            assertEquals(listOf(AttemptKind.SEND), attempts.map { it.kind })
            assertNotNull(EvmCancel.stored(sepolia, 0, from, attempts, emptyList(), BigInteger.valueOf(21_000), BigInteger.TEN.pow(18)))
        }
    }

    /**
     * PR #3172 review: a JSON-RPC error answered to the read of the confirmed count, before any broadcast, sends nothing, so it is no refusal of the
     * stored cancel's bytes: they are kept.
     */
    @Test
    fun aStoredCancelWhoseCountReadFailsIsKept() {
        val broadcasts = AtomicInteger()
        showStoredFlow(broadcasts, countRead = { throw nodeRefusal("header not found") })

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        assertEquals(0, broadcasts.get())
        assertStoredCancelKept()
    }

    /** PR #3172 review: a count read that times out before any broadcast sent nothing, so the page never says the cancel may have been sent. */
    @Test
    fun aStoredCancelWhoseCountReadTimesOutSaysItWasNotSent() {
        val broadcasts = AtomicInteger()
        showStoredFlow(broadcasts, countRead = { throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.", ProviderError.Transient()) })

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        assertEquals(0, broadcasts.get())
        compose.onNodeWithText("Your Cancel Was Not Sent").assertExists()
        compose.onAllNodesWithText("We Couldn't Confirm It Was Sent").assertCountEquals(0)
        assertStoredCancelKept()
    }

    /** PR #3172 review: a provider that refuses the request (HTTP 403, a rejected key) says nothing about the stored cancel's bytes: they are kept. */
    @Test
    fun aStoredCancelTheProviderRefusesIsKept() {
        val broadcasts = AtomicInteger()
        val rejected = "The provider rejected the request."
        showStoredFlow(broadcasts, network = { throw RpcFailure(RpcFailure.Reason.ERROR, rejected, ProviderError.Fatal(rejected)) })

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        assertEquals(1, broadcasts.get())
        assertStoredCancelKept()
    }

    /** PR #3172 review: no RPC address that serves the chain says nothing about the stored cancel's bytes: they are kept. */
    @Test
    fun aStoredCancelNoAddressServesIsKept() {
        val broadcasts = AtomicInteger()
        showStoredFlow(broadcasts, network = { throw ProviderError.Unsupported().toRpcFailure() })

        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        assertStoredCancelKept()
    }

    /** PR #3172 review: after an unknown outcome the network may hold the stored cancel, so a later refusal of the same bytes never drops them. */
    @Test
    fun aStoredCancelRefusedAfterAnUnknownOutcomeIsKept() {
        val broadcasts = AtomicInteger()
        val refusal = "nonce too low: next nonce 42, tx nonce 41"
        showStoredFlow(broadcasts, network = {
            if (broadcasts.get() == 1) throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.", ProviderError.Transient())
            throw nodeRefusal(refusal)
        })

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        compose.onNodeWithText("Try Again").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(refusal) }
        assertEquals(2, broadcasts.get())
        assertStoredCancelKept(mayHaveLeft = true)
    }

    /**
     * PR #3172 review: after an unknown outcome the stored cancel itself may be what confirmed in the send's nonce, so a later try that finds the nonce
     * used never says the cancel was not sent, and keeps the stored cancel.
     */
    @Test
    fun aStoredCancelWithAnUnknownOutcomeNeverSaysItWasNotSent() {
        val broadcasts = AtomicInteger()
        val reads = AtomicInteger()
        showStoredFlow(
            broadcasts,
            countRead = { if (reads.incrementAndGet() == 1) 41 else 42 },
            network = { throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.", ProviderError.Transient()) },
        )

        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        compose.onNodeWithText("Try Again").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Send Is No Longer Pending") || reads.get() == 2 && shown("Try Again") }
        assertEquals(1, broadcasts.get())
        compose.onAllNodesWithText("Your Send Is No Longer Pending").assertCountEquals(0)
        compose.onAllNodesWithText("The cancel was not sent", substring = true).assertCountEquals(0)
        assertStoredCancelKept(mayHaveLeft = true)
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
