package app.lumio.send.algorand

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.core.model.AccountId
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.app.testVaultGate
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.data.MonotonicClock
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.Http
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.provider.algorand.AlgorandAlgod
import app.lumio.data.provider.algorand.AlgorandFormat
import app.lumio.data.sched.Scheduler
import app.lumio.network.NetworkMode
import app.lumio.pair.PairAddressBooks
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.shownRequest
import app.lumio.ui.send.namedWithAddress
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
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
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Amount page of an Algorand send works from the newest read of the balance and the network parameters (#2284): it reads them again when it opens,
 * and after a review it shows the read the review's plan used, whether the review made the plan or refused it. Each test drives the route against a
 * local algod whose answers change between two reads, and takes the values it expects from [algorandAmountValues] of the read that should be shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class AlgorandSendRouteTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val database by lazy { LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "lumio.db")) }

    @After
    fun closeDatabase() {
        database.close()
    }

    private val server = MockWebServer()
    private val schedulerScope = CoroutineScope(SupervisorJob())
    private val accountReads = AtomicInteger()
    private val paramsReads = AtomicInteger()

    // What the local algod answers now. A test changes them between two reads.
    @Volatile private var balance = 5_000_000L

    @Volatile private var feePerByte = 0L

    private val signer: ByteArray = AlgorandAccount.publicKey(PairFixtures.seed, 0)
    private val recipient = ByteArray(32) { 0x42 }

    @Before
    fun start() {
        server.dispatcher = algod()
        server.start()
        goOnline()
    }

    @After
    fun stop() {
        schedulerScope.cancel()
        server.close()
    }

    @Test
    fun theAmountPageReadsTheFundsAgainWhenItOpens() {
        val wallet = openVaultWithAlgorandWallet()
        showSend(wallet)
        typeRecipient()
        awaitRecipientRead()
        val opened = fundsNow()

        balance = 3_000_000L // spent from elsewhere while the recipient page is open
        feePerByte = 10L
        compose.onNodeWithText("Continue").performClick()

        val expected = valuesOf(fundsNow(), "")
        assertNotEquals(valuesOf(opened, "").balance, expected.balance)
        awaitText(checkNotNull(expected.balance))
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("1")
        awaitText(AlgorandFormat.amount(checkNotNull(valuesOf(fundsNow(), "1").fee)))
        awaitText(checkNotNull(valuesOf(fundsNow(), "1").leaves))
    }

    @Test
    fun aSendInAPendingSendsLeaseTakesUseMaxAndTheLeftoverFromTheSlotFee() {
        val funds = fundsNow()
        val slotFee = BigInteger.valueOf(10_000L)
        val values = algorandAmountValues(funds, signer, recipient, "1", AlgorandAssets.native) { slotFee }

        assertEquals(slotFee, values.fee)
        assertEquals(funds.balance - funds.minimum - slotFee, values.max, "Use Max leaves room for the slot fee")
        assertEquals("Leaves ${AlgorandFormat.amount(funds.balance - BigInteger.valueOf(1_000_000L) - slotFee)} after the fee", values.leaves)
    }

    @Test
    fun aReviewWithNoOpenVaultIsRefusedBeforeItPlans() {
        // #3226: a broadcast is stored in the vault the route's gate holds. A route whose gate holds no open vault refuses at Review and plans nothing.
        val wallet = openVaultWithAlgorandWallet(attached = false)
        showSend(wallet)
        openAmountPage()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("1")
        compose.onNodeWithText("Review").performClick()
        awaitOn("the refusal or the review") {
            compose.onAllNodesWithText(PREPARE_FAILED, substring = true).fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().isNotEmpty()
        }

        assertTrue(compose.onAllNodesWithText(PREPARE_FAILED, substring = true).fetchSemanticsNodes().isNotEmpty(), "The Amount page says the send could not be prepared.")
        assertEquals(0, compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().size, "Review opens for a send whose attempt has no open vault to be stored in.")
    }

    @Test
    fun afterAReviewTheAmountPageShowsTheValuesOfTheReadThePlanUsed() {
        val wallet = openVaultWithAlgorandWallet()
        showSend(wallet)
        openAmountPage()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("1")
        val before = valuesOf(fundsNow(), "1")
        awaitText(checkNotNull(before.leaves))

        balance = 4_000_000L // the balance and the fee per byte move between the Amount page's read and the review's
        feePerByte = 10L
        val atReview = valuesOf(fundsNow(), "1")
        assertNotEquals(before.fee, atReview.fee)
        compose.onNodeWithText("Review").performClick()
        awaitText("Show to Lensly")
        val planFee = AlgorandFormat.amount(checkNotNull(atReview.fee))
        assertEquals(1, compose.onAllNodesWithText(planFee).fetchSemanticsNodes().size, "The review shows the fee of its plan.")

        compose.onNodeWithText("Edit").performClick()

        awaitText(checkNotNull(atReview.leaves))
        assertEquals(1, compose.onAllNodesWithText(planFee).fetchSemanticsNodes().size, "The Amount page shows the fee of the plan's read.")
        assertEquals(1, compose.onAllNodesWithText(checkNotNull(atReview.balance)).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(checkNotNull(before.leaves)).fetchSemanticsNodes().size)
        useMax()
        awaitField(AlgorandAssets.text(checkNotNull(atReview.max), 6))
    }

    @Test
    fun aRefusedUseMaxLeavesTheAmountPageOnTheFreshRead() {
        val wallet = openVaultWithAlgorandWallet()
        showSend(wallet)
        openAmountPage()
        val opened = valuesOf(fundsNow(), "")
        useMax()
        val filled = AlgorandAssets.text(checkNotNull(opened.max), 6)
        awaitField(filled)

        balance = 3_000_000L // the account is spent down between Use Max and the review
        feePerByte = 10L
        val fresh = valuesOf(fundsNow(), filled)
        compose.onNodeWithText("Review").performClick()

        // The review refuses, so the Amount page stays, and its Use Max and fee now come from the read the review made. The line under the
        // amount shows the review's refusal, as before the fresh read, not the local check against the fresh Use Max (decision 2026-12-08).
        val freshMax = checkNotNull(fresh.max)
        // The line under the amount starts with its alert mark.
        awaitText(NOT_ENOUGH, substring = true)
        assertEquals(0, compose.onAllNodesWithText("More than your available", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText(AlgorandFormat.amount(checkNotNull(fresh.fee))).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText(checkNotNull(fresh.balance)).fetchSemanticsNodes().size)
        useMax()
        awaitField(AlgorandAssets.text(freshMax, 6))
    }

    /**
     * The send Review heading names no sending account and Lensly's sentence does, so the page says only the amount, address and fee are the ones
     * Lensly shows next (#3278).
     */
    @Test
    fun theReviewSaysLenslyShowsTheSameAmountAddressAndFeeNotTheSameSentence() {
        val wallet = openVaultWithAlgorandWallet()
        showSend(wallet)
        openAmountPage()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("1")
        awaitText(checkNotNull(valuesOf(fundsNow(), "1").leaves))
        compose.onNodeWithText("Review").performClick()
        awaitText("Show to Lensly")

        assertEquals(1, compose.onAllNodes(hasText("Send 1 ALGO to ", substring = true)).fetchSemanticsNodes().size, "The send's Review page is shown.")
        assertEquals(1, compose.onAllNodesWithText(SAME_AMOUNT).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(SAME_SENTENCE).fetchSemanticsNodes().size, "The page says Lensly shows this same sentence, which names the sender.")
        assertEquals(0, compose.onAllNodesWithText(BOOK_UNREAD).fetchSemanticsNodes().size, "A review whose Address Book was read says it could not be read.")
    }

    /** An Address Book that cannot be read is not an empty one: the review warns that no lookalike check was made and waits for the tick (#3581). */
    @Test
    fun aReviewWhoseAddressBookCannotBeReadWarnsAndWaitsForTheTick() {
        val wallet = openVaultWithAlgorandWallet(bookUnread = true)
        showSend(wallet)
        openAmountPage()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("1")
        awaitText(checkNotNull(valuesOf(fundsNow(), "1").leaves))
        compose.onNodeWithText("Review").performClick()
        awaitText("Show to Lensly")

        awaitText(BOOK_UNREAD)
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().size, "Show to Lensly is on while the Address Book warning is not ticked.")
    }

    /**
     * An opt-in's Review page promises only the asset and fee: Lensly's review of an opt-in shows no amount and no receiver (#3280). The route picks
     * the hint: PR #3292 review, lane A finding 2.
     */
    @Test
    fun theOptInReviewSaysLenslyShowsTheSameAssetAndFee() {
        val wallet = openVaultWithAlgorandWallet()
        showSend(wallet, optInAssetId = ASSET_ID)
        awaitText("Show to Lensly")

        assertEquals(1, compose.onAllNodesWithText(OPT_IN).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(SAME_AMOUNT).fetchSemanticsNodes().size, "The page says Lensly shows an amount and an address.")
    }

    /** A cancelled opt-in says where the coins still are: the account's name with its address (#4404). */
    @Test
    fun aCancelledOptInShowsTheAddressWithTheAccountName() {
        showSend(openVaultWithAlgorandWallet(), optInAssetId = ASSET_ID)
        awaitText("Show to Lensly")
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Show to Lensly").performClick()
        awaitText("Cancel Send")
        compose.onNodeWithText("Cancel Send").performClick()
        awaitText("Nothing was sent.", substring = true)

        val account = namedWithAddress("Algorand 0", AlgorandAccount.addressOf(signer))
        assertEquals(1, compose.onAllNodesWithText("still in $account.", substring = true).fetchSemanticsNodes().size, "The page names the account without its address.")
    }

    /** The funds the local algod answers now, as [AlgorandSend.funds] reads them. */
    private fun fundsNow(): AlgorandFunds = AlgorandFunds(
        balance = BigInteger.valueOf(balance),
        params = AlgorandSuggestedParams(
            genesisId = "testnet-v1.0",
            genesisHash = java.util.Base64.getDecoder().decode(GENESIS_HASH),
            lastRound = ROUND,
            feePerByte = feePerByte,
            minFee = 1_000L,
        ),
    )

    private fun valuesOf(funds: AlgorandFunds, amount: String): AlgorandAmountValues =
        algorandAmountValues(funds, signer, recipient, amount, AlgorandAssets.native)

    /** Presses Use Max by its action: the text action can sit below the fold of the small test screen. */
    private fun useMax() {
        compose.onNode(hasText("Use Max") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    /** Types the recipient once the route has loaded its wallet and shows the recipient page. */
    private fun typeRecipient() {
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(AlgoAddress.encode(recipient))
    }

    /** #3810: the review names the cancel the request carries, with its fee: ten times the minimum fee of 1,000 microAlgos. */
    @Config(qualifiers = "w411dp-h2000dp-port-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theReviewShowsTheCancelThatTheRequestCarries() {
        openSendReview(signsCancel = true)

        val row = "up to ${AlgorandFormat.amount(BigInteger.valueOf(10_000L))}"
        assertEquals(1, compose.onAllNodesWithText(row, substring = true).fetchSemanticsNodes().size, "The review does not show the cancel.")
        assertEquals(1, compose.onAllNodesWithText("Also signed: a cancel back to this wallet's own address").fetchSemanticsNodes().size)

        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Show to Lensly").performClick()
        val request = assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(compose.shownRequest())).request
        val cancel = assertNotNull(request.cancelSignData, "The request carries no cancel.")
        assertEquals(10_000L, AlgoTxnDecoder.decode(cancel).fee.toLong(), "The request does not carry the cancel of the row.")
    }

    @Test
    fun aReviewForALenslyThatSignsNoCancelShowsNoCancelRow() {
        openSendReview(signsCancel = false)

        assertEquals(0, compose.onAllNodesWithText("Cancel Fee").fetchSemanticsNodes().size)
    }

    private fun openSendReview(signsCancel: Boolean) {
        showSend(openVaultWithAlgorandWallet(signsCancel = signsCancel))
        openAmountPage()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("1")
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
        awaitText("Show to Lensly")
    }

    private fun openAmountPage() {
        typeRecipient()
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        awaitText(checkNotNull(valuesOf(fundsNow(), "").balance))
    }

    /**
     * Waits until the read the recipient page made when it opened has been answered and stored: its two account reads (balance, opted-in assets) and
     * its parameters read, then a pause for the answers to reach the page.
     */
    private fun awaitRecipientRead() {
        compose.waitUntil(timeoutMillis = WAIT_MS) { accountReads.get() >= 2 && paramsReads.get() >= 1 }
        Thread.sleep(SETTLE_MS)
        compose.waitForIdle()
    }

    private fun awaitText(text: String, substring: Boolean = false) =
        awaitOn("text \"$text\"") { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun awaitField(text: String) =
        awaitOn("amount \"$text\"") { compose.onAllNodes(hasSetTextAction() and hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    /** Waits for [condition], and names what was awaited and what the screen shows when it never holds. */
    private fun awaitOn(what: String, condition: () -> Boolean) {
        runCatching { compose.waitUntil(timeoutMillis = WAIT_MS, condition = condition) }.onFailure {
            throw AssertionError("No $what on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    private fun showSend(wallet: OpenWallet, optInAssetId: ULong? = null) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                AlgorandSendRoute(
                    navController = rememberNavController(),
                    gate = wallet.gate,
                    mode = NetworkMode.TESTNET,
                    walletId = wallet.walletId,
                    account = wallet.accountId,
                    onLock = {},
                    readScheduler = scheduler(),
                    optInAssetId = optInAssetId,
                )
            }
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

    /** Answers as algod does, with the balance and the fee per byte the test holds at the moment of each read. */
    private fun algod(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when {
            request.target.startsWith("/v2/accounts/") -> {
                accountReads.incrementAndGet()
                MockResponse.Builder().body("""{"amount":$balance,"assets":[]}""").build()
            }
            request.target == "/v2/transactions/params" -> {
                paramsReads.incrementAndGet()
                MockResponse.Builder().body(
                    """{"genesis-id":"testnet-v1.0","genesis-hash":"$GENESIS_HASH","last-round":$ROUND,"fee":$feePerByte,"min-fee":1000}""",
                ).build()
            }
            request.target == "/v2/assets/$ASSET_ID" ->
                MockResponse.Builder().body("""{"index":$ASSET_ID,"params":{"decimals":6,"unit-name":"USDC","name":"USD Coin"}}""").build()
            else -> MockResponse.Builder().code(404).build()
        }
    }

    /** The send pages need a connection to review, so the test reports one: Robolectric starts with no network. */
    private fun goOnline() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(true)
        val network = checkNotNull(manager.activeNetwork)
        val internet = NetworkCapabilities()
        NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType)
            .invoke(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(network, internet)
    }

    private class OpenWallet(val gate: VaultGate, val walletId: String, val accountId: AccountId)

    /** A vault with one paired wallet that has Algorand account 0. */
    private fun openVaultWithAlgorandWallet(attached: Boolean = true, bookUnread: Boolean = false, signsCancel: Boolean = false): OpenWallet {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF)
        return runBlocking {
            assertEquals(CreateResult.Created, vault.create(OPENER.toCharArray()))
            val gate = testVaultGate(vault, attach = { if (attached) LumioVault(it, database) else null })
            val result = vault.unlock(OPENER.toCharArray())
            assertIs<UnlockResult.Unlocked>(result)
            val session: VaultSession = result.session
            gate.adopt(session, gate.unlockEpoch())
            val payload = PairFixtures.payloadOf(listOf(PairFixtures.algorandAccount(0, "Algorand 0")))
            PairedWallets.save(session, roundTrip(payload).copy(signsCancel = signsCancel), nowMs = 100L)
            // A books record that does not parse: its version byte is one no Lumio writes.
            if (bookUnread) session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))
            val wallet = assertNotNull(PairedWallets.list(session).singleOrNull())
            OpenWallet(gate, wallet.id, AccountId.of(Networks.ALGO_TESTNET, AlgorandAccount.addressOf(signer)))
        }
    }

    /** The pairing as Lumio reads it: the code is encoded as Lensly writes it, and checked by [PairImport]. */
    private fun roundTrip(payload: PairingPayload): PairingPayload =
        PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null)))

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val NOT_ENOUGH = "The account cannot pay this amount, the fee and the minimum balance that must stay in it. Lower the amount."
        const val GENESIS_HASH = "SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="
        const val ROUND = 61_000_000L
        const val WAIT_MS = 10_000L
        const val PREPARE_FAILED = "The send could not be prepared. Try again."
        const val SETTLE_MS = 500L
        const val SAME_AMOUNT = "Lensly shows this same amount, address and fee next."
        const val SAME_SENTENCE = "Lensly shows this same sentence, address and fee next."
        // The words of #3581, written out so the test reads the screen, not the constants it checks.
        const val BOOK_UNREAD = "Lumio could not read your Address Book, so it could not check this address for a lookalike."
        const val BOOK_TICK = "I checked this address myself."
        const val OPT_IN = "Lensly shows this same asset and fee next."
        const val ASSET_ID = 10_458_941UL
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
