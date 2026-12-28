package app.lumio.send.solana

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.DebugBtcFixture
import app.airvault.chains.solana.signer.SolSignResponse
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaPriorityFee
import app.lensly.core.ur.SolSignatureEncoder
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.CborRobolectricRunner
import app.lumio.NotPartScan
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.data.tx.recordBroadcast
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.send.FAILED_AFTER_UNKNOWN
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SendAccountName
import app.lumio.ui.kit.addressLineText
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.SolanaCancelCopy
import app.lumio.ui.send.namedWithAddress
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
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
 * The cancel flow of a pending Solana send (#2805 T3), with Lensly's reply signed here by a test key and a fake network: the review shows the send and the
 * cancel's nonce account, Show This Cancel to Lensly leads to the scan, and reading the whole reply broadcasts the cancel at once, once, with no step to
 * tap, stores it as the send's CANCEL attempt in the same nonce, and shows Your Cancel Is on Its Way. A reply that signs anything but the cancel is never
 * sent, and the network's refusal of a nonce that has moved says the send is no longer pending, with no Try Again.
 */
@RunWith(CborRobolectricRunner::class)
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

    private fun planOf(priority: Boolean, price: Long = SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT): SolanaSendPlan {
        val attempts = runBlocking { store.attempts(send.sendId) }
        return SolanaCancel.plan(SOLANA_DEVNET, account, attempts, balance, nonceValue, priority, requestId.copyOf(), price)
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
                        planAt = { on, price -> planOf(on, price) },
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

    /** #3695: on the real Solana cancel route, a code that is not part of Lensly's reply shows the line and Start Scan Again, which starts the scan again. */
    @Test
    fun aCodeThatIsNotPartOfTheReplyShowsStartScanAgain() {
        showFlow(cancelOfStoredSend(), AtomicInteger())
        scanReply(NotPartScan.REPLY)
        NotPartScan.assertStartScanAgain(compose)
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
        // Stored under the signature of its bytes, with the bytes, so Pending Send can send them again (#3422).
        assertEquals(fr.acinq.bitcoin.Base58.encode(signOf(cancel.message)), stop.txid)
        assertEquals(app.lensly.core.solana.SolanaTransaction.signed(listOf(signOf(cancel.message)), cancel.message).toHex(), stop.raw)
        assertEquals(stored.first().slot, stop.slot, "the cancel holds the send's nonce value")
        assertEquals(account.address, stop.recipient)
        assertEquals(BigInteger.ZERO, stop.amount)
    }

    @Test
    fun anUnknownOutcomePageShowsTheAddressWithTheAccountName() {
        val cancel = cancelOfStoredSend()
        showFlow(cancel, AtomicInteger(), network = { throw ProviderError.Unreadable("The answer does not have the documented shape.") })

        scanReply(replySigning(cancel.message))

        compose.waitUntil(timeoutMillis = 10_000) { shown("We Couldn't Confirm It Was Sent") }
        compose.onNodeWithText("may have left ${namedWithAddress("Sol 0", account.address)}.", substring = true).assertExists()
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
     * PR #3301 review (lanes A and B, finding 1): the node's own refusal of a cancel signed on Lensly keeps its bytes with the send, so the cancel opened
     * again starts 1 micro-lamport per unit above it, never at the refused message.
     */
    @Test
    fun theNodesRefusalOfACancelSignedOnLenslyStaysWithTheSend() {
        val cancel = cancelOfStoredSend()
        showFlow(cancel, AtomicInteger(), network = { throw ProviderError.JsonRpcError("Transaction simulation failed") })

        scanReply(replySigning(cancel.message))

        compose.waitUntil(timeoutMillis = 10_000) { shown("Try Again") }
        val refused = refusedCancelsOf(runBlocking { store.attempts(send.sendId) }).mapNotNull(SolanaCancel::messageOf)
        assertContentEquals(cancel.message, refused.single())
        assertEquals(SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT + 1, SolanaCancel.startPrice(refused) { on, price -> planOf(on, price) })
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

    private fun signOf(message: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, privateKey)
        update(message, 0, message.size)
        generateSignature()
    }

    /**
     * The send stored as its first attempt with the cancel Lensly signed with it (#2806), read back from the store as Cancel reads it, and the review's
     * words for that cancel.
     */
    private fun storedCancelOfStoredSend(priority: Boolean = true): Pair<SolanaSignedCancel, SolanaCancelCopy> {
        val presigned = checkNotNull(SolanaCancel.presigned(send, signsCancel = true, replacing = false))
        // Lumio asks Lensly for a cancel with the Priority Fee on; one with it off is built by hand, as stored() reads it too.
        val plan = if (priority) presigned else SolanaSendPlan(
            network = SOLANA_DEVNET, account = account, recipient = key, lamports = 0L, feeLamports = presigned.feeLamports, blockhash = nonceValue,
            requestId = send.requestId, message = SolanaNonce.cancelMessage(key, nonceValue, priority = false), sendId = send.sendId,
        )
        val answer = UR(SolSignResponse.UR_TYPE, SolSignResponse.cbor(send.requestId, signOf(send.message), signOf(plan.message)))
        val kept = checkNotNull(SolanaCancel.signedCancel(plan, answer, 0L))
        runBlocking { store.recordSolanaBroadcast(send, setup = false, txid = "S".repeat(87), shown = SolanaAssets.native, presigned = kept) }
        val attempts = runBlocking { store.attempts(send.sendId) }
        val stored = assertNotNull(SolanaCancel.stored(SOLANA_DEVNET, account, attempts, nonceValue), "the stored cancel reads back from the send's attempt")
        return stored to SolanaCancel.copyOf(stored.send.plan, attempts, SendAccountName("Sol 0", "Sol 0"), null, "Solana Devnet", stored.signedAtMs)
    }

    /** The cancel flow of the send with its stored cancel [stored], sent through [network]; flow A broadcasts through [flowA]. */
    private fun storedFlow(stored: SolanaSignedCancel, copy: SolanaCancelCopy, network: () -> String, flowA: AtomicInteger = AtomicInteger()) {
        val attempts = runBlocking { store.attempts(send.sendId) }
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SolanaCancelFlow(
                        start = planOf(true),
                        planAt = { on, price -> planOf(on, price) },
                        copyOf = { SolanaCancel.copyOf(it, attempts, SendAccountName("Sol 0", "Sol 0"), null, "Solana Devnet") },
                        broadcast = {
                            flowA.incrementAndGet()
                            signature
                        },
                        attempts = store,
                        onExplorer = {},
                        onLeave = {},
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                        stored = stored,
                        storedCopy = copy,
                        broadcastStored = { network() },
                    )
                }
            }
        }
    }

    /** #2806 T6: Cancel This Send sends the cancel Lensly signed with the send at once, with no Lensly trip, and stores it as the send's CANCEL attempt. */
    @Test
    fun cancelThisSendSendsTheStoredCancelAtOnce() {
        val (stored, copy) = storedCancelOfStoredSend()
        val broadcasts = AtomicInteger()
        storedFlow(stored, copy, network = { broadcasts.incrementAndGet(); signature })

        compose.onNodeWithText("Lensly signed this cancel with your send at", substring = true).assertExists()
        compose.onNodeWithText("Set at", substring = true).assertExists()
        compose.onAllNodesWithText("Change Fee").assertCountEquals(0)
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        compose.onAllNodesWithText("Show This Cancel to Lensly").assertCountEquals(0)
        assertEquals(1, broadcasts.get())
        val kept = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), kept.map { it.kind })
        assertEquals(stored.send.signature, kept.last().txid)
        assertEquals(stored.send.raw.toHex(), kept.last().raw)
        assertEquals(kept.first().slot, kept.last().slot, "the cancel holds the send's nonce value")
    }

    /** #2806 T6: the node's own refusal of the stored bytes drops them from the send's attempt, and Try Again opens a new cancel for Lensly to sign. */
    @Test
    fun theNodesRefusalDropsTheStoredCancelAndTryAgainSignsANewOne() {
        val (stored, copy) = storedCancelOfStoredSend()
        val flowA = AtomicInteger()
        storedFlow(stored, copy, network = { throw ProviderError.JsonRpcError("The endpoint returned a JSON-RPC error.") }, flowA = flowA)
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        compose.onNodeWithText(EvmCancelCopy.START_NEW, substring = true).assertExists()
        compose.waitUntil(timeoutMillis = 10_000) { runBlocking { store.attempts(send.sendId) }.single().presignedCancel == null }
        compose.onNodeWithText("Try Again").performClick()
        compose.onNodeWithText("Change Fee").assertExists()
        assertEquals(0, flowA.get())
        // The new cancel is Lensly's to sign: 1 micro-lamport per unit above the refused one, so its bytes differ (Decision 2026-12-10).
        scanReply(replySigning(planOf(true, SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT + 1).message))

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, flowA.get())
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /** A refused stored cancel with no priority fee: no new cancel can differ in its price, so the page offers no Try Again (Decision 2026-12-10). */
    @Test
    fun aRefusedStoredCancelWithNoPriorityFeeOffersNoTryAgain() {
        val (stored, copy) = storedCancelOfStoredSend(priority = false)
        val flowA = AtomicInteger()
        storedFlow(stored, copy, network = { throw ProviderError.JsonRpcError("The endpoint returned a JSON-RPC error.") }, flowA = flowA)
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
        compose.onAllNodesWithText(EvmCancelCopy.START_NEW, substring = true).assertCountEquals(0)
        compose.onNodeWithText(SolanaCancel.OPEN_CANCEL_AGAIN, substring = true).assertExists()
        compose.onNodeWithText("Back to", substring = true).performClick()
        assertEquals(0, flowA.get())
    }

    /**
     * DeepSeek lane A, #3291: Lensly's Ed25519 signature is deterministic, so a new cancel with the refused cancel's message would be the same refused
     * transaction. After the node's refusal, Try Again never asks Lensly for the refused bytes: a reply that signs them is not the new cancel's signature.
     */
    @Test
    fun tryAgainAfterTheNodesRefusalNeverAsksLenslyForTheRefusedBytes() {
        val (stored, copy) = storedCancelOfStoredSend()
        val flowA = AtomicInteger()
        storedFlow(stored, copy, network = { throw ProviderError.JsonRpcError("The endpoint returned a JSON-RPC error.") }, flowA = flowA)
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        compose.onNodeWithText("Try Again").performClick()

        scanReply(replySigning(stored.send.plan.message))

        compose.waitUntil(timeoutMillis = 10_000) { shown("This signature does not match the account.") || shown("Your Cancel Is on Its Way") }
        assertEquals(0, flowA.get(), "the refused bytes are never sent again as a new cancel")
        compose.onNodeWithText("This signature does not match the account.", substring = true).assertExists()
    }

    /** A failure that says nothing about the bytes (the endpoint could not be reached) keeps the stored cancel, and Try Again sends the same bytes again. */
    @Test
    fun aFailureThatSaysNothingAboutTheBytesKeepsTheStoredCancel() {
        val (stored, copy) = storedCancelOfStoredSend()
        val tries = AtomicInteger()
        storedFlow(stored, copy, network = {
            if (tries.incrementAndGet() == 1) throw ProviderError.Transient(app.lumio.data.provider.NotSent("no network"))
            signature
        })
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { tries.get() == 1 && shown("Try Again") }
        assertNotNull(runBlocking { store.attempts(send.sendId) }.single().presignedCancel, "the stored cancel is kept")
        compose.onNodeWithText("Try Again").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(2, tries.get())
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * #3422: a stored cancel whose broadcast had an unknown outcome may be on the network, so it is stored as the send's CANCEL attempt with its bytes,
     * and Try Again of the same bytes keeps that one attempt.
     */
    @Test
    fun aStoredCancelWithAnUnknownOutcomeIsStoredOnceWithItsBytes() {
        val (stored, copy) = storedCancelOfStoredSend()
        val tries = AtomicInteger()
        storedFlow(stored, copy, network = {
            if (tries.incrementAndGet() == 1) throw ProviderError.Transient(java.io.IOException("timeout"))
            stored.send.signature
        })
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { tries.get() == 1 && shown("Try Again") }
        val unknown = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), unknown.map { it.kind })
        assertEquals(stored.send.signature, unknown.last().txid)
        assertEquals(stored.send.raw.toHex(), unknown.last().raw)
        compose.onNodeWithText("Try Again").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(2, tries.get())
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /** The stored cancel refused over its moved nonce says the send is no longer pending, as flow A does, with no Try Again. */
    @Test
    fun theStoredCancelRefusedOverAMovedNonceSaysTheSendIsNoLongerPending() {
        val (stored, copy) = storedCancelOfStoredSend()
        storedFlow(stored, copy, network = { throw ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE) })
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Send Is No Longer Pending") }
        compose.onNodeWithText(SolanaCancel.NONCE_USED).assertExists()
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
    }
}
