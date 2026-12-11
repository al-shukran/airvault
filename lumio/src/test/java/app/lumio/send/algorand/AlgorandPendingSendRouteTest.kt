package app.lumio.send.algorand

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.performScrollTo
import app.lumio.pair.PairAddressBooks
import kotlin.test.assertFalse
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.algorandMainnet
import app.airvault.chains.algorand.bytesToSign
import app.airvault.core.model.AccountId
import app.airvault.core.model.Curve
import app.lensly.DebugBtcFixture
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingAccount
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.app.export.accountSteps
import app.lensly.app.export.keyExport
import app.lensly.app.testVaultGate
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.ur.AlgoSignatureEncoder
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.createFirstVault
import app.lumio.data.MonotonicClock
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.Http
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.provider.algorand.ALGORAND_TESTNET as TESTNET
import app.lumio.data.provider.algorand.AlgorandAlgod
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.recordBroadcast
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lensly.core.wallet.toHex
import app.lumio.SEND_AGAIN_FAILED
import app.lumio.SENT_AGAIN
import app.lumio.data.provider.AlgorandPendingInfo
import app.lumio.data.provider.ProviderError
import app.lumio.transactions.AlgorandPendingSend
import app.lumio.transactions.EvmPendingSend
import java.util.concurrent.CopyOnWriteArrayList
import org.robolectric.shadows.ShadowToast
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Pending Send and Replace Send of an Algorand send (#2764 T6), against a local algod and a real open vault: the page shows the send's attempts while
 * none has confirmed and the network has not passed their last valid round; a send with no lease offers neither cancel nor replacement; a send the
 * network reads as confirmed is never shown pending, and shows its outcome once the history holds the attempt; and Replace Send places the
 * replacement in the send's lease at the cancel's fee, stores it as the send's REPLACE attempt, and never stays on "Reading the network".
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class AlgorandPendingSendRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val schedulerScope = CoroutineScope(SupervisorJob())
    private val posts = AtomicInteger()

    // What the local algod answers now. A test changes them before it shows a route.
    @Volatile private var sendConfirmed = false

    @Volatile private var cancelConfirmed = false

    // The pool no longer holds the send, and the indexer does not know it yet.
    @Volatile private var sendUnheld = false

    @Volatile private var round = ROUND

    @Volatile private var paramsDown = false

    // No provider's pool holds any transaction (#3422); the pool's error of a transaction it holds; the ID a broadcast is answered with, else its own.
    @Volatile private var unseen = false

    @Volatile private var poolError = ""

    @Volatile private var reportedTxid: String? = null

    private val posted = CopyOnWriteArrayList<ByteArray>()

    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val signer: ByteArray = privateKey.generatePublicKey().encoded
    private val address = AlgoAddress.encode(signer)
    private val recipient = ByteArray(32) { 0x42 }
    private val requestId = ByteArray(16) { 7 }
    private val sendTxid = "S".repeat(52)
    private val cancelTxid = "C".repeat(52)
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = java.util.Base64.getDecoder().decode(GENESIS_HASH),
        lastRound = ROUND,
        feePerByte = 0L,
        minFee = 1_000L,
    )
    private val funds = AlgorandFunds(BigInteger.valueOf(BALANCE), params)
    private val database by lazy { LumioDatabase.open(ApplicationProvider.getApplicationContext(), File(tmp.root, "lumio.db")) }
    private val gate: VaultGate by lazy {
        testVaultGate(Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF), attach = { LumioVault(it, database) })
    }

    @Before
    fun start() {
        server.dispatcher = algod()
        server.start()
        goOnline()
        DebugBtcFixture.take()
    }

    @After
    fun stop() {
        DebugBtcFixture.take()
        schedulerScope.cancel()
        server.close()
        database.close()
    }

    @Test
    fun aPendingSendWithALeaseShowsItsAttemptsWithCancelAndReplace() {
        val opened = openVaultWithPendingSend()
        showPending(opened)

        awaitText("Sending 5 ALGO")
        val lastValid = slotOf(opened).lastValid
        awaitText("It can confirm until round ${AlgorandPendingSend.roundText(lastValid)}, about", substring = true)
        compose.onNodeWithText(AlgorandPendingSend.untilLine(lastValid)).assertExists()
        compose.onNodeWithText("Pending").assertExists()
        compose.onNodeWithText("Cancel This Send").assertExists()
        compose.onNodeWithText("Replace Send").assertExists()
    }

    /** Frame pend-algo-nolease: a send made before Lumio added a lease can be neither cancelled nor replaced (#2797 T4). */
    @Test
    fun aPendingSendWithNoLeaseOffersNoCancelAndNoReplace() {
        val opened = openVaultWithPendingSend(lease = false)
        showPending(opened)

        awaitText(AlgorandPendingSend.NO_LEASE, substring = true)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onAllNodesWithText("Replace Send").assertCountEquals(0)
        compose.onNodeWithText("Close").assertExists()
    }

    /** The network reads the send as confirmed, and the history does not hold it yet: the page never shows an attempt as pending. */
    @Test
    fun aSendTheNetworkReadsAsConfirmedIsNeverShownPending() {
        val opened = openVaultWithPendingSend()
        sendConfirmed = true
        val refreshes = AtomicInteger()
        showPending(opened) { _, _, _ -> refreshes.incrementAndGet() }

        awaitText(EvmCancelCopy.USED_HEADING)
        compose.onNodeWithText(AlgorandCancel.CONFIRMED).assertExists()
        assertEquals(1, refreshes.get(), "the history is read again before the page says the send is no longer pending")
        compose.onAllNodesWithText("Pending").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
    }

    /**
     * The sent screen's watch saw the send confirm and wrote its row with no round; the pool no longer holds it and the indexer does not know it yet. The
     * page never shows the send as pending, with Cancel This Send and Replace Send.
     */
    @Test
    fun aSendLumioRecordedConfirmedIsNeverShownPending() {
        val opened = openVaultWithPendingSend()
        sendUnheld = true
        runBlocking { opened.vault.txs.put(listOf(confirmedRow(sendTxid, fee = 1_000L).copy(blockNumber = null, confirmations = 0L))) }
        val refreshes = AtomicInteger()
        showPending(opened) { _, _, _ -> refreshes.incrementAndGet() }

        awaitText(EvmCancelCopy.USED_HEADING)
        compose.onNodeWithText(AlgorandCancel.CONFIRMED).assertExists()
        assertEquals(1, refreshes.get(), "the history is read again for the round before the page says the send is no longer pending")
        compose.onAllNodesWithText("Pending").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onAllNodesWithText("Replace Send").assertCountEquals(0)
    }

    /** The cancel confirmed: the history read the page asks for holds it, so the page shows the outcome with the fee the history says it paid. */
    @Test
    fun aConfirmedCancelShowsTheOutcomeOnceTheHistoryHoldsIt() {
        val opened = openVaultWithPendingSend(withCancel = true)
        cancelConfirmed = true
        showPending(opened) { vault, _, _ -> vault.txs.put(listOf(confirmedRow(cancelTxid, fee = 2_000L))) }

        awaitText("Send Cancelled")
        awaitText("The cancel cost 0.002 ALGO.", substring = true)
        compose.onNodeWithText("In round ${AlgorandPendingSend.roundText(CONFIRMED_ROUND)} at", substring = true).assertExists()
        compose.onAllNodesWithText("Pending").assertCountEquals(0)
    }

    /** The network has passed the send's last valid round with no attempt known to have confirmed: the page says none can confirm from now on. */
    @Test
    fun aSendPastItsLastValidRoundIsNoLongerPending() {
        val opened = openVaultWithPendingSend()
        round = slotOf(opened).lastValid
        showPending(opened)

        awaitText(AlgorandPendingSend.ROUND_PASSED)
        compose.onNodeWithText(AlgorandPendingSend.roundPassed(slotOf(opened).lastValid)).assertExists()
        compose.onAllNodesWithText("Pending").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
    }

    /**
     * #3422: no provider's pool holds the send, its last valid round has not passed and its signed bytes are held: the page says so, keeps Cancel This
     * Send and Replace Send (the lease is unused), and Send Again sends the stored bytes, unchanged, with no trip to Lensly.
     */
    @Test
    fun aSendNoProviderSeesOffersSendAgainOfItsOwnBytes() {
        val opened = openVaultWithPendingSend(withBytes = true)
        unseen = true
        showPending(opened)

        val lastValid = AlgorandPendingSend.roundText(slotOf(opened).lastValid)
        awaitText(
            "None of your providers sees this send now, and it can still confirm until round $lastValid. " +
                "Send Again sends the same signed transaction again.",
        )
        compose.onNodeWithText(EvmPendingSend.NOT_SEEN).assertExists()
        compose.onNodeWithText("Cancel This Send").assertExists()
        compose.onNodeWithText("Replace Send").assertExists()
        compose.onNodeWithText(EvmPendingSend.SEND_AGAIN).performClick()

        compose.waitUntil(timeoutMillis = WAIT_MS) { posted.isNotEmpty() }
        val stored = runBlocking { opened.vault.attempts.attempts(opened.sendId) }.single()
        assertEquals(stored.raw, posted.single().toHex(), "Send Again sends the stored bytes, unchanged")
        compose.waitUntil(timeoutMillis = WAIT_MS) { ShadowToast.getTextOfLatestToast() == SENT_AGAIN }
        assertEquals(1, runBlocking { opened.vault.attempts.attempts(opened.sendId) }.size, "Send Again stores no new attempt")
    }

    /** #3422: without the send's bytes (a send stored before #3422) the page says no provider sees it, and offers no Send Again. */
    @Test
    fun aSendNoProviderSeesWithoutItsBytesOffersNoSendAgain() {
        val opened = openVaultWithPendingSend()
        unseen = true
        showPending(opened)

        val lastValid = AlgorandPendingSend.roundText(slotOf(opened).lastValid)
        awaitText("None of your providers sees this send now, and it can still confirm until round $lastValid.")
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Cancel This Send").assertExists()
    }

    /** #3422: with a cancel out and no provider holding either attempt, the note counts both; the cancel's bytes are not held, so no Send Again. */
    @Test
    fun aSendAndItsCancelNoProviderSeesAreCountedTogether() {
        val opened = openVaultWithPendingSend(withCancel = true)
        unseen = true
        showPending(opened)

        val lastValid = AlgorandPendingSend.roundText(slotOf(opened).lastValid)
        awaitText("None of your providers sees any of the 2 attempts now, and one of them can still confirm until round $lastValid.")
        compose.onAllNodesWithText(EvmPendingSend.NOT_SEEN).assertCountEquals(2)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
    }

    /**
     * #3422: Send Again sends the bytes of the newest attempt, the one its note names, never an older attempt's: here attempt 1 and attempt 2 both
     * hold bytes, and they differ.
     */
    @Test
    fun sendAgainSendsTheNewestAttemptsBytesTheNoteNames() {
        val opened = openVaultWithPendingSend(withBytes = true)
        val newest = AlgorandSend.plan(TESTNET, funds, opened.fingerprint, 0, signer, recipient, BigInteger.valueOf(6_000_000L))
        val newestRaw = AlgoSignedTxn.assemble(newest.txnBytes, sign(bytesToSign(newest.txnBytes)))
        runBlocking {
            opened.vault.attempts.recordBroadcast(
                opened.sendId, newest.fromAddress, newest.network, AlgoSignedTxn.txid(newest.txnBytes), BigInteger.valueOf(10_000L), slotOf(opened),
                AttemptKind.REPLACE, amount = newest.amount, asset = ALGO, recipient = newest.toAddress, feeDetail = AttemptFeeDetail.Algorand,
                raw = newestRaw,
            )
        }
        unseen = true
        showPending(opened)

        val lastValid = AlgorandPendingSend.roundText(slotOf(opened).lastValid)
        awaitText(
            "None of your providers sees any of the 2 attempts now, and one of them can still confirm until round $lastValid. " +
                "Send Again sends attempt 2 again.",
        )
        compose.onNodeWithText(EvmPendingSend.SEND_AGAIN).performClick()

        compose.waitUntil(timeoutMillis = WAIT_MS) { posted.isNotEmpty() }
        val attempts = runBlocking { opened.vault.attempts.attempts(opened.sendId) }
        assertEquals(newestRaw.toHex(), attempts.last().raw)
        assertEquals(newestRaw.toHex(), posted.single().toHex(), "Send Again sends the bytes of attempt 2, the newest")
    }

    /** Decision (2026-12-11, #3422): a send past its last valid round is never offered Send Again, even when no provider holds it. */
    @Test
    fun aSendPastItsLastValidRoundIsNeverOfferedSendAgain() {
        val opened = openVaultWithPendingSend(withBytes = true)
        unseen = true
        round = slotOf(opened).lastValid
        showPending(opened)

        awaitText(AlgorandPendingSend.ROUND_PASSED)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
        assertEquals(0, posted.size)
    }

    /** A pool that holds the send is no evidence that no provider sees it: no Send Again (#3422). */
    @Test
    fun aPoolThatHoldsTheSendOffersNoSendAgain() = assertNoSendAgainWithPoolError("")

    /** A pool that holds the send with a pool error still holds it: no Send Again (#3422). */
    @Test
    fun aPoolThatHoldsTheSendWithAPoolErrorOffersNoSendAgain() = assertNoSendAgainWithPoolError("transaction rejected")

    private fun assertNoSendAgainWithPoolError(error: String) {
        val opened = openVaultWithPendingSend(withBytes = true)
        poolError = error
        showPending(opened)

        awaitText("It can confirm until round", substring = true)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(EvmPendingSend.NOT_SEEN).assertCountEquals(0)
    }

    /** A provider counts as taking the send only when it answers with the send's own ID (#3422). */
    @Test
    fun aSendAgainAnsweredWithAnotherIdSaysNoProviderTookIt() {
        val opened = openVaultWithPendingSend(withBytes = true)
        unseen = true
        reportedTxid = "O".repeat(52)
        showPending(opened)

        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(EvmPendingSend.SEND_AGAIN).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(EvmPendingSend.SEND_AGAIN).performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { ShadowToast.getTextOfLatestToast() == SEND_AGAIN_FAILED }
        assertEquals(1, posted.size)
    }

    /** Only a 404 of the pool read says the pool does not hold a transaction; a failed or unreadable read, or any answer, does not (#3422). */
    @Test
    fun onlyThePoolsNotFoundSaysItDoesNotHoldTheTransaction() {
        assertEquals(true, notInPool(Result.failure(ProviderError.NotFound())))
        assertEquals(false, notInPool(Result.failure(ProviderError.Transient())))
        assertEquals(false, notInPool(Result.failure(ProviderError.Unreadable("The answer does not have the documented shape."))))
        assertEquals(false, notInPool(Result.failure(ProviderError.Fatal("The provider answered HTTP 500."))))
        assertEquals(false, notInPool(Result.success(AlgorandPendingInfo(confirmedRound = 0L, poolError = "transaction rejected"))))
        assertEquals(false, notInPool(Result.success(AlgorandPendingInfo(confirmedRound = 0L, poolError = ""))))
    }

    /** #3581, #3591: a replacement whose Address Book cannot be read warns on its review, and Show to Lensly stays off until the tick. */
    @Test
    fun aReplacementWhoseAddressBookCannotBeReadWarnsAndWaitsForTheTick() {
        // The words of #3581, written out so the test reads the screen, not the constants it checks.
        val unread = "Lumio could not read your Address Book, so it could not check this address for a lookalike."
        val tick = "I checked this address myself."
        val opened = openVaultWithPendingSend()
        // A books record that does not parse: its version byte is one no Lumio writes.
        opened.vault.session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))
        showReplace(opened)
        awaitText("Review Replacement")
        compose.onNodeWithText("Review Replacement").performClick()
        awaitText("Show to Lensly")
        awaitText(unread)
        assertFalse(compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty(), "Show to Lensly is on before the tick.")
        compose.onNodeWithText(tick).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Replace Send starts from the send, offers no fee Change (Algorand has no fee sheet), and sends the replacement in the send's lease. */
    @Test
    fun replaceSendStoresTheReplacementInTheSendsLeaseAtTheCancelsFee() {
        val opened = openVaultWithPendingSend()
        showReplace(opened)

        awaitText("Replace Your 5 ALGO Send")
        compose.onNodeWithText("Same Lease").assertExists()
        compose.onNodeWithText("0.01 ALGO").assertExists()
        compose.onNodeWithText("Was 0.001 ALGO").assertExists()
        assertEquals(1, compose.onAllNodesWithText("Change").fetchSemanticsNodes().size, "only the amount has a Change: the fee has none")

        compose.onNodeWithText("Review Replacement").performClick()
        awaitText("Show to Lensly")
        awaitText("Replace Your Send with 5 ALGO to", substring = true)
        // The amount and the lease are both the same as attempt 1's (frame rreview-algo).
        compose.onAllNodesWithText("Same as attempt 1").assertCountEquals(2)

        compose.onNodeWithText("Show to Lensly").performClick()
        awaitText("Next: Scan Lensly's Reply")
        compose.onNodeWithText("Go Back").assertExists()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(replacementOf(opened))))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        awaitText("Send Now")
        compose.onNodeWithText("Send Now").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { runBlocking { opened.vault.attempts.attempts(opened.sendId) }.size == 2 }

        assertEquals(1, posts.get())
        val attempts = runBlocking { opened.vault.attempts.attempts(opened.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.REPLACE), attempts.map { it.kind })
        assertEquals(attempts.first().slot, attempts.last().slot, "the replacement holds the send's lease and rounds")
        assertEquals(BigInteger.valueOf(10_000L), attempts.last().plannedFee)
    }

    /**
     * #3422: a replacement whose broadcast is answered with a reply that cannot be read may be on the network, so Replace Send stores it as the send's
     * REPLACE attempt, under the ID of its own bytes and with them; the history gets no pending row, since the network did not say it took it.
     */
    @Test
    fun aReplacementWithAnUnknownOutcomeIsStoredWithItsBytes() {
        val opened = openVaultWithPendingSend()
        reportedTxid = "not a transaction ID"
        showReplace(opened)

        awaitText("Review Replacement")
        compose.onNodeWithText("Review Replacement").performClick()
        awaitText("Show to Lensly")
        compose.onNodeWithText("Show to Lensly").performClick()
        awaitText("Next: Scan Lensly's Reply")
        val plan = replacementOf(opened)
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(plan)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        awaitText("Send Now")
        compose.onNodeWithText("Send Now").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { posts.get() > 0 && runBlocking { opened.vault.attempts.attempts(opened.sendId) }.size == 2 }

        val replacement = runBlocking { opened.vault.attempts.attempts(opened.sendId) }.last()
        val txid = AlgoSignedTxn.txid(plan.txnBytes)
        assertEquals(AttemptKind.REPLACE, replacement.kind)
        assertEquals(txid, replacement.txid)
        assertEquals(AlgoSignedTxn.assemble(plan.txnBytes, sign(bytesToSign(plan.txnBytes))).toHex(), replacement.raw)
        assertEquals(null, runBlocking { opened.vault.txs.tx(address, txid) }, "no pending history row without the network's answer")
    }

    /** A replacement of a send that confirmed is never offered: the page says why, never "Reading the network" with no end. */
    @Test
    fun replaceSendOfAConfirmedSendSaysWhy() {
        val opened = openVaultWithPendingSend()
        sendConfirmed = true
        showReplace(opened)

        awaitText(AlgorandCancel.CONFIRMED)
        compose.onAllNodesWithText("Review Replacement").assertCountEquals(0)
    }

    /** A replacement whose network read fails says so, so the page never stays on "Reading the network". */
    @Test
    fun replaceSendThatCannotReadTheNetworkSaysSo() {
        val opened = openVaultWithPendingSend()
        paramsDown = true
        showReplace(opened)

        awaitText("could not be read", substring = true)
        compose.onAllNodesWithText("Review Replacement").assertCountEquals(0)
    }

    private class Opened(val vault: LumioVault, val walletId: String, val accountId: AccountId, val fingerprint: Long, val sendId: String)

    /**
     * A vault paired with one wallet whose Algorand account 0 is the test key, holding a pending 5 ALGO send of that account as its first attempt: in a
     * lease, or with none ([lease] false) as sends made before #2796 hold, and with its cancel as attempt 2 when [withCancel]. With [withBytes] the send
     * is stored under the ID of its signed bytes, with them, as a send is since #3422.
     */
    private fun openVaultWithPendingSend(lease: Boolean = true, withCancel: Boolean = false, withBytes: Boolean = false): Opened = runBlocking {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, OPENER.toCharArray()))
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        val account = PairingAccount(
            keyExport(algorandMainnet, PairFixtures.fingerprint(PairFixtures.seed), accountSteps(44, 283, 0, 0, 0), Curve.ED25519_BIP32, signer),
            "Algo 0", null, null,
        )
        val payload = PairFixtures.payloadOf(listOf(account))
        PairedWallets.save(vault.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 100L)
        val wallet = assertNotNull(PairedWallets.list(vault.session).singleOrNull())
        val send = AlgorandSend.plan(TESTNET, funds, wallet.fingerprint, 0, signer, recipient, BigInteger.valueOf(5_000_000L))
        if (withBytes) {
            val raw = AlgoSignedTxn.assemble(send.txnBytes, sign(bytesToSign(send.txnBytes)))
            vault.attempts.recordAlgorandBroadcast(send, AlgorandAssets.native, AlgoSignedTxn.txid(send.txnBytes), raw = raw)
        } else if (lease) {
            vault.attempts.recordAlgorandBroadcast(send, AlgorandAssets.native, sendTxid)
        } else {
            val slot = AttemptSlot.Algorand(null, send.firstValid.toLong(), send.lastValid.toLong())
            vault.attempts.recordBroadcast(
                send.sendId, send.fromAddress, send.network, sendTxid, send.fee, slot, AttemptKind.SEND,
                amount = send.amount, asset = ALGO, recipient = send.toAddress, feeDetail = AttemptFeeDetail.Algorand,
            )
        }
        if (withCancel) {
            vault.attempts.recordBroadcast(
                send.sendId, send.fromAddress, send.network, cancelTxid, BigInteger.valueOf(10_000L), AlgorandSend.attemptSlot(send), AttemptKind.CANCEL,
                amount = BigInteger.ZERO, asset = ALGO, recipient = send.fromAddress, feeDetail = AttemptFeeDetail.Algorand,
            )
        }
        Opened(vault, wallet.id, AccountId.of(Networks.ALGO_TESTNET, address), wallet.fingerprint, send.sendId)
    }

    private fun slotOf(opened: Opened): AttemptSlot.Algorand =
        runBlocking { opened.vault.attempts.attempts(opened.sendId) }.first().slot as AttemptSlot.Algorand

    /** The history's row of [txid], confirmed in [CONFIRMED_ROUND], paying [fee] microAlgos. */
    private fun confirmedRow(txid: String, fee: Long): LumioTx = LumioTx(
        id = txid,
        network = TESTNET,
        account = address,
        hash = txid,
        timestampMs = 1_000L,
        asset = ALGO,
        amount = BigInteger.ZERO,
        direction = TxDirection.SELF,
        fee = BigInteger.valueOf(fee),
        counterparty = address,
        status = TxStatus.CONFIRMED,
        confirmations = 1L,
        blockNumber = CONFIRMED_ROUND,
        inputData = null,
        memo = null,
    )

    /** The replacement the route builds: the same attempts, account and network answers give the same transaction. */
    private fun replacementOf(opened: Opened): AlgorandSendPlan = runBlocking {
        val attempts = opened.vault.attempts.attempts(opened.sendId)
        val reads = scheduler()
        val funds = AlgorandSend.funds(reads, TESTNET, address)
        algorandReplacePlan(
            attempts, AlgorandSlot.Account(TESTNET, address, signer, opened.fingerprint, 0), funds, AlgorandAssets.native, recipient,
            BigInteger.valueOf(5_000_000L), true, AlgorandCancel.landingReads(reads, TESTNET, attempts),
        )
    }

    private fun sign(message: ByteArray): ByteArray {
        val engine = Ed25519Signer()
        engine.init(true, privateKey)
        engine.update(message, 0, message.size)
        return engine.generateSignature()
    }

    private fun replySigning(signed: AlgorandSendPlan): String =
        AlgoSignatureEncoder.encode(requestId, sign(bytesToSign(signed.txnBytes)), signer).first()

    private fun showPending(opened: Opened, refresh: suspend (LumioVault, NetworkId, String) -> Unit = { _, _, _ -> }) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                AlgorandPendingSendRoute(
                    navController = rememberNavController(),
                    gate = gate,
                    walletId = opened.walletId,
                    account = opened.accountId,
                    mode = NetworkMode.TESTNET,
                    sendId = opened.sendId,
                    onLock = {},
                    readScheduler = scheduler(),
                    historyRefresh = refresh,
                )
            }
        }
    }

    private fun showReplace(opened: Opened) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                AlgorandSendRoute(
                    navController = rememberNavController(),
                    gate = gate,
                    mode = NetworkMode.TESTNET,
                    walletId = opened.walletId,
                    account = opened.accountId,
                    onLock = {},
                    readScheduler = scheduler(),
                    newRequestId = { requestId.copyOf() },
                    replaceSendId = opened.sendId,
                )
            }
        }
    }

    private fun awaitText(text: String, substring: Boolean = false) {
        runCatching {
            compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    private fun scheduler(): Scheduler = Scheduler(
        // The local server is the indexer too, so no read leaves the machine.
        providers = listOf(server.url("/").toString().trimEnd('/').let { local -> AlgorandAlgod(mapOf("testnet" to local), mapOf("testnet" to local)) }),
        configs = { ProviderCatalog.withDefaults(emptyMap()) },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(7),
        scope = schedulerScope,
    )

    /** Answers as algod does: the account's balance, the parameters, the pool's state of each attempt, and the broadcast. */
    private fun algod(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when {
            request.target.startsWith("/v2/accounts/") -> MockResponse.Builder().body("""{"amount":$BALANCE,"assets":[]}""").build()
            request.target == "/v2/transactions/params" -> if (paramsDown) {
                MockResponse.Builder().code(503).build()
            } else {
                MockResponse.Builder().body(
                    """{"genesis-id":"testnet-v1.0","genesis-hash":"$GENESIS_HASH","last-round":$round,"fee":0,"min-fee":1000}""",
                ).build()
            }
            request.target == "/health" -> MockResponse.Builder().body("""{"round":$round}""").build()
            request.target.startsWith("/v2/transactions/pending/") -> {
                // Any other transaction ID is the send's, stored under the ID of its bytes.
                val cancel = request.target == "/v2/transactions/pending/$cancelTxid"
                val confirmed = if (cancel) cancelConfirmed else sendConfirmed
                when {
                    unseen || !cancel && sendUnheld -> MockResponse.Builder().code(404).build()
                    confirmed -> MockResponse.Builder().body("""{"pool-error":"","confirmed-round":$CONFIRMED_ROUND}""").build()
                    else -> MockResponse.Builder().body("""{"pool-error":"$poolError"}""").build()
                }
            }
            request.method == "POST" && request.target == "/v2/transactions" -> {
                posts.incrementAndGet()
                val raw = checkNotNull(request.body).toByteArray()
                posted.add(raw)
                MockResponse.Builder().body("""{"txId":"${reportedTxid ?: AlgoSignedTxn.signedTxid(raw)}"}""").build()
            }
            else -> MockResponse.Builder().code(404).build()
        }
    }

    /** The pages need a connection, so the test reports one: Robolectric starts with no network. */
    private fun goOnline() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(true)
        val network = checkNotNull(manager.activeNetwork)
        val internet = NetworkCapabilities()
        NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType)
            .invoke(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(network, internet)
    }

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val GENESIS_HASH = "SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="
        const val ROUND = 61_000_000L
        const val CONFIRMED_ROUND = 61_000_007L
        const val BALANCE = 100_000_000_000L
        const val WAIT_MS = 10_000L
        val ALGO = TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
