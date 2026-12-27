package app.lumio.send.solana

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.wallet.SolanaWallet
import app.airvault.core.model.AccountId
import app.lensly.DebugBtcFixture
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.app.testVaultGate
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaPriorityFee
import app.lensly.core.solana.SolanaTokenAccounts
import app.lensly.core.ur.SolSignatureEncoder
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.LumioVault
import app.lumio.chains.ChainHoldings
import app.lumio.data.config.ProviderConfig
import app.lumio.data.config.ProviderConfigStore
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.provider.solana.CustomSolanaRpc
import app.lumio.network.NetworkMode
import app.lumio.pair.PairAddressBooks
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.shownRequest
import app.lumio.ui.send.namedWithAddress
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The setup request on screen is the request that Lensly signs, for as long as it is shown. A rebuild on a timer would replace it with a request that has
 * another blockhash and another request ID, so Lensly's answer to the request on screen would be refused as a different request.
 */
@RunWith(RobolectricTestRunner::class)
class SolanaSendRouteTest {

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
    private val blockhashReads = AtomicInteger()
    private val balanceLamports = AtomicLong(5_000_000_000L)
    private val rentReads = AtomicInteger()

    /** While set, the server holds each token read until it is counted down. */
    @Volatile
    private var tokenReadHeld: CountDownLatch? = null

    /** Whether the server fails each balance read. */
    @Volatile
    private var balanceFails = false

    /** The authority of the nonce account the server holds for the sender, or null while it holds none (the one-time setup is pending). */
    @Volatile
    private var nonceAuthority: ByteArray? = null
    private val clock = FakeClock()

    /** The token accounts that the account holds under the program of the request, by program ID. */
    private val tokenAccounts = mutableMapOf<String, String>()

    @Before
    fun start() {
        DebugBtcFixture.take()
        server.dispatcher = rpc()
        server.start()
    }

    @After
    fun stop() {
        server.close()
        DebugBtcFixture.take()
    }

