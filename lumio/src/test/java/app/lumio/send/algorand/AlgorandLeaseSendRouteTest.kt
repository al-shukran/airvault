package app.lumio.send.algorand

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.algorandMainnet
import app.airvault.chains.algorand.bytesToSign
import app.airvault.core.model.AccountId
import app.airvault.core.model.Curve
import app.lensly.DebugBtcFixture
import app.lensly.app.AddressBookEntry
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingAccount
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.accountSteps
import app.lensly.app.export.keyExport
import app.lensly.app.isolated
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
import app.lumio.ui.send.SAME_AS_PENDING
import app.lumio.ui.send.namedWithAddress
import app.lumio.LumioVault
import app.lumio.createFirstVault
import app.lumio.data.MonotonicClock
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.Http
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.provider.algorand.AlgorandAlgod
import app.lumio.data.provider.algorand.AlgorandFormat
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.recordBroadcast
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.send.cancel.ReplacementFee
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The Lease sheet in the Algorand send route (#2797 T3), against a local algod and a real open vault holding a pending send with a lease: the Amount
 * page's Network Fee row opens the sheet (Decision 2026-12-10, OPEN-3); a send placed in the pending send's lease pays the cancel's fee (Decision
 * 2026-12-10), takes the send's lease and rounds, and is stored as the send's REPLACE attempt; a send that confirmed is refused at review.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class AlgorandLeaseSendRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = org.junit.rules.TemporaryFolder()

    private val server = MockWebServer()
    private val schedulerScope = CoroutineScope(SupervisorJob())
    private val posts = AtomicInteger()

    @Volatile private var sendConfirmed = false

    /** Whether algod refuses the broadcast. */
    @Volatile private var refusePost = false

    /** The network's last round, as algod answers it. */
    @Volatile private var round = ROUND

    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val signer: ByteArray = privateKey.generatePublicKey().encoded
    private val address = AlgoAddress.encode(signer)
    private val recipient = ByteArray(32) { 0x42 }
    private val newRecipient = ByteArray(32) { 0x24 }
    private val leaseRecipient = ByteArray(32) { 0x33 }
    private val requestId = ByteArray(16) { 7 }
    private val sendTxid = "S".repeat(52)
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = java.util.Base64.getDecoder().decode(GENESIS_HASH),
        lastRound = SENT_ROUND,
        feePerByte = 0L,
        minFee = 1_000L,
    )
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
    fun withNoPendingSendTheNetworkFeeRowOpensNothing() {
        val opened = openVault(pending = false)
        showRoute(opened)
        openAmountPage()

        assertEquals(0, compose.onAllNodes(hasText("Network Fee") and hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun aSendInThePendingSendsLeasePaysTheCancelsFeeAndIsStoredAsItsReplacement() {
        val opened = openVault(pending = true)
        showRoute(opened)
        openAmountPage()

        openLeaseSheet()
        awaitText("Lease of Your Pending Send")
        compose.onNodeWithText("Lease of Your Pending Send").performClick()
        awaitText("Valid Rounds")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        val stored = runBlocking { opened.vault.attempts.attempts(opened.sendId) }
        val cancelFee = AlgorandFormat.amount(ReplacementFee.algorandCancelFee(params.minFee, stored))
        assertEquals("0.01 ALGO", cancelFee)
        awaitText(cancelFee)

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("5")
        compose.onNodeWithText("Review").performClick()
        awaitText("Show to Lensly")
        assertEquals(1, compose.onAllNodesWithText(cancelFee).fetchSemanticsNodes().size, "the review shows the cancel's fee")

        compose.onNodeWithText("Show to Lensly").performClick()
        awaitText("Next: Scan Lensly's Reply")
        val plan = replacementOf(opened)
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(plan)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        awaitText("Send Now")
        compose.onNodeWithText("Send Now").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { runBlocking { opened.vault.attempts.attempts(opened.sendId) }.size == 2 }

        assertEquals(1, posts.get())
        val attempts = runBlocking { opened.vault.attempts.attempts(opened.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.REPLACE), attempts.map { it.kind })
        assertEquals(attempts.first().slot, attempts.last().slot, "the replacement holds the send's lease and rounds")
        assertEquals(BigInteger.valueOf(10_000L), attempts.last().plannedFee)
        assertEquals(AlgoAddress.encode(newRecipient), attempts.last().recipient)
    }

    @Test
    fun aPendingSendThatReadsAsConfirmedIsRefusedAtReview() {
        val opened = openVault(pending = true)
        showRoute(opened)
        openAmountPage()
        openLeaseSheet()
        awaitText("Lease of Your Pending Send")
        compose.onNodeWithText("Lease of Your Pending Send").performClick()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        sendConfirmed = true
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("5")
        compose.onNodeWithText("Review").performClick()

        awaitText(AlgorandCancel.CONFIRMED, substring = true)
        assertEquals(0, compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().size)
    }

    @Test
    fun aReviewThatFindsTheChosenSendPastItsLastValidRoundLeavesTheAmountPageOnANewLease() {
        val opened = openVault(pending = true)
        showRoute(opened)
        openAmountPage()
        chooseThePendingSendsLease()
        awaitText(CANCEL_FEE)

        val slot = runBlocking { opened.vault.attempts.attempts(opened.sendId) }.single().slot as AttemptSlot.Algorand
        round = slot.lastValid
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("5")
        compose.onNodeWithText("Review").performClick()
        awaitText(AlgorandSlot.SEND_EXPIRED_WORDS, substring = true)

        awaitText(AlgorandFormat.amount(BigInteger.valueOf(params.minFee)))
        assertEquals(0, compose.onAllNodesWithText("Reading the network").fetchSemanticsNodes().size, "no read is in flight")
        assertEquals(1, compose.onAllNodes(hasText("Use Max") and hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodes(hasText("Network Fee") and hasClickAction()).fetchSemanticsNodes().size, "the expired send is not offered")
    }

    @Test
    fun aRestoredLeaseChoiceThatTheAmountPageCannotShowPlansANewLease() {
        val opened = openVault(pending = true)
        val restoration = StateRestorationTester(compose)
        showRoute(opened, restoration)
        openAmountPage()
        chooseThePendingSendsLease()
        awaitText(CANCEL_FEE)

        // The activity is recreated and the stored attempts can no longer be read: the choice is restored, the sends it was chosen from are not.
        database.openHelper.writableDatabase.execSQL("ALTER TABLE tx_attempt RENAME TO tx_attempt_hidden")
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        awaitText("available", substring = true)
        val newSendFee = AlgorandFormat.amount(BigInteger.valueOf(params.minFee))
        awaitText(newSendFee)
        assertEquals(0, compose.onAllNodes(hasText("Network Fee") and hasClickAction()).fetchSemanticsNodes().size)

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("5")
        compose.onNodeWithText("Review").performClick()
        awaitText("Show to Lensly")
        assertEquals(1, compose.onAllNodesWithText(newSendFee).fetchSemanticsNodes().size, "the review plans the send the Amount page showed")
        assertEquals(0, compose.onAllNodesWithText(CANCEL_FEE).fetchSemanticsNodes().size)
    }

    /**
     * The Lease sheet's row, as the route builds it, names the pending send's newest attempt that is not a cancel, with its recipient named by the
     * wallet's address book: after a send placed in the lease (stored as the REPLACE attempt, 3 ALGO to Bob), the row reads "3 ALGO to Bob", not the
     * first send's "1 ALGO to Lena" (#3360, #3381). The review of a send placed in that lease names the same attempt on its card.
     */
    @Test
    fun theLeaseSheetNamesTheNewestAttemptOfThePendingSendAsTheAddressBookNamesIt() {
        val lena = AlgoAddress.encode(recipient)
        val bob = AlgoAddress.encode(leaseRecipient)
        val opened = openVault(
            pending = true,
            book = listOf(AddressBookEntry("5f0c2a1e-0001", lena, "Lena", null), AddressBookEntry("5f0c2a1e-0002", bob, "Bob", null)),
        )
        val first = runBlocking { opened.vault.attempts.attempts(opened.sendId) }.single()
        runBlocking {
            opened.vault.attempts.recordBroadcast(
                opened.sendId, address, ALGORAND_TESTNET, LEASE_SEND_TXID, BigInteger.valueOf(10_000L), first.slot, AttemptKind.REPLACE,
                amount = BigInteger.valueOf(3_000_000L), asset = first.asset, recipient = bob, feeDetail = AttemptFeeDetail.Algorand,
            )
        }
        showRoute(opened)
        openAmountPage()

        openLeaseSheet()
        awaitText("Lease of Your Pending Send")
        awaitText("3 ALGO to ${isolated("Bob")} · sent", substring = true)
        assertEquals(0, compose.onAllNodesWithText("to ${isolated("Lena")} · sent", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("1 ALGO to", substring = true).fetchSemanticsNodes().size)

        // The review of a send placed in that lease names the same attempt on its card, with the same name.
        compose.onNodeWithText("Lease of Your Pending Send").performClick()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("5")
        compose.onNodeWithText("Review").performClick()
        awaitText("Show to Lensly")
        awaitText("Send 3 ALGO to ${isolated("Bob")}")
        assertEquals(0, compose.onAllNodesWithText("Send 3 ALGO to ${isolated("Lena")}").fetchSemanticsNodes().size)
    }

    /** #3465: an opt-in with no pending send to take the place of: its review's Network Fee row opens nothing. */
    @Test
    fun withNoPendingSendTheOptInReviewsNetworkFeeRowOpensNothing() {
        val opened = openVault(pending = false)
        showRoute(opened, optInAssetId = ASSET_ID)
        awaitText("Show to Lensly")

        assertEquals(0, compose.onAllNodes(hasText("Network Fee") and hasClickAction()).fetchSemanticsNodes().size)
    }

    /**
     * #3465: an opt-in can take a pending send's lease (Decision 2026-12-07, #2797). It has no Amount page, so its review's Network Fee row opens the
     * Lease sheet (Decision 2026-12-10, OPEN-3); in the pending send's lease it pays the cancel's fee (Decision 2026-12-10), takes the send's lease and
     * rounds, and is stored as the send's REPLACE attempt. New Lease plans it in a new lease again.
     */
    @Test
    fun anOptInInThePendingSendsLeasePaysTheCancelsFeeAndIsStoredAsItsReplacement() {
        val opened = openVault(pending = true)
        showRoute(opened, optInAssetId = ASSET_ID)
        awaitText("Show to Lensly")
        val newLeaseFee = AlgorandFormat.amount(BigInteger.valueOf(params.minFee))
        awaitText(newLeaseFee)
        assertEquals(0, compose.onAllNodesWithText(SAME_AS_PENDING).fetchSemanticsNodes().size)

        // New Lease again: the opt-in is planned in a new lease, at the network's fee.
        chooseOnTheReview("Lease of Your Pending Send")
        awaitText(CANCEL_FEE)
        chooseOnTheReview("New Lease")
        awaitText(newLeaseFee)
        assertEquals(0, compose.onAllNodesWithText(SAME_AS_PENDING).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(CANCEL_FEE).fetchSemanticsNodes().size)

        chooseOnTheReview("Lease of Your Pending Send")
        awaitText(CANCEL_FEE)
        // The Lease and Valid Rounds rows are the pending send's.
        assertEquals(2, compose.onAllNodesWithText(SAME_AS_PENDING).fetchSemanticsNodes().size)

        compose.onNodeWithText("Show to Lensly").performClick()
        awaitText("Next: Scan Lensly's Reply")
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(optInOf(opened))))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        awaitText("Send Now")
        compose.onNodeWithText("Send Now").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { runBlocking { opened.vault.attempts.attempts(opened.sendId) }.size == 2 }

        assertEquals(1, posts.get())
        val attempts = runBlocking { opened.vault.attempts.attempts(opened.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.REPLACE), attempts.map { it.kind })
        assertEquals(attempts.first().slot, attempts.last().slot, "the opt-in holds the send's lease and rounds")
        assertEquals(BigInteger.valueOf(10_000L), attempts.last().plannedFee)
        assertEquals(address, attempts.last().recipient)
        assertEquals(BigInteger.ZERO, attempts.last().amount)
        assertEquals(ASSET_ID.toString(), attempts.last().asset?.contract)
    }

    /** An opt-in pays the account itself, so the pages after signing name it with its address: Last Chance and, when the send fails, its page (#4404). */
    @Test
    fun theOptInPagesAfterSigningShowTheAddressWithTheAccountName() {
        val opened = openVault(pending = true)
        showRoute(opened, optInAssetId = ASSET_ID)
        awaitText("Show to Lensly")
        chooseOnTheReview("Lease of Your Pending Send")
        awaitText(CANCEL_FEE)
        compose.onNodeWithText("Show to Lensly").performClick()
        awaitText("Next: Scan Lensly's Reply")
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(optInOf(opened))))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        awaitText("Send Now")
        val account = namedWithAddress("Algo 0", address)
        assertEquals(1, compose.onAllNodesWithText("to $account", substring = true).fetchSemanticsNodes().size, "Last Chance names the account without its address.")

        refusePost = true
        compose.onNodeWithText("Send Now").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText("Send Now").fetchSemanticsNodes().isEmpty() }

        awaitText(account, substring = true)
    }

    /** #3465: an opt-in placed in the lease of a send that reads as confirmed is refused, and the review keeps the opt-in in its new lease. */
    @Test
    fun anOptInInTheLeaseOfASendThatConfirmedIsRefused() {
        val opened = openVault(pending = true)
        showRoute(opened, optInAssetId = ASSET_ID)
        awaitText("Show to Lensly")
        sendConfirmed = true

        chooseOnTheReview("Lease of Your Pending Send")
        awaitText(AlgorandCancel.CONFIRMED, substring = true)
        awaitText(AlgorandFormat.amount(BigInteger.valueOf(params.minFee)))
        assertEquals(0, compose.onAllNodesWithText(SAME_AS_PENDING).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(CANCEL_FEE).fetchSemanticsNodes().size)
    }

    /**
     * #3465 validation: an opt-in review restored after the activity is recreated is planned in a new lease again, so the Lease sheet must not still show
     * the pending send's lease as chosen; picking that lease again plans the opt-in in it.
     */
    @Test
    fun aRestoredOptInReviewInANewLeaseCanTakeThePendingSendsLeaseAgain() {
        val opened = openVault(pending = true)
        val restoration = StateRestorationTester(compose)
        showRoute(opened, restoration, optInAssetId = ASSET_ID)
        awaitText("Show to Lensly")
        chooseOnTheReview("Lease of Your Pending Send")
        awaitText(CANCEL_FEE)

        restoration.emulateSavedInstanceStateRestore()
        val newLeaseFee = AlgorandFormat.amount(BigInteger.valueOf(params.minFee))
        awaitText("Show to Lensly")
        awaitText(newLeaseFee)
        assertEquals(0, compose.onAllNodesWithText(SAME_AS_PENDING).fetchSemanticsNodes().size, "the restored review is planned in a new lease")

        chooseOnTheReview("Lease of Your Pending Send")
        awaitText(CANCEL_FEE)
        assertEquals(2, compose.onAllNodesWithText(SAME_AS_PENDING).fetchSemanticsNodes().size, "the opt-in is planned in the pending send's lease again")
    }

    /** Opens the Lease sheet from the opt-in review's Network Fee row, picks [choice] and closes the sheet, which plans the opt-in again. */
    private fun chooseOnTheReview(choice: String) {
        openLeaseSheet()
        awaitText(choice)
        compose.onNodeWithText(choice).performClick()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** The opt-in the route builds in the pending send's lease: the same attempts, account and network answers give the same transaction. */
    private fun optInOf(opened: Opened): AlgorandSendPlan = runBlocking {
        val attempts = opened.vault.attempts.attempts(opened.sendId)
        val funds = AlgorandSend.funds(scheduler(), ALGORAND_TESTNET, address)
        val landing = AlgorandSlot.landingOf(attempts, funds.params.lastRound, everyBroadcastStored = false, AlgorandCancel.landingReads(scheduler(), ALGORAND_TESTNET, attempts))
        algorandOptInPlan(attempts, AlgorandSlot.Account(ALGORAND_TESTNET, address, signer, opened.fingerprint, 0), funds, ASSET_ID, landing)
    }

    /**
     * Opens the Lease sheet from the Network Fee row. The row takes a tap only once the pending sends are read: the Amount page reads them after its funds,
     * so the tap waits for the row to be clickable.
     */
    private fun openLeaseSheet() {
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Network Fee") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Network Fee") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    /** Opens the Lease sheet from the Network Fee row, picks the pending send's lease and closes the sheet, which applies the choice. */
    private fun chooseThePendingSendsLease() {
        openLeaseSheet()
        awaitText("Lease of Your Pending Send")
        compose.onNodeWithText("Lease of Your Pending Send").performClick()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private class Opened(val vault: LumioVault, val walletId: String, val accountId: AccountId, val fingerprint: Long, val sendId: String)

    /**
     * A vault paired with one wallet whose Algorand account 0 is the test key and whose address book is [book]; with [pending], it holds a pending
     * 1 ALGO send of that account.
     */
    private fun openVault(pending: Boolean, book: List<AddressBookEntry> = emptyList()): Opened = runBlocking {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, OPENER.toCharArray()))
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        val account = PairingAccount(
            keyExport(algorandMainnet, PairFixtures.fingerprint(PairFixtures.seed), accountSteps(44, 283, 0, 0, 0), Curve.ED25519_BIP32, signer),
            "Algo 0", null, null,
        )
        val payload = PairFixtures.payloadOf(listOf(account)).copy(addressBook = book)
        PairedWallets.save(vault.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 100L)
        val wallet = assertNotNull(PairedWallets.list(vault.session).singleOrNull())
        val send = AlgorandSend.plan(ALGORAND_TESTNET, AlgorandFunds(BigInteger.valueOf(BALANCE), params), wallet.fingerprint, 0, signer, recipient, BigInteger.valueOf(1_000_000L))
        if (pending) vault.attempts.recordAlgorandBroadcast(send, AlgorandAssets.native, sendTxid)
        Opened(vault, wallet.id, AccountId.of(Networks.ALGO_TESTNET, address), wallet.fingerprint, send.sendId)
    }

    /** The replacement the route builds: the same attempts, account and network answers give the same transaction. */
    private fun replacementOf(opened: Opened): AlgorandSendPlan = runBlocking {
        val attempts = opened.vault.attempts.attempts(opened.sendId)
        val funds = AlgorandSend.funds(scheduler(), ALGORAND_TESTNET, address)
        algorandReplacePlan(
            attempts, AlgorandSlot.Account(ALGORAND_TESTNET, address, signer, opened.fingerprint, 0), funds, AlgorandAssets.native, newRecipient,
            BigInteger.valueOf(5_000_000L), true, AlgorandCancel.landingReads(scheduler(), ALGORAND_TESTNET, attempts),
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

    private fun openAmountPage() {
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(AlgoAddress.encode(newRecipient))
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        awaitText("available", substring = true)
    }

    private fun showRoute(opened: Opened, restoration: StateRestorationTester? = null, optInAssetId: ULong? = null) {
        val content: @Composable () -> Unit = { RouteOf(opened, optInAssetId) }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    @Composable
    private fun RouteOf(opened: Opened, optInAssetId: ULong? = null) {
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
                    optInAssetId = optInAssetId,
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
        providers = listOf(AlgorandAlgod(mapOf("testnet" to server.url("/").toString().trimEnd('/')))),
        configs = { ProviderCatalog.withDefaults(emptyMap()) },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(7),
        scope = schedulerScope,
    )

    /** Answers as algod does: the account's balance, the parameters, the pool's state of the pending send, and the broadcast. */
    private fun algod(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when {
            request.target.startsWith("/v2/accounts/") -> MockResponse.Builder().body("""{"amount":$BALANCE,"assets":[]}""").build()
            request.target == "/v2/transactions/params" -> MockResponse.Builder().body(
                """{"genesis-id":"testnet-v1.0","genesis-hash":"$GENESIS_HASH","last-round":$round,"fee":0,"min-fee":1000}""",
            ).build()
            request.target == "/v2/assets/$ASSET_ID" ->
                MockResponse.Builder().body("""{"index":$ASSET_ID,"params":{"decimals":6,"unit-name":"USDC","name":"USD Coin"}}""").build()
            request.target == "/v2/transactions/pending/$LEASE_SEND_TXID" -> MockResponse.Builder().body("""{"pool-error":""}""").build()
            request.target == "/v2/transactions/pending/$sendTxid" -> MockResponse.Builder().body(
                if (sendConfirmed) """{"pool-error":"","confirmed-round":$ROUND}""" else """{"pool-error":""}""",
            ).build()
            request.method == "POST" && request.target == "/v2/transactions" && refusePost -> MockResponse.Builder().code(400).build()
            request.method == "POST" && request.target == "/v2/transactions" -> {
                posts.incrementAndGet()
                val raw = checkNotNull(request.body).toByteArray()
                MockResponse.Builder().body("""{"txId":"${AlgoSignedTxn.signedTxid(raw)}"}""").build()
            }
            else -> MockResponse.Builder().code(404).build()
        }
    }

    /** The send pages need a connection, so the test reports one: Robolectric starts with no network. */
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
        const val SENT_ROUND = 61_000_000L
        const val ROUND = 61_000_200L
        const val BALANCE = 100_000_000_000L
        const val WAIT_MS = 10_000L

        /** The txid of a send stored as the pending send's REPLACE attempt. */
        val LEASE_SEND_TXID = "R".repeat(52)

        /** The cancel's fee at the minimum fee of 1,000 microAlgos, which a send in the pending send's lease pays. */
        const val CANCEL_FEE = "0.01 ALGO"

        /** The asset an opt-in opts in to (#3465). */
        const val ASSET_ID = 10_458_941UL
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
