package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.lifecycle.Lifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.core.model.AccountId
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.testVaultGate
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.wallet.Mnemonic
import app.lensly.core.wallet.toHex
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.txIdOf
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmFormat
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.evm.PreparedSend
import app.lumio.evm.rpcInUse
import app.lumio.evm.testReads
import app.lumio.network.NetworkMode
import app.lumio.pair.PairAddressBooks
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.tokens.Token
import app.lumio.transactions.EvmReplace
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pending Send of an EVM send against a local RPC and a real open vault (#2764 T1): it reads the send's attempts from the vault, leads with Cancel This
 * Send while no cancel is out and with Close once one is (#2805 T6), and never shows an attempt as pending once a confirmed transaction uses the
 * send's nonce or the history holds an attempt in a block.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class PendingSendRouteVaultTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val signerSeed = Mnemonic.toSeed(EvmFixtures.artMnemonic)
    private val from = PairFixtures.address(signerSeed, 0)
    private val sepolia = EvmChain(SEPOLIA_ID, "Sepolia", "ETH", 18, true, "https://sepolia.etherscan.io")
    private val network = NetworkId(Networks.evm(SEPOLIA_ID), true)
    private val sendTxid = "0x" + "11".repeat(32)
    private val cancelTxid = "0x" + "22".repeat(32)

    /** The account's confirmed transaction count the RPC answers: the send's nonce while it is pending. */
    @Volatile
    private var confirmedCount = 41L

    /** The gas estimate the RPC answers; above 1,000,000 Lumio takes it as no estimate, and the owner sets the gas limit. */
    @Volatile
    private var estimate = 21_000L

    /** Whether the RPC answers eth_getTransactionByHash; while false the read fails (HTTP 400), which is no evidence either way. */
    @Volatile
    private var byHashAnswers = false

    /** Whether the RPC fails eth_getTransactionCount (HTTP 400), so the account's confirmed count cannot be read. */
    @Volatile
    private var countFails = false

    /** Whether the RPC holds the transactions it is asked about; it holds them once a transaction is sent to it. */
    @Volatile
    private var seen = false

    /** The signed bytes sent to the RPC, as hex without 0x. */
    private val posted = java.util.concurrent.CopyOnWriteArrayList<String>()

    /** The receipt the RPC answers for each transaction hash; any other hash has none yet. */
    private val receipts = java.util.concurrent.ConcurrentHashMap<String, String>()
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
    private val database by lazy { LumioDatabase.open(ApplicationProvider.getApplicationContext(), File(tmp.root, "lumio.db")) }
    private val gate: VaultGate by lazy {
        testVaultGate(Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF), attach = { LumioVault(it, database) })
    }
    private val reads: EvmReads by lazy { testReads(settings()) }

    @Before
    fun start() {
        server.dispatcher = rpc()
        server.start()
    }

    @After
    fun stop() {
        server.close()
        database.close()
    }

    @Test
    fun aPendingSendLeadsWithCancelThisSend() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Sending 0.25 ETH")
        awaitText("Cancel This Send")
        awaitText("Waiting for a block.")
    }

    @Test
    fun withItsCancelOutTheSendIsCancellingAndOffersNoSecondCancel() {
        val opened = openVaultWithPendingSend()
        runBlocking { opened.vault.attempts.recordEvmBroadcast(cancelOfSend(), cancelTxid, AttemptKind.CANCEL) }
        showRoute(opened)

        awaitText("Cancelling Your Send")
        awaitText("Close")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
    }

    @Test
    fun aConfirmedTransactionInTheSendsNonceShowsTheSendIsNoLongerPending() {
        confirmedCount = 42L
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Your Send Is No Longer Pending")
        awaitText("Nonce 41 is already used by a confirmed transaction.")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Pending").fetchSemanticsNodes().size)
    }

    @Test
    fun theEndedRowIsTheAttemptTheHistoryHoldsInABlock() = runBlocking {
        val opened = openVaultWithPendingSend()
        val attempts = opened.vault.attempts.attempts(send.sendId)
        opened.vault.txs.put(listOf(row(sendTxid, TxStatus.PENDING)))
        assertNull(endedRow(opened.vault, from, sepolia, attempts))
        opened.vault.txs.put(listOf(row(sendTxid, TxStatus.CONFIRMED)))
        assertEquals(sendTxid, endedRow(opened.vault, from, sepolia, attempts)?.hash)
        // Another transaction of the account in a block is not an attempt of the send.
        val other = openedRowOf("0x" + "33".repeat(32))
        opened.vault.txs.put(listOf(other))
        assertEquals(sendTxid, endedRow(opened.vault, from, sepolia, attempts)?.hash)
    }

    @Test
    fun aConfirmedCancelInTheHistoryShowsTheSendCancelledOnPendingSend() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        runBlocking { opened.vault.txs.put(listOf(row(sendTxid, TxStatus.PENDING), row(cancelTxid, TxStatus.CONFIRMED))) }
        showRoute(opened)

        awaitText("Send Cancelled")
        awaitText("Replaced")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
    }

    @Test
    fun aSendThatConfirmedBeforeItsCancelShowsTheCancelCameTooLate() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        runBlocking { opened.vault.txs.put(listOf(row(sendTxid, TxStatus.CONFIRMED))) }
        showRoute(opened)

        awaitText("The Cancel Came Too Late")
        awaitText("Copy Transaction ID")
        awaitText("Dropped")
    }

    @Test
    fun anOpenPageShowsTheCancelledSendOnceTheWatchSeesTheCancelInABlock() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        var refreshed = 0
        showRoute(opened, historyRefresh = { vault, _, _ ->
            refreshed++
            vault.txs.put(listOf(row(cancelTxid, TxStatus.CONFIRMED)))
        })
        awaitText("Cancelling Your Send")

        // The cancel is mined while the page stays open, with no lifecycle change: its watch reads the receipt, and the history then holds its row.
        receipts[cancelTxid] = "{\"status\":\"0x1\"}"
        confirmedCount = 42L
        awaitText("Send Cancelled")
        awaitText("Replaced")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
        assertEquals(1, refreshed)
    }

    @Test
    fun replaceSendStartsFromTheSendInItsNonceAndReviewsTheReplacement() {
        val opened = openVaultWithPendingSend()
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendRoute(
                        navController = rememberNavController(),
                        gate = gate,
                        walletId = opened.walletId,
                        account = opened.accountId,
                        mode = NetworkMode.TESTNET,
                        chainId = SEPOLIA_ID,
                        initialContract = null,
                        scanFirst = false,
                        onLock = {},
                        replaceSendId = send.sendId,
                    )
                }
            }
        }

        awaitText("Replace Your 0.25 ETH Send")
        awaitText("Same as attempt 1")
        awaitText("Fixed: this is what makes it a replacement")
        awaitText("Nonce 41")
        awaitText("Fast · ", substring = true)
        awaitText("Review Replacement")
    }

    /** A replacement of a token send whose token is not held prepares nothing, so it never becomes a send of the native coin. */
    @Test
    fun aReplacementOfATokenNotHeldOffersNoReview() {
        val token = Token(SEPOLIA_ID, "0x" + "ee".repeat(20), "TKN", "Test Token", 6)
        val tokenSend = PreparedSend(
            chain = sepolia, index = 0, from = from, to = send.to, valueWei = BigInteger.valueOf(1_500_000), nonce = 41, gasLimit = BigInteger.valueOf(65_000),
            maxFeePerGas = send.maxFeePerGas, maxPriorityFeePerGas = send.maxPriorityFeePerGas, balanceWei = send.balanceWei, token = token,
            tokenBalance = BigInteger.valueOf(2_000_000), sendId = send.sendId,
        )
        val opened = openVaultWithPendingSend(tokenSend)
        goOnline()
        showReplaceRoute(opened)

        awaitText("This token cannot be sent from here.")
        assertTrue(compose.onAllNodesWithText("Review Replacement").fetchSemanticsNodes().isEmpty(), "A send of another coin is offered for review.")
    }

    /** #4270: a replacement of a listed token whose balance cannot be read says so, and never says the token cannot be sent. */
    @Test
    fun aReplacementOfAListedTokenWhoseBalanceCannotBeReadIsNotRefused() {
        val token = Token(SEPOLIA_ID, "0x" + "ee".repeat(20), "TKN", "Test Token", 6)
        val tokenSend = PreparedSend(
            chain = sepolia, index = 0, from = from, to = send.to, valueWei = BigInteger.valueOf(1_500_000), nonce = 41, gasLimit = BigInteger.valueOf(65_000),
            maxFeePerGas = send.maxFeePerGas, maxPriorityFeePerGas = send.maxPriorityFeePerGas, balanceWei = send.balanceWei, token = token,
            tokenBalance = BigInteger.valueOf(2_000_000), sendId = send.sendId,
        )
        val opened = openVaultWithPendingSend(tokenSend)
        app.lumio.tokens.CustomTokenStore.add(opened.vault.session, token)
        goOnline()
        showReplaceRoute(opened)

        awaitText("The balance of this token could not be read.")
        assertTrue(compose.onAllNodesWithText("This token cannot be sent from here.").fetchSemanticsNodes().isEmpty(), "A failed read is shown as a refusal about the funds.")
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
        goOnline()
        showReplaceRoute(opened)
        awaitText("Review Replacement")
        compose.onNodeWithText("Review Replacement").performClick()
        awaitText("Show to Lensly")
        awaitText(unread)
        assertFalse(compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty(), "Show to Lensly is on before the tick.")
        compose.onNodeWithText(tick).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    /** #3810: Cancel uses a stored cancel only for a send with one attempt, so a replacement's request carries none and its review names none. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun aReplacementAsksForNoCancel() {
        val opened = openVaultWithPendingSend(signsCancel = true)
        goOnline()
        showReplaceRoute(opened)
        awaitText("Review Replacement")
        compose.onNodeWithText("Review Replacement").performClick()
        awaitText("Show to Lensly")
        assertTrue(compose.onAllNodesWithText("Cancel Fee").fetchSemanticsNodes().isEmpty(), "A replacement's review shows a cancel row.")

        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Show to Lensly").performClick()
        val request = assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(compose.shownRequest())).request
        assertNull(request.cancelSignData, "A replacement's request carries a cancel.")
    }

    /** #2805: in Replace Send the way out of the scan of Lensly's reply is Go Back, to the review, never "Cancel Send". */
    @Test
    fun replaceSendsScanLeavesWithGoBackToTheReview() {
        val opened = openVaultWithPendingSend()
        goOnline()
        showReplaceRoute(opened)
        awaitText("Review Replacement")
        compose.onNodeWithText("Review Replacement").performClick()
        awaitText("Show to Lensly")
        compose.onNodeWithText("Show to Lensly").performClick()
        awaitText("Next: Scan Lensly's Reply")
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        awaitText("Go Back")
        assertEquals(0, compose.onAllNodesWithText("Cancel Send").fetchSemanticsNodes().size)
        compose.onNodeWithText("Go Back").performClick()
        awaitText("Show to Lensly")
    }

    /**
     * PR #3392 review (lanes A and B, Decision 2026-12-10): in Replace Send the fee sheet's nonce is the send's, shown and not editable, and the minimum
     * is the one of that nonce, so a fee below what a replacement of nonce 41 pays (2.64 gwei, 1.1 gwei) is refused, whatever is typed in the nonce.
     */
    @Test
    fun replaceSendsFeeSheetKeepsTheSendsNonceAndRefusesLessThanAReplacementOfItPays() {
        val opened = openVaultWithPendingSend()
        showReplaceRoute(opened)
        awaitText("Fast · 4 gwei · was 2.4 gwei")

        compose.onAllNodesWithText(EvmReplace.CHANGE)[1].performClick()
        awaitText("Advanced")
        compose.onNodeWithText("Advanced").performClick()
        awaitText("41")
        runCatching { compose.onNode(hasSetTextAction() and hasText("41")).performTextReplacement("42") }
        compose.onNode(hasSetTextAction() and hasText("2")).performTextReplacement("1")
        compose.onNode(hasSetTextAction() and hasText("4")).performTextReplacement("2")

        awaitText("Must be at least 2.64 gwei to replace your pending send.")
        awaitText("Must be at least 1.1 gwei to replace your pending send.")
        assertEquals(0, compose.onAllNodes(hasText("42")).fetchSemanticsNodes().size)
    }

    /**
     * PR #3392 review (lane A, Decision 2026-12-10): the fee of a replacement starts above every pending attempt of the account at the send's nonce,
     * not only the send's own: another send at nonce 41 at 30 gwei (tip 2 gwei) raises it to 33 gwei, as the fee sheet's minimum.
     */
    @Test
    fun replaceSendStartsAboveEveryPendingAttemptAtTheSendsNonce() {
        val opened = openVaultWithPendingSend()
        val other = PreparedSend(
            chain = sepolia, index = 0, from = from, to = from, valueWei = BigInteger.ONE, nonce = 41, gasLimit = BigInteger.valueOf(21_000),
            maxFeePerGas = BigInteger.valueOf(30_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
        )
        runBlocking { opened.vault.attempts.recordEvmBroadcast(other, "0x" + "33".repeat(32)) }
        showReplaceRoute(opened)

        awaitText("Fast · 33 gwei · was 2.4 gwei")
    }

    /**
     * PR #3392 review (lane B): Back from Change Recipient or from the amount leaves Replace Send as it was, with its recipient, amount and fee, and
     * never a page with no way back to the replacement.
     */
    @Test
    fun backFromChangeRecipientOrTheAmountLeavesTheReplacementAsItWas() {
        val opened = openVaultWithPendingSend()
        showReplaceRoute(opened)
        awaitText("Replace Your 0.25 ETH Send")

        compose.onNodeWithText(EvmReplace.CHANGE_RECIPIENT).performClick()
        compose.onNode(hasText(EvmReplace.CHANGE) and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText("Replace Your 0.25 ETH Send").fetchSemanticsNodes().isEmpty() }
        pressBack()
        awaitText("Replace Your 0.25 ETH Send")
        awaitText("Same as attempt 1")
        awaitText("Fast · 4 gwei · was 2.4 gwei")

        compose.onAllNodesWithText(EvmReplace.CHANGE)[0].performClick()
        compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasSetTextAction() and hasText("0.25")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction() and hasText("0.25")).performTextReplacement("")
        pressBack()
        awaitText("Replace Your 0.25 ETH Send")
        awaitText("Fast · 4 gwei · was 2.4 gwei")
    }

    /**
     * PR #3392 review (lane B): when the network gives no gas estimate for the replacement, Replace Send opens the fee sheet with its no-estimate note,
     * as the amount step does, so the owner can set the gas limit.
     */
    @Test
    fun replaceSendWithNoGasEstimateOpensTheFeeSheetToSetTheGasLimit() {
        estimate = 1_000_001L
        val opened = openVaultWithPendingSend()
        showReplaceRoute(opened)

        awaitText("Gas could not be estimated. ", substring = true)
        awaitText("Gas Limit")
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** The review needs a connection, so the test reports one: Robolectric starts with no network. */
    private fun goOnline() {
        val manager = ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(android.net.ConnectivityManager::class.java)
        org.robolectric.Shadows.shadowOf(manager).setDefaultNetworkActive(true)
        val network = checkNotNull(manager.activeNetwork)
        val internet = android.net.NetworkCapabilities()
        android.net.NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType)
            .invoke(internet, android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        org.robolectric.Shadows.shadowOf(manager).setNetworkCapabilities(network, internet)
    }

    private fun showReplaceRoute(opened: Opened) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                SendRoute(
                    navController = rememberNavController(),
                    gate = gate,
                    walletId = opened.walletId,
                    account = opened.accountId,
                    mode = NetworkMode.TESTNET,
                    chainId = SEPOLIA_ID,
                    initialContract = null,
                    scanFirst = false,
                    onLock = {},
                    replaceSendId = send.sendId,
                )
            }
        }
    }

    private fun recordCancel(opened: Opened, sendId: String = send.sendId) {
        val cancel = PreparedSend(
            chain = sepolia, index = 0, from = from, to = from, valueWei = BigInteger.ZERO, nonce = 41, gasLimit = BigInteger.valueOf(21_000),
            maxFeePerGas = BigInteger.valueOf(14_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
            sendId = sendId,
        )
        runBlocking { opened.vault.attempts.recordEvmBroadcast(cancel, cancelTxid, AttemptKind.CANCEL) }
    }

    @Test
    fun aSendOnANetworkThatIsOffSaysLumioCouldNotOpenItNotThatItsAttemptsAreUnreadable() {
        val opened = openVaultWithPendingSend()
        runBlocking { EvmSettingsStore.write(opened.vault.session, settings().copy(enabled = emptySet())) }
        showRoute(opened)

        awaitText("Lumio could not open this send.")
        assertEquals(0, compose.onAllNodesWithText("Lumio cannot show the attempts of this send.").fetchSemanticsNodes().size)
    }

    @Test
    fun theRecipientIsNamedByTheAddressBookOrAsAnOwnAccount() {
        val entry = AddressBookEntry(id = "bob", address = send.to, name = "Bob", label = null)
        assertEquals("Bob" to "Address book", recipientOf(AddressNotes(internal = null, entry = entry)))
        assertEquals("Art 1" to "Your account", recipientOf(AddressNotes(internal = InternalAccount(displayName = "Art 1", autoName = "Ethereum 1", label = null), entry = null)))
        assertEquals(null to null, recipientOf(null))
        // An own account also saved in the Address Book is named as the own account, as the transaction page names it.
        assertEquals("Art 1" to "Your account", recipientOf(AddressNotes(internal = InternalAccount(displayName = "Art 1", autoName = "Ethereum 1", label = null), entry = entry)))
    }

    /** PR #3363 review (lane A): once the history holds an attempt of the send in a block, the route opens that transaction's page in its place. */
    @Test
    fun anAttemptInABlockOpensItsTransactionPageInPlaceOfPendingSend() {
        val opened = openVaultWithPendingSend()
        runBlocking { opened.vault.txs.put(listOf(row(sendTxid, TxStatus.CONFIRMED))) }
        showRouteInGraph(opened)

        awaitText("Transaction page of " + txIdOf(network, sendTxid))
        assertEquals(0, compose.onAllNodesWithText("Sending 0.25 ETH").fetchSemanticsNodes().size)
    }

    /** PR #3363 review (lane A): a send to an own account names it over "Your account" on the screen, not "Not in address book". */
    @Test
    fun aSendToAnOwnAccountNamesItOverYourAccount() {
        val own = PairFixtures.address(signerSeed, 1)
        val toOwn = PreparedSend(
            chain = sepolia, index = 0, from = from, to = own, valueWei = send.valueWei, nonce = 41, gasLimit = send.gasLimit,
            maxFeePerGas = send.maxFeePerGas, maxPriorityFeePerGas = send.maxPriorityFeePerGas, balanceWei = send.balanceWei,
        )
        val opened = openVaultWithPendingSend(toOwn, accounts = 2)
        showRoute(opened, toOwn.sendId)

        awaitText("Art 1")
        awaitText("Your account")
        assertEquals(0, compose.onAllNodesWithText("Not in address book").fetchSemanticsNodes().size)
    }

    /**
     * #3773: Replace Send changed the amount and sent it to an own account. The hero, the To card and the name over it describe the replacement, which
     * is what is pending, not the first attempt.
     */
    @Test
    fun afterAReplacementTheScreenDescribesAndNamesTheReplacement() {
        val opened = openVaultWithPendingSend(accounts = 2)
        runBlocking { opened.vault.attempts.recordEvmBroadcast(replacementToOwn(), "0x" + "44".repeat(32), AttemptKind.REPLACE) }
        showRoute(opened)

        awaitText("Sending 0.1 ETH")
        awaitText("Art 1")
        awaitText("Your account")
        assertEquals(0, compose.onAllNodesWithText("Sending 0.25 ETH").fetchSemanticsNodes().size)
    }

    /**
     * #3773: the first attempt confirmed before the cancel, after a replacement to an own account. The page describes the send that confirmed, and the
     * name over its recipient is that recipient's, never the replacement's.
     */
    @Test
    fun aSendThatConfirmedAfterAReplacementIsDescribedAndNamedAsItWasSent() {
        val opened = openVaultWithPendingSend(accounts = 2)
        runBlocking { opened.vault.attempts.recordEvmBroadcast(replacementToOwn(), "0x" + "44".repeat(32), AttemptKind.REPLACE) }
        recordCancel(opened)
        runBlocking { opened.vault.txs.put(listOf(row(sendTxid, TxStatus.CONFIRMED))) }
        showRoute(opened)

        awaitText("The Cancel Came Too Late")
        awaitText("Sent 0.25 ETH")
        assertEquals(0, compose.onAllNodesWithText("Art 1").fetchSemanticsNodes().size)
    }

    /**
     * PR #3779 review (lane A, #3786): the first attempt, sent to an own account, confirmed before the cancel, after a replacement to another address.
     * The outcome page names the own account over the send that confirmed, so the name over the To card comes from the address the page shows.
     */
    @Test
    fun aLateSendToAnOwnAccountAfterAReplacementIsNamedAsTheOwnAccount() {
        val toOwn = PreparedSend(
            chain = sepolia, index = 0, from = from, to = PairFixtures.address(signerSeed, 1), valueWei = send.valueWei, nonce = 41, gasLimit = send.gasLimit,
            maxFeePerGas = send.maxFeePerGas, maxPriorityFeePerGas = send.maxPriorityFeePerGas, balanceWei = send.balanceWei,
        )
        val replacement = PreparedSend(
            chain = sepolia, index = 0, from = from, to = send.to, valueWei = BigInteger.TEN.pow(17), nonce = 41, gasLimit = send.gasLimit,
            maxFeePerGas = BigInteger.valueOf(3_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(1_100_000_000L), balanceWei = send.balanceWei,
            sendId = toOwn.sendId,
        )
        val opened = openVaultWithPendingSend(toOwn, accounts = 2)
        runBlocking { opened.vault.attempts.recordEvmBroadcast(replacement, "0x" + "44".repeat(32), AttemptKind.REPLACE) }
        recordCancel(opened, toOwn.sendId)
        runBlocking { opened.vault.txs.put(listOf(row(sendTxid, TxStatus.CONFIRMED))) }
        showRoute(opened, toOwn.sendId)

        awaitText("The Cancel Came Too Late")
        awaitText("Sent 0.25 ETH")
        awaitText("Art 1")
        awaitText("Your account")
    }

    /** A replacement of the send at its nonce: 0.1 ETH to account 1, an own account, at a higher fee. */
    private fun replacementToOwn() = PreparedSend(
        chain = sepolia, index = 0, from = from, to = PairFixtures.address(signerSeed, 1), valueWei = BigInteger.TEN.pow(17), nonce = 41,
        gasLimit = send.gasLimit, maxFeePerGas = BigInteger.valueOf(3_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(1_100_000_000L),
        balanceWei = send.balanceWei, sendId = send.sendId,
    )

    /**
     * PR #3363 review (second run, lane A): the screen reads the attempts again each time it comes back into view. A cancel stored while it is out of
     * view shows once the activity is resumed again, with no second cancel offered.
     */
    @Test
    fun itReadsTheAttemptsAgainWhenItComesBackIntoView() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)
        awaitText("Cancel This Send")

        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        runBlocking { opened.vault.attempts.recordEvmBroadcast(cancelOfSend(), cancelTxid, AttemptKind.CANCEL) }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        awaitText("Cancelling Your Send")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
    }

    /**
     * #3379 (Decision 2026-12-10): once the provider answers that it does not know the send and the send's nonce is still unused, Pending Send offers
     * Send Again and Cancel This Send. Send Again sends the send's own signed bytes again, and once the provider holds them the page reads as pending.
     */
    @Test
    fun aSendNoProviderSeesOffersSendAgainOfItsOwnBytes() {
        byHashAnswers = true
        val opened = openVaultWithPendingSend(raw = SEND_RAW)
        showRoute(opened)

        awaitText("None of your providers sees this send now, and nonce 41 is still unused. Send Again sends the same signed transaction again.")
        awaitText("None of your providers sees it now.")
        awaitText("Cancel This Send")
        compose.onNodeWithText("Send Again").performClick()

        awaitText("Waiting for a block.")
        assertEquals(listOf(SEND_RAW.toHex()), posted.toList())
        assertEquals("Sent again.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        assertEquals(0, compose.onAllNodesWithText("Send Again").fetchSemanticsNodes().size)
    }

    /**
     * #3379: with the send and its cancel both gone and the nonce unused, the page offers Send Again, which sends the cancel's bytes (the newest
     * attempt), and Cancel This Send, for a new cancel above both.
     */
    @Test
    fun withItsCancelGoneThePageOffersSendAgainOfTheCancelAndANewCancel() {
        byHashAnswers = true
        val opened = openVaultWithPendingSend(raw = SEND_RAW)
        runBlocking { opened.vault.attempts.recordEvmBroadcast(cancelOfSend(), cancelTxid, AttemptKind.CANCEL, raw = CANCEL_RAW) }
        showRoute(opened)

        awaitText("Cancelling Your Send")
        awaitText("None of your providers sees any of the 2 attempts at nonce 41 now, and the nonce is still unused. Send Again sends attempt 2 again.")
        awaitText("Cancel This Send")
        compose.onNodeWithText("Send Again").performClick()

        compose.waitUntil(timeoutMillis = WAIT_MS) { posted.isNotEmpty() }
        assertEquals(listOf(CANCEL_RAW.toHex()), posted.toList())
    }

    /** #3379: "no longer seen" needs the provider's answer. A read of the attempt that fails, or a provider that holds it, offers no Send Again. */
    @Test
    fun aFailedReadOrAProviderThatHoldsTheSendOffersNoSendAgain() {
        val opened = openVaultWithPendingSend(raw = SEND_RAW)
        recordCancel(opened)
        showRoute(opened)
        awaitText("Cancelling Your Send")
        awaitText("Close")
        assertEquals(0, compose.onAllNodesWithText("Send Again").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)

        byHashAnswers = true
        seen = true
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        awaitText("Can confirm until an attempt uses nonce 41.")
        assertEquals(0, compose.onAllNodesWithText("Send Again").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
    }

    /**
     * #3379 review: a confirmed count that cannot be read is no evidence that the nonce is unused. With every provider answering that it does not know
     * the send, the page stays as before and offers no Send Again.
     */
    @Test
    fun anUnreadableConfirmedCountOffersNoSendAgain() {
        byHashAnswers = true
        countFails = true
        val opened = openVaultWithPendingSend(raw = SEND_RAW)
        showRoute(opened)

        awaitText("Waiting for a block.")
        awaitText("Cancel This Send")
        assertEquals(0, compose.onAllNodesWithText("Send Again").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("None of your providers sees", substring = true).fetchSemanticsNodes().size)
    }

    /**
     * #3379 review: a send no provider sees whose signed bytes are not held (stored before they were kept) gets the note without its Send Again
     * sentence, and Cancel This Send leads, since there is no Send Again.
     */
    @Test
    fun aSendNoProviderSeesWithoutItsBytesOffersNoSendAgain() {
        byHashAnswers = true
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("None of your providers sees this send now, and nonce 41 is still unused.")
        awaitText("Cancel This Send")
        assertEquals(0, compose.onAllNodesWithText("Send Again", substring = true).fetchSemanticsNodes().size)
    }

    /**
     * #3417: the note of a send with a cancel out counts every transaction of the account at the nonce: with another send placed at nonce 41, three
     * are signed, not two.
     */
    @Test
    fun theCancellingNoteCountsAnotherSendAtTheNonce() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        val other = PreparedSend(
            chain = sepolia, index = 0, from = from, to = from, valueWei = BigInteger.ONE, nonce = 41, gasLimit = BigInteger.valueOf(21_000),
            maxFeePerGas = BigInteger.valueOf(30_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
        )
        runBlocking { opened.vault.attempts.recordEvmBroadcast(other, "0x" + "33".repeat(32)) }
        showRoute(opened)

        awaitText("3 attempts are signed and use nonce 41, so only one can confirm. ")
    }

    /** A cancel of the send at 14 gwei, as Lumio stores one it broadcast. */
    private fun cancelOfSend() = PreparedSend(
        chain = sepolia, index = 0, from = from, to = from, valueWei = BigInteger.ZERO, nonce = 41, gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = BigInteger.valueOf(14_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
        sendId = send.sendId,
    )

    private fun openedRowOf(hash: String): LumioTx = row(hash, TxStatus.CONFIRMED)

    private fun row(hash: String, status: TxStatus): LumioTx = LumioTx(
        id = txIdOf(network, hash),
        network = network,
        account = from,
        hash = hash,
        timestampMs = 1_000L,
        asset = TxAsset(null, "ETH", "Sepolia", 18),
        amount = send.valueWei,
        direction = TxDirection.OUT,
        fee = null,
        counterparty = send.to.lowercase(),
        status = status,
        confirmations = if (status == TxStatus.PENDING) 0L else 1L,
        blockNumber = if (status == TxStatus.PENDING) null else 7L,
        inputData = null,
        memo = null,
    )

    private class Opened(val vault: LumioVault, val walletId: String, val accountId: AccountId)

    /** A vault paired with the test key's first [accounts] Ethereum accounts, holding the pending [pending] (0.25 ETH) of account 0 as its first attempt. */
    private fun openVaultWithPendingSend(pending: PreparedSend = send, accounts: Int = 1, raw: ByteArray? = null, signsCancel: Boolean = false): Opened = runBlocking {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, OPENER.toCharArray()))
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        val paired = (0 until accounts).map { PairFixtures.ethereumAccount(it, "Art $it", seed = signerSeed) }
        PairedWallets.save(vault.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(PairFixtures.payloadOf(paired), null))).copy(signsCancel = signsCancel), nowMs = 100L)
        val wallet = assertNotNull(PairedWallets.list(vault.session).singleOrNull())
        EvmSettingsStore.write(vault.session, settings())
        vault.attempts.recordEvmBroadcast(pending, sendTxid, raw = raw)
        Opened(vault, wallet.id, AccountId.of(Networks.evm(SEPOLIA_ID), from))
    }

    private fun showRoute(
        opened: Opened,
        sendId: String = send.sendId,
        historyRefresh: (suspend (LumioVault, NetworkId, String) -> Unit)? = null,
    ) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                PendingSendRoute(
                    navController = rememberNavController(),
                    gate = gate,
                    walletId = opened.walletId,
                    account = opened.accountId,
                    mode = NetworkMode.TESTNET,
                    chainId = SEPOLIA_ID,
                    sendId = sendId,
                    onLock = {},
                    evmReads = reads,
                    historyRefresh = historyRefresh,
                )
            }
        }
    }

    /** The route in a graph that also holds the transaction page, which the route opens in its place once an attempt is in a block. */
    private fun showRouteInGraph(opened: Opened) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                val navController = rememberNavController()
                NavHost(navController, startDestination = "pending") {
                    composable("pending") {
                        PendingSendRoute(
                            navController = navController,
                            gate = gate,
                            walletId = opened.walletId,
                            account = opened.accountId,
                            mode = NetworkMode.TESTNET,
                            chainId = SEPOLIA_ID,
                            sendId = send.sendId,
                            onLock = {},
                            evmReads = reads,
                        )
                    }
                    composable(LumioRoute.TRANSACTION) { entry -> Text("Transaction page of " + entry.arguments?.getString(LumioRoute.TX_ID_ARG)) }
                }
            }
        }
    }

    private fun awaitText(text: String, substring: Boolean = text.endsWith(" ")) {
        runCatching { compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    private fun settings() = EvmSettings(addressCount = 1, enabled = setOf(SEPOLIA_ID), rpc = mapOf(SEPOLIA_ID to rpcInUse(server.url("/").toString())))

    /** Answers as the RPC of Sepolia does: the account's confirmed transaction count and the fees. */
    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            val result = when (Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1)) {
                "eth_chainId" -> "\"0x" + SEPOLIA_ID.toString(16) + "\""
                // The pending count holds the send itself, one above the confirmed count, so a read of the wrong count shows.
                "eth_getTransactionCount" -> if (countFails) return MockResponse.Builder().code(400).build() else "\"0x" + (if ("\"pending\"" in body) confirmedCount + 1 else confirmedCount).toString(16) + "\""
                "eth_feeHistory" -> "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
                "eth_maxPriorityFeePerGas" -> "\"0x3b9aca00\""
                "eth_getBalance" -> "\"0x8ac7230489e80000\""
                "eth_estimateGas" -> "\"0x" + estimate.toString(16) + "\""
                "eth_getTransactionReceipt" -> receipts.entries.firstOrNull { body.contains(it.key) }?.value ?: "null"
                "eth_getTransactionByHash" -> when {
                    !byHashAnswers -> return MockResponse.Builder().code(400).build()
                    seen -> {
                        val hash = Regex("\"params\":\\[\"(0x[0-9a-fA-F]+)\"").find(body)!!.groupValues[1]
                        """{"hash":"$hash","from":"${from.lowercase()}","to":"${from.lowercase()}","value":"0x0"}"""
                    }
                    else -> "null"
                }
                "eth_sendRawTransaction" -> {
                    val hex = Regex("\"params\":\\[\"0x([0-9a-fA-F]+)\"]").find(body)!!.groupValues[1].lowercase()
                    posted += hex
                    seen = true
                    "\"0x" + org.web3j.crypto.Hash.sha3(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()).toHex() + "\""
                }
                else -> return MockResponse.Builder().code(400).build()
            }
            return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
        }
    }

    private companion object {
        const val SEPOLIA_ID = 11_155_111L
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WAIT_MS = 15_000L
        val SEND_RAW = ByteArray(40) { (it + 1).toByte() }
        val CANCEL_RAW = ByteArray(40) { (it + 101).toByte() }
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