    @Test
    fun aSetupOnScreenIsNotRebuiltWhenItsWindowPasses() {
        val wallet = openVaultWithSolanaWallet()
        goOnline()
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SolanaSendRoute(
                        navController = rememberNavController(),
                        gate = wallet.gate,
                        walletId = wallet.walletId,
                        accountId = wallet.accountId,
                        mode = NetworkMode.TESTNET,
                        onLock = {},
                        io = Dispatchers.Unconfined,
                    )
                }
            }
        }
        typeIntoFirstField(RECIPIENT)
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("AMOUNT · 2 OF 5").fetchSemanticsNodes().isNotEmpty() }
        typeIntoFirstField("0.1")
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Next: Scan Lensly's Reply").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, blockhashReads.get())

        // Longer than the 20-second wait that a rebuild used to run on, so any timer started at the fetch has come due.
        compose.mainClock.advanceTimeBy(21_000L)
        val rebuilt = runCatching { compose.waitUntil(timeoutMillis = 3_000) { blockhashReads.get() > 1 } }.isSuccess

        assertFalse(rebuilt, "The setup on screen was rebuilt at a new blockhash, so the request Lensly answers is no longer the one shown.")
        assertEquals(1, blockhashReads.get())
    }

    @Test
    fun aReviewWithNoOpenVaultIsRefusedBeforeItPlans() {
        // #3226: a broadcast is stored in the vault the route's gate holds. A route whose gate holds no open vault refuses at Review and plans nothing.
        val wallet = openVaultWithSolanaWallet(attached = false)
        goOnline()
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("AMOUNT · 2 OF 5").fetchSemanticsNodes().isNotEmpty() }
        // The balance line is drawn when the read lands, as in the other tests that type an amount: the amount is typed and Review clicked after it.
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().isNotEmpty() }
        typeIntoFirstField("0.1")
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownAny(PREPARE_FAILED) || shownAny("Show to Lensly") }

        assertTrue(shownAny(PREPARE_FAILED), "The Amount page says the send could not be prepared.")
        assertFalse(shownAny("Show to Lensly"), "Review opens for a send whose attempt has no open vault to be stored in.")
        assertEquals(0, blockhashReads.get(), "The send was planned with no open vault to store its attempt in.")
    }

    // The first text field is composed after the route opens; typing before it exists fails on a loaded runner (nightly screenshots, #3452).
    private fun typeIntoFirstField(text: String) {
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(text)
    }

    private fun shownAny(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aSendOpenedOnAHeldTokenStartsOnThatTokenNotOnSol() {
        tokenAccounts[CLASSIC_PROGRAM] = tokenAccount(MINT)
        val wallet = openVaultWithSolanaWallet()
        goOnline()
        showSend(wallet, startKey = MINT)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("AMOUNT · 2 OF 5").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(1, compose.onAllNodesWithText("1.5 ${ChainHoldings.mintName(MINT)} available").fetchSemanticsNodes().size)
    }

    @Test
    fun aSendOpenedOnATokenItDoesNotOfferStaysOnTheRecipientPageWithTheReason() {
        tokenAccounts[TOKEN_2022_PROGRAM] = tokenAccount(MINT)
        val wallet = openVaultWithSolanaWallet()
        goOnline()
        showSend(wallet, startKey = MINT)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("This token cannot be sent from here.").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun theAmountPageReadsTheBalanceAgainWhenItOpens() {
        val wallet = openVaultWithSolanaWallet()
        goOnline()
        // The account's first read (5 SOL) is held at its token read, so the Amount page opens before it lands.
        val tokenRead = CountDownLatch(1).also { tokenReadHeld = it }
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        balanceLamports.set(3_000_000_000L)
        compose.onNodeWithText("Continue").performClick()
        val read = runCatching { compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("3 SOL available").fetchSemanticsNodes().isNotEmpty() } }
        // The first read then lands: it reads the setup's rent after it has stored what it read, so a second rent read means it has stored it.
        tokenRead.countDown()
        compose.waitUntil(timeoutMillis = 10_000) { rentReads.get() >= 2 }
        compose.waitForIdle()

        assertTrue(read.isSuccess, "The Amount page shows no balance read when it opened.")
        assertEquals(1, compose.onAllNodesWithText("3 SOL available").fetchSemanticsNodes().size, "The Amount page shows the balance read before it opened.")
        assertEquals(0, compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().size)
    }

    /**
     * The send draws from one read of the vault's wallets: the account and its name come from it together, so a page never waits on a second read that
     * may fail. The Amount page names the account by the name its pairing carries, not "Account 1" (#3159).
     */
    @Test
    fun theAmountPageNamesTheAccountByThePairedName() {
        val wallet = openVaultWithSolanaWallet()
        goOnline()
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(1, compose.onAllNodesWithText("Solana 0").fetchSemanticsNodes().size, "The Amount page names the account as its pairing does.")
        assertEquals(0, compose.onAllNodesWithText("Account 1").fetchSemanticsNodes().size)
    }

    @Test
    fun aRefusedReviewLeavesUseMaxOnTheBalanceTheReviewRead() {
        val wallet = openVaultWithSolanaWallet()
        nonceAuthority = wallet.key
        goOnline()
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.onAllNodes(hasSetTextAction())[0].assert(hasText(maxText(5_000_000_000L)))

        // The balance drops before the review, so the review refuses the amount Use Max filled from the read the page opened with.
        balanceLamports.set(2_000_000_000L)
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("More than your available", substring = true)).fetchSemanticsNodes().isNotEmpty() }

        assertEquals(1, compose.onAllNodesWithText("2 SOL available").fetchSemanticsNodes().size, "The page still shows the read the review did not use.")
        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.onAllNodes(hasSetTextAction())[0].assert(hasText(maxText(2_000_000_000L)))
    }

    @Test
    fun aReadThatWorksWhenThePageOpensAgainClearsTheWordsOfAFailedOne() {
        val wallet = openVaultWithSolanaWallet()
        goOnline()
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        balanceFails = true
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(READ_FAILED, substring = true).fetchSemanticsNodes().isNotEmpty() }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        balanceFails = false
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(0, compose.onAllNodesWithText(READ_FAILED, substring = true).fetchSemanticsNodes().size, "The page says the network could not be read next to the balance it read")
    }

    /**
     * The send Review heading names no sending account and Lensly's sentence does, so the page says only the amount, address and fee are the ones
     * Lensly shows next (#3278).
     */
    @Test
    fun theSendReviewSaysLenslyShowsTheSameAmountAddressAndFeeNotTheSameSentence() {
        val wallet = openVaultWithSolanaWallet()
        nonceAuthority = wallet.key
        goOnline()
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().isNotEmpty() }
        typeIntoFirstField("0.1")
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(1, compose.onAllNodes(hasText("Send 0.1 SOL to ", substring = true)).fetchSemanticsNodes().size, "The send's own Review page is shown.")
        assertEquals(1, compose.onAllNodesWithText(SAME_AMOUNT).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(SAME_SENTENCE).fetchSemanticsNodes().size, "The page says Lensly shows this same sentence, which names the sender.")
        assertEquals(0, compose.onAllNodesWithText(BOOK_UNREAD).fetchSemanticsNodes().size, "A review whose Address Book was read says it could not be read.")
    }

    /** An Address Book that cannot be read is not an empty one: the review warns that no lookalike check was made and waits for the tick (#3581). */
    @Test
    fun aReviewWhoseAddressBookCannotBeReadWarnsAndWaitsForTheTick() {
        val wallet = openVaultWithSolanaWallet(bookUnread = true)
        nonceAuthority = wallet.key
        goOnline()
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().isNotEmpty() }
        typeIntoFirstField("0.1")
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(1, compose.onAllNodesWithText(BOOK_UNREAD).fetchSemanticsNodes().size, "The review does not say the Address Book could not be read.")
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().size, "Show to Lensly is on while the Address Book warning is not ticked.")
    }

    /**
     * A token send's Review page shows the recipient's wallet address, and Lensly's review shows the send to the recipient's token account, so the page
     * promises only the amount and fee and names the token account (#3280). The route picks the hint: PR #3292 review, lane A finding 1.
     */
    @Test
    fun aTokenSendReviewSaysLenslyShowsTheSendToTheTokenAccount() {
        tokenAccounts[CLASSIC_PROGRAM] = tokenAccount(MINT)
        val wallet = openVaultWithSolanaWallet()
        nonceAuthority = wallet.key
        goOnline()
        showSend(wallet, startKey = MINT)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("1.5 ${ChainHoldings.mintName(MINT)} available").fetchSemanticsNodes().isNotEmpty() }
        typeIntoFirstField("0.5")
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(1, compose.onAllNodesWithText(TOKEN_SEND).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(SAME_AMOUNT).fetchSemanticsNodes().size, "The page says Lensly shows this same address, the wallet's.")
    }

    /** The nonce setup's Review heading is not Lensly's sentence either, so its page makes the same claim as a send's (#3278). */
    @Test
    fun theSetupReviewSaysLenslyShowsTheSameAmountAddressAndFeeNotTheSameSentence() {
        val wallet = openVaultWithSolanaWallet()
        goOnline()
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().isNotEmpty() }
        typeIntoFirstField("0.1")
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(1, compose.onAllNodesWithText("Offline Signing").fetchSemanticsNodes().size, "The nonce setup's Review page is shown.")
        assertEquals(1, compose.onAllNodesWithText(SAME_AMOUNT).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(SAME_SENTENCE).fetchSemanticsNodes().size)
    }

    /** #3810: the review names the cancel the request carries, with the most its fee can be: the base fee and the Priority Fee, which a cancel always has on. */
    @Config(qualifiers = "w411dp-h2000dp-port-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theReviewShowsTheCancelThatTheRequestCarries() {
        openSendReview(signsCancel = true)

        val fee = SOLANA_FEE_LAMPORTS + SolanaCancel.priorityFee(SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT)
        val row = "up to ${SolanaSendInput.format(BigInteger.valueOf(fee))} SOL"
        assertEquals(1, compose.onAllNodesWithText(row, substring = true).fetchSemanticsNodes().size, "The review does not show the cancel.")
        assertEquals(1, compose.onAllNodesWithText("Also signed: a cancel back to this wallet's own address").fetchSemanticsNodes().size)

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Show to Lensly").performClick()
        val request = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(compose.shownRequest())).request
        val cancel = assertNotNull(request.cancelSignData, "The request carries no cancel.")
        // The message of the cancel in the nonce the server holds, with the Priority Fee on, whose fee the row states.
        assertContentEquals(SolanaNonce.cancelMessage(checkNotNull(nonceAuthority), ByteArray(32) { 4 }, priority = true), cancel)
    }

    @Test
    fun aReviewForALenslyThatSignsNoCancelShowsNoCancelRow() {
        openSendReview(signsCancel = false)

        assertEquals(0, compose.onAllNodesWithText("Cancel Fee").fetchSemanticsNodes().size)
    }

    /**
     * The one-time setup pays the account's nonce account, so the pages after signing name each account with its address (#4404). At 420 dpi the setup
     * request's code is not read from the screenshot, so this draws at 480.
     */
    @Config(qualifiers = "w411dp-h2000dp-port-480dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theSetupPagesAfterSigningShowTheAddressWithEachName() {
        val wallet = openVaultWithSolanaWallet()
        openReview(wallet)
        compose.onNodeWithText("Show to Lensly").performClick()
        val request = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(compose.shownRequest())).request
        val privateKey = SolanaAccount.node(PairFixtures.seed, 0).use { it.privateKey() }
        val reply = SolSignatureEncoder.encode(checkNotNull(request.requestId), Ed25519Signer.sign(privateKey, request.signData)).first()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownAny("Send Now") }
        val nonce = Base58.encode(SolanaNonce.accountOf(wallet.key))
        assertTrue(shownAny("to your nonce account (${groupAddress(nonce)})"), "Last Chance names the nonce account without its address.")

        // The server takes no broadcast, so the send fails and its page says where the coins are.
        compose.onNodeWithText("Send Now").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { !shownAny("Send Now") }

        assertTrue(shownAny(namedWithAddress("Solana 0", Base58.encode(wallet.key))), "The failed page names the account without its address.")
    }

    @Test
    fun aCancelledSendShowsTheAddressWithTheAccountName() {
        val wallet = openVaultWithSolanaWallet()
        nonceAuthority = wallet.key
        openReview(wallet)
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownAny("Cancel Send") }
        compose.onNodeWithText("Cancel Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownAny("Nothing was sent.") }

        assertTrue(shownAny("still in ${namedWithAddress("Solana 0", Base58.encode(wallet.key))}."), "The page names the account without its address.")
    }

    private fun openSendReview(signsCancel: Boolean) {
        val wallet = openVaultWithSolanaWallet(signsCancel = signsCancel)
        nonceAuthority = wallet.key
        openReview(wallet)
    }

    /** Sends 0.1 SOL to [RECIPIENT] as far as the review: the one-time setup's while the server holds no nonce account. */
    private fun openReview(wallet: OpenWallet) {
        goOnline()
        showSend(wallet, startKey = SolanaAssets.SOL_KEY)
        typeIntoFirstField(RECIPIENT)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("5 SOL available").fetchSemanticsNodes().isNotEmpty() }
        typeIntoFirstField("0.1")
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Show to Lensly").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun maxText(balance: Long): String = SolanaSendInput.format(BigInteger.valueOf(checkNotNull(SolanaSend.maxLamports(BigInteger.valueOf(balance)))))

    private fun showSend(wallet: OpenWallet, startKey: String) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                SolanaSendRoute(
                    navController = rememberNavController(),
                    gate = wallet.gate,
                    walletId = wallet.walletId,
                    accountId = wallet.accountId,
                    mode = NetworkMode.TESTNET,
                    onLock = {},
                    startKey = startKey,
                    io = Dispatchers.Unconfined,
                )
            }
        }
    }

    private fun tokenAccount(mint: String) =
        """{"pubkey":"$TOKEN_ACCOUNT","account":{"data":{"parsed":{"info":{"mint":"$mint","tokenAmount":{"amount":"1500000","decimals":6}}}}}}"""

    /** The send pages need a connection to review and send, so the test reports one: Robolectric starts with no network. */
    private fun goOnline() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(true)
        val network = checkNotNull(manager.activeNetwork)
        val internet = NetworkCapabilities()
        NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType)
            .invoke(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(network, internet)
    }

    private class OpenWallet(val gate: VaultGate, val walletId: String, val accountId: AccountId, val key: ByteArray)

    /** A vault with one paired wallet that has a Solana account, and the Solana devnet reads sent to the local server. */
    private fun openVaultWithSolanaWallet(attached: Boolean = true, bookUnread: Boolean = false, signsCancel: Boolean = false): OpenWallet {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KDF)
        return runBlocking {
            assertEquals(CreateResult.Created, vault.create(OPENER.toCharArray()))
            val gate = testVaultGate(vault, attach = { if (attached) LumioVault(it, database) else null })
            val session = unlocked(vault.unlock(OPENER.toCharArray()))
            gate.adopt(session, gate.unlockEpoch())
            val payload = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main"), PairFixtures.solanaAccount(0, "Solana 0")))
            PairedWallets.save(session, roundTrip(payload).copy(signsCancel = signsCancel), nowMs = 100L)
            // A books record that does not parse: its version byte is one no Lumio writes.
            if (bookUnread) session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))
            val wallet = PairedWallets.list(session).single()
            ProviderConfigStore(session).save(mapOf(CustomSolanaRpc.idFor("devnet") to ProviderConfig(baseUrl = server.url("/").toString())))
            OpenWallet(
                gate = gate,
                walletId = wallet.id,
                accountId = AccountId.of(Networks.SOL_MAINNET, SolanaWallet.addresses.fromPublicKey(Networks.SOL_MAINNET, wallet.solana.single())),
                key = wallet.solana.single(),
            )
        }
    }

    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            return when {
                body.contains("\"getLatestBlockhash\"") -> {
                    blockhashReads.incrementAndGet()
                    answer("""{"context":{"slot":1},"value":{"blockhash":"$BLOCKHASH","lastValidBlockHeight":250}}""")
                }
                body.contains("\"getBalance\"") && balanceFails -> MockResponse.Builder().code(500).build()
                body.contains("\"getBalance\"") -> answer("""{"context":{"slot":1},"value":${balanceLamports.get()}}""")
                // The recipient has no token account for the mint yet: the send opens one.
                body.contains("\"getAccountInfo\"") && body.contains(RECIPIENT_TOKEN_ACCOUNT) -> answer("""{"context":{"slot":1},"value":null}""")
                body.contains("\"getAccountInfo\"") -> answer("""{"context":{"slot":1},"value":${nonceAuthority?.let(::nonceAccountValue)}}""")
                body.contains("\"getMinimumBalanceForRentExemption\"") -> {
                    rentReads.incrementAndGet()
                    answer("1447680")
                }
                body.contains("\"getTokenAccountsByOwner\"") -> {
                    tokenReadHeld?.await(20, TimeUnit.SECONDS)
                    val held = tokenAccounts.filterKeys { body.contains("\"$it\"") }.values
                    answer("""{"context":{"slot":1},"value":[${held.joinToString(",")}]}""")
                }
                else -> MockResponse.Builder().code(500).build()
            }
        }
    }

    /** The value of a `getAccountInfo` answer for an initialized nonce account of [authority]: version 1, state 1, the authority, a nonce value, a fee. */
    private fun nonceAccountValue(authority: ByteArray): String {
        val data = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(1).put(authority).put(ByteArray(32) { 4 }).putLong(5_000L).array()
        return """{"data":["${Base64.getEncoder().encodeToString(data)}","base64"],"owner":"11111111111111111111111111111111",""" +
            """"lamports":1447680,"executable":false,"rentEpoch":0,"space":80}"""
    }

    private fun answer(result: String) = MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()

    /** The pairing as Lumio reads it: the code is encoded as Lensly writes it, and checked by [PairImport]. */
    private fun roundTrip(payload: PairingPayload): PairingPayload =
        PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null)))

    private fun unlocked(result: UnlockResult): VaultSession {
        assertIs<UnlockResult.Unlocked>(result)
        return result.session
    }

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val BALANCE = "Balance 5 SOL"
        const val READ_FAILED = "The Solana network could not be read. Try again."
        const val PREPARE_FAILED = "The send could not be prepared. Try again."
        const val SAME_AMOUNT = "Lensly shows this same amount, address and fee next."
        const val SAME_SENTENCE = "Lensly shows this same sentence, address and fee next."
        // The words of #3581, written out so the test reads the screen, not the constants it checks.
        const val BOOK_UNREAD = "Lumio could not read your Address Book, so it could not check this address for a lookalike."
        const val BOOK_TICK = "I checked this address myself."
        const val TOKEN_SEND = "Lensly shows this same amount and fee next. It shows the send to the recipient's token account, not to this address."
        const val CLASSIC_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        const val TOKEN_2022_PROGRAM = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
        val MINT: String = Base58.encode(ByteArray(32) { 7 })
        val TOKEN_ACCOUNT: String = Base58.encode(ByteArray(32) { 8 })
        val BLOCKHASH: String = Base58.encode(ByteArray(32) { 5 })
        val RECIPIENT: String = Base58.encode(ByteArray(32) { 9 })
        val RECIPIENT_TOKEN_ACCOUNT: String = Base58.encode(SolanaTokenAccounts.associatedAddress(Base58.decode(RECIPIENT), Base58.decode(MINT)))
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
