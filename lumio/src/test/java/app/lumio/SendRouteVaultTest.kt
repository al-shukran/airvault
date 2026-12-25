package app.lumio

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.compose.ui.text.TextLayoutResult
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmSignResponse
import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.evm.signer.signedFields
import app.airvault.core.model.AccountId
import app.lensly.DebugBtcFixture
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.partsOf
import app.lensly.app.testVaultGate
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.DEFAULT_MAX_FRAGMENT
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.framesOf
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmFormat
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.EvmSend
import app.lumio.evm.EvmSentNonces
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendPreparation
import app.lumio.evm.rpcInUse
import app.lumio.network.NetworkMode
import app.lumio.pair.PairAddressBooks
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.send.cancel.EvmFee
import app.lumio.tokens.CachedTokenBalance
import app.lumio.tokens.CustomTokenStore
import app.lumio.tokens.Token
import app.lumio.tokens.TokenBalanceCache
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The EVM send route and the vault its gate holds (#3226): a send is prepared only while the gate holds this session's LumioVault, the store its
 * broadcast is recorded in. Lumio's own gate always attaches one (LumioApp.openVault), so the refusal is fail-closed defence for a gate without it.
 */
@RunWith(CborRobolectricRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class SendRouteVaultTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()

    /** The RPC calls the route made, of any method. */
    private val calls = AtomicInteger()

    /** What the stand-in RPC answers to a token's balanceOf: null refuses the call. */
    @Volatile
    private var tokenBalance: BigInteger? = null

    /** While set, the stand-in RPC holds its balanceOf answer until the latch is released. */
    @Volatile
    private var holdBalance: CountDownLatch? = null
    private val database by lazy { LumioDatabase.open(ApplicationProvider.getApplicationContext(), File(tmp.root, "lumio.db")) }

    @Before
    fun start() {
        server.dispatcher = rpc()
        server.start()
        goOnline()
    }

    @After
    fun stop() {
        server.close()
        database.close()
    }

    @Test
    fun anAmountWithNoOpenVaultIsRefusedBeforeItIsPrepared() {
        showSend(openVaultWithEthereumWallet(attached = false))
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown(PREPARE_FAILED) || reviewEnabled() }

        assertTrue(shown(PREPARE_FAILED), "The Amount page says the send could not be prepared.")
        assertFalse(reviewEnabled(), "Review is offered for a send whose attempt has no open vault to be stored in.")
        assertEquals(0, calls.get(), "The send was prepared on the network with no open vault to store its attempt in.")
    }

    @Test
    fun anAmountWithTheOpenVaultIsPreparedOnTheNetwork() {
        // The control: the same page with the gate's LumioVault attached prepares the send, so the refusal above comes from the missing vault.
        showSend(openVaultWithEthereumWallet(attached = true))
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown(PREPARE_FAILED) || reviewEnabled() }

        assertTrue(reviewEnabled(), "Review is offered once the send is prepared. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}")
        assertTrue(calls.get() > 0, "The send is prepared on the network.")
    }

    /**
     * The Review heading names the sending account by the name the pairing carried, which a rename on Lensly after the pairing makes stale, so the page
     * promises only the amount, address and fee that Lensly shows next, not its sentence (#3277).
     */
    @Test
    fun theReviewSaysLenslyShowsTheSameAmountAddressAndFeeNotTheSameSentence() {
        showSend(openVaultWithEthereumWallet(attached = true))
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Show to Lensly") }

        assertTrue(shown("Send 0.01 ETH from "), "The send's Review page is shown. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}")
        assertTrue(shown(SAME_AMOUNT), "The Review page does not say Lensly shows the same amount, address and fee.")
        assertFalse(shown(SAME_SENTENCE), "The page says Lensly shows this same sentence, which names the account by its paired name.")
        assertFalse(shown(BOOK_UNREAD), "A review whose Address Book was read says it could not be read.")
    }

    /** An Address Book that cannot be read is not an empty one: the review warns that no lookalike check was made and waits for the tick (#3581). */
    @Test
    fun aReviewWhoseAddressBookCannotBeReadWarnsAndWaitsForTheTick() {
        showSend(openVaultWithEthereumWallet(attached = true, bookUnread = true))
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Show to Lensly") }

        assertTrue(shown(BOOK_UNREAD), "The review does not say the Address Book could not be read. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}")
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(showEnabled(), "Show to Lensly is on while the Address Book warning is not ticked.")
    }

    /** #3695: on the real send route, a code that is not part of Lensly's reply shows the line and Start Scan Again, which starts the scan again. */
    @Test
    fun aCodeThatIsNotPartOfTheReplyShowsStartScanAgain() {
        showSend(openVaultWithEthereumWallet(attached = true))
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Next: Scan Lensly's Reply") }
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", NotPartScan.REPLY))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        NotPartScan.assertStartScanAgain(compose)
    }

    /**
     * Decision 2026-12-10 (#3346): Cancel Send on "This Signature Is for a Different Send" leaves the send, back to where it started. Lensly's reply
     * was read there, so the page "Lensly Didn't Sign", which says no signature reached Lumio, never shows.
     */
    @Test
    fun cancelSendAfterASignatureForAnotherSendLeavesTheSend() {
        DebugBtcFixture.take()
        lateinit var nav: NavHostController
        val wallet = openVaultWithEthereumWallet(attached = true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    nav = rememberNavController()
                    NavHost(nav, startDestination = START) {
                        composable(START) { Text(START) }
                        composable(SEND) { sendRouteOf(wallet, nav) }
                    }
                    LaunchedEffect(Unit) { nav.navigate(SEND) }
                }
            }
        }
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Next: Scan Lensly's Reply") }
        // A signature that answers another request: the send's own request ID is random, so this one is never it.
        val reply = partsOf(EthSignatureEncoder.encode(ByteArray(16) { 7 }, ByteArray(65) { 1 })).joinToString(" ")
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("This Signature Is for a Different Send") }
        // #3762: the body names the sending account with its full address, in the address face.
        val sender = groupAddress(wallet.accountId.caip10.substringAfterLast(':'))
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Nothing was sent", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val body = layouts.single().layoutInput.text
        val start = body.text.indexOf(sender, ignoreCase = true)
        assertTrue(start >= 0, "The mismatch body does not show the sender's address ${sender}: ${body.text}")
        assertEquals(
            ClearAirType.address.fontFamily,
            body.spanStyles.lastOrNull { it.start <= start && it.end >= start + sender.length }?.item?.fontFamily,
            "The sender's address in the mismatch body is not in the address face.",
        )

        compose.onNodeWithText("Cancel Send").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { nav.currentDestination?.route == START }
        compose.waitForIdle()
        assertFalse(shown("Lensly Didn't Sign"), "A cancel after Lensly's reply was read says Lensly did not sign.")
        DebugBtcFixture.take()
    }

    /**
     * #3766: Cancel Send on Show to Lensly leaves the send with "Lensly Didn't Sign". Its body names the sending account with its full address, in the
     * address face, as the Review names it.
     */
    @Test
    fun declinedPageNamesTheSenderWithItsFullAddressInTheAddressFace() {
        DebugBtcFixture.take()
        lateinit var nav: NavHostController
        val wallet = openVaultWithEthereumWallet(attached = true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    nav = rememberNavController()
                    NavHost(nav, startDestination = START) {
                        composable(START) { Text(START) }
                        composable(SEND) { sendRouteOf(wallet, nav) }
                    }
                    LaunchedEffect(Unit) { nav.navigate(SEND) }
                }
            }
        }
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Next: Scan Lensly's Reply") }
        compose.onNodeWithText("Cancel Send").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Lensly Didn't Sign, and That's Fine") }
        val sender = groupAddress(wallet.accountId.caip10.substringAfterLast(':'))
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Nothing was sent", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val body = layouts.single().layoutInput.text
        val start = body.text.indexOf(sender, ignoreCase = true)
        assertTrue(start >= 0, "The declined body does not show the sender's address ${sender}: ${body.text}")
        assertEquals(
            ClearAirType.address.fontFamily,
            body.spanStyles.lastOrNull { it.start <= start && it.end >= start + sender.length }?.item?.fontFamily,
            "The sender's address in the declined body is not in the address face.",
        )
        DebugBtcFixture.take()
    }

    /**
     * #3763: Back on the scan page while Lensly's reply is still checked leaves that scan. The check that finishes afterwards changes nothing: the page
     * stays on Show to Lensly and never moves on to the result of the scan that was left, here "This Signature Is for a Different Send".
     */
    @Test
    fun backWhileTheReplyIsCheckedKeepsTheShowPage() {
        DebugBtcFixture.take()
        val check = Executors.newSingleThreadExecutor()
        val release = CountDownLatch(1)
        // The check of the reply waits behind this task until the test releases it, as a slow check does.
        check.execute { release.await() }
        try {
            val wallet = openVaultWithEthereumWallet(attached = true)
            compose.setContent { LumenTheme { ClearAirTheme { sendRouteOf(wallet, rememberNavController(), check.asCoroutineDispatcher()) } } }
            typeAmount()
            compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
            compose.onNodeWithText("Review").performClick()
            compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
            compose.onNodeWithText("Show to Lensly").performClick()
            compose.waitUntil(timeoutMillis = WAIT_MS) { shown(SCAN_NEXT) }
            // A signature that answers another request: its check ends on the mismatch page, which shows only if the check's result is applied.
            val reply = partsOf(EthSignatureEncoder.encode(ByteArray(16) { 7 }, ByteArray(65) { 1 })).joinToString(" ")
            DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
            compose.onNodeWithText(SCAN_NEXT).performClick()
            compose.waitUntil(timeoutMillis = WAIT_MS) { shown(SIGNATURE_READ) }

            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            Snapshot.sendApplyNotifications()
            compose.waitUntil(timeoutMillis = WAIT_MS) { shown(SCAN_NEXT) }
            release.countDown()
            // The check has ended once a task queued after it runs; its result then reaches the page on the main thread.
            check.submit {}.get(WAIT_MS, TimeUnit.MILLISECONDS)
            compose.waitForIdle()

            assertFalse(shown(MISMATCH), "The check of a scan left with Back moved the page on to its result.")
            assertTrue(shown(SCAN_NEXT), "Back during the check did not keep the Show to Lensly page. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}")
        } finally {
            release.countDown()
            check.shutdown()
            DebugBtcFixture.take()
        }
    }

    /**
     * #3576, #3583: on the real send route, a record of earlier sends that does not parse shows its warning with the tick, and Show to Lensly stays off
     * while the check runs and until the tick.
     */
    @Test
    fun aSendWhoseRecordOfEarlierSendsCannotBeReadNeedsTheTickBeforeShowToLensly() {
        val wallet = openVaultWithEthereumWallet(attached = true)
        wallet.session.putVaultRecord(EvmSentNonces.RECORD, "not a record".encodeToByteArray())
        showSend(wallet)
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        // The check reads the record under the session's lock, so holding it keeps the check running while the Review page is shown.
        synchronized(wallet.session) {
            compose.onNodeWithText("Review").performClick()
            compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Show to Lensly") }
            assertFalse(showEnabled(), "Show to Lensly is enabled before the check of an own pending send is done.")
        }
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown(UNREADABLE) }

        assertTrue(shown(EvmOwnPending.HINT), "The hint to tick the box is not shown.")
        assertFalse(showEnabled(), "Show to Lensly is enabled before the tick.")
        compose.onNodeWithText(EvmOwnPending.TICK).performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
    }

    /**
     * #3778: a send that Lensly signs for the route's request reaches the Signed branch, and the failed page that the node's refusal leads to names the
     * sender with its full address in the address face (#3766). The request ID is the test's, so the reply answers the request the route made.
     */
    @Test
    fun aSignedSendTheNodeRefusesNamesTheSenderOnItsFailedPage() {
        DebugBtcFixture.take()
        val requestId = ByteArray(16) { 7 }
        val wallet = openVaultWithEthereumWallet(attached = true, seed = Mnemonic.toSeed(EvmFixtures.artMnemonic))
        lateinit var nav: NavHostController
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    nav = rememberNavController()
                    NavHost(nav, startDestination = START) {
                        composable(START) { Text(START) }
                        composable(SEND) { sendRouteOf(wallet, nav, newRequestId = { requestId.copyOf() }) }
                    }
                    LaunchedEffect(Unit) { nav.navigate(SEND) }
                }
            }
        }
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown(SCAN_NEXT) }
        val reply = partsOf(EthSignatureEncoder.encode(requestId, signatureOf(preparedSend(wallet)))).joinToString(" ")
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText(SCAN_NEXT).performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Send Now") }
        // The node refuses the broadcast, so the send ends on its failed page, which says the amount is still in the account.
        compose.onNodeWithText("Send Now").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("still in") }

        val sender = groupAddress(wallet.accountId.caip10.substringAfterLast(':'))
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("still in", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val body = layouts.single().layoutInput.text
        val start = body.text.indexOf(sender, ignoreCase = true)
        assertTrue(start >= 0, "The failed page does not show the sender's address ${sender}: ${body.text}")
        assertEquals(
            ClearAirType.address.fontFamily,
            body.spanStyles.lastOrNull { it.start <= start && it.end >= start + sender.length }?.item?.fontFamily,
            "The sender's address on the failed page is not in the address face.",
        )
        DebugBtcFixture.take()
    }

    /**
     * AV-002: a reply with a map key no released Lensly writes is refused for a wallet whose pairing did not announce that its Lensly may add keys.
     * The scan stays on its page with the refusal, and no signed page opens.
     */
    @Test
    fun anUnknownMapKeyInTheReplyIsRefusedForAPairingThatDidNotAnnounceIt() {
        DebugBtcFixture.take()
        val requestId = ByteArray(16) { 7 }
        val wallet = openVaultWithEthereumWallet(attached = true, seed = Mnemonic.toSeed(EvmFixtures.artMnemonic))
        scanReply(wallet, requestId, replyWithUnknownKey(wallet, requestId))

        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("This code is not a signature from Lensly.") }
        assertFalse(shown("Send Now"), "An unknown map key reached the signed page for an unannounced Lensly.")
        DebugBtcFixture.take()
    }

    /** AV-002: the same reply is read for a wallet whose pairing announced that its Lensly may add keys (pairing feature 2). */
    @Test
    fun anUnknownMapKeyInTheReplyIsReadForAPairingThatAnnouncedIt() {
        DebugBtcFixture.take()
        val requestId = ByteArray(16) { 8 }
        val wallet = openVaultWithEthereumWallet(
            attached = true,
            seed = Mnemonic.toSeed(EvmFixtures.artMnemonic),
            mayAddSignatureKeys = true,
        )
        scanReply(wallet, requestId, replyWithUnknownKey(wallet, requestId))

        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Send Now") }
        DebugBtcFixture.take()
    }

    /** Opens a send for [wallet], walks to the scan and offers [reply] as the code the camera reads. */
    private fun scanReply(wallet: OpenWallet, requestId: ByteArray, reply: String) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    val nav = rememberNavController()
                    NavHost(nav, startDestination = START) {
                        composable(START) { Text(START) }
                        composable(SEND) { sendRouteOf(wallet, nav, newRequestId = { requestId.copyOf() }) }
                    }
                    LaunchedEffect(Unit) { nav.navigate(SEND) }
                }
            }
        }
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown(SCAN_NEXT) }
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText(SCAN_NEXT).performClick()
    }

    /** The reply of [wallet] to [requestId] with an extra map key that no released Lensly writes. */
    private fun replyWithUnknownKey(wallet: OpenWallet, requestId: ByteArray): String {
        val cbor = EvmSignResponse.cbor(requestId, signatureOf(preparedSend(wallet)))
        val dict = assertIs<Cbor.Dict>(Cbor.decode(cbor))
        val withKey = Cbor.encode(Cbor.Dict(dict.entries + (Cbor.Uint(1000L) to Cbor.Uint(0))))
        return partsOf(framesOf(UR(EvmSignResponse.UR_TYPE, withKey), DEFAULT_MAX_FRAGMENT)).joinToString(" ")
    }

    /** #3810: the review names the cancel the request carries, with the most its fee can be, and only for a Lensly that signs one. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theReviewShowsTheCancelThatTheRequestCarries() {
        val wallet = openVaultWithEthereumWallet(attached = true, signsCancel = true)
        showSend(wallet)
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Show to Lensly") }

        val send = preparedSend(wallet)
        val cancel = checkNotNull(EvmCancel.presigned(send, EvmFee(send.maxFeePerGas, send.maxPriorityFeePerGas), true))
        assertTrue(shown(cancelRow(cancel.maxFeeWei)), "The review does not show the cancel. ${compose.onRoot(useUnmergedTree = true).printToString()}")
        assertTrue(shown("Also signed: a cancel back to this wallet's own address"), "The cancel row does not say where the cancel goes.")
        assertEquals(cancel.maxFeeWei, shownCancelFee(), "The request does not carry the cancel of the row.")
    }

    @Test
    fun aReviewForALenslyThatSignsNoCancelShowsNoCancelRow() {
        showSend(openVaultWithEthereumWallet(attached = true))
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Show to Lensly") }

        assertFalse(shown("Cancel Fee"), "A request with no cancel shows a cancel row.")
    }

    /** #3810: after a fee edit, the cancel is priced from the edited fee: the Fast stop of 10 gwei with a 5 gwei tip is 15 gwei on 21,000 gas. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun afterAFeeEditTheCancelRowFollowsTheEditedFee() {
        val wallet = openVaultWithEthereumWallet(attached = true, signsCancel = true)
        val fields = EvmAdvanced.fieldsOf(preparedSend(wallet))
        showSend(wallet)
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onAllNodesWithText("Network Fee")[0].performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Advanced") }
        compose.onNodeWithText("Advanced").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasText(fields.maxFeeGwei)).performTextReplacement("10")
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasText(fields.maxPriorityGwei)).performTextReplacement("5")
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        Snapshot.sendApplyNotifications()
        compose.waitUntil(timeoutMillis = WAIT_MS) { !shown("Changes apply when you close this sheet.") && reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Show to Lensly") }

        val fifteen = BigInteger.valueOf(15_000_000_000L * 21_000)
        assertTrue(shown(cancelRow(fifteen)), "The cancel row does not follow the edited fee. ${compose.onRoot(useUnmergedTree = true).printToString()}")
        assertEquals(fifteen, shownCancelFee(), "The request does not carry the cancel of the row.")
    }

    /** Presses Show to Lensly and reads the request's cancel from the QR code: the most its fee can be, its gas limit times its fee cap. */
    private fun shownCancelFee(): BigInteger {
        compose.waitUntil(timeoutMillis = WAIT_MS) { showEnabled() }
        compose.onNodeWithText("Show to Lensly").performClick()
        val request = assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(compose.shownRequest())).request
        val cancel = assertNotNull(request.cancelSignData, "The request carries no cancel.")
        val tx = assertIs<UnsignedTx.Result.Ok>(UnsignedTx.decode(cancel, request.dataType)).tx
        return tx.gasLimit * assertNotNull(tx.maxFeePerGas)
    }

    /** #3810: a send in a pending send's nonce is stored as that send's replacement, whose cancel Cancel would never use, so none is asked for. */
    @Test
    fun aSendInAPendingSendsNonceAsksForNoCancel() {
        val wallet = openVaultWithEthereumWallet(attached = true, signsCancel = true)
        val pending = preparedSend(wallet)
        val vault = assertIs<LumioVault>(wallet.gate.sessionAttachment())
        runBlocking { vault.attempts.recordEvmBroadcast(pending, "0x" + "ab".repeat(32)) }
        showSend(wallet)
        typeAmount()
        compose.waitUntil(timeoutMillis = WAIT_MS) { reviewEnabled() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Show to Lensly") && !shown("Cancel Fee") }
    }

    private fun cancelRow(maxFeeWei: BigInteger) = "up to ${EvmFormat.amount(maxFeeWei, 18, "ETH")}"

    /** The send the route prepares for the amount typed in the test: the same network answers give the same transaction. */
    private fun preparedSend(wallet: OpenWallet): PreparedSend = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>().applicationContext as LumioApp
        val chain = EvmChain(SEPOLIA_ID, "Sepolia", "ETH", 18, true, "https://sepolia.etherscan.io")
        val prepared = EvmSend.prepare(app.evmReadsFor(wallet.session), chain, wallet.accountId.caip10.substringAfterLast(':'), 0, RECIPIENT, BigInteger.TEN.pow(16))
        (prepared as SendPreparation.Ready).send
    }

    private fun signatureOf(signed: PreparedSend): ByteArray =
        TxSigner.signatureOf(signed.payload, EvmSigned(signed.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))

    private class OpenWallet(val gate: VaultGate, val session: VaultSession, val walletId: String, val accountId: AccountId)

    /** A vault paired with Ethereum account 0, Sepolia on, read from the local RPC; [attached] says whether the gate holds its LumioVault. */
    private fun openVaultWithEthereumWallet(
        attached: Boolean,
        bookUnread: Boolean = false,
        seed: ByteArray = PairFixtures.seed,
        signsCancel: Boolean = false,
        mayAddSignatureKeys: Boolean = false,
    ): OpenWallet = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF)
        assertEquals(CreateResult.Created, vault.create(OPENER.toCharArray()))
        val gate = testVaultGate(vault, attach = { if (attached) LumioVault(it, database) else null })
        val unlocked = vault.unlock(OPENER.toCharArray())
        assertIs<UnlockResult.Unlocked>(unlocked)
        val session = unlocked.session
        gate.adopt(session, gate.unlockEpoch())
        val account = PairFixtures.ethereumAccount(0, "Main", seed = seed)
        PairedWallets.save(
            session,
            PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(PairFixtures.payloadOf(listOf(account)), null)))
                .copy(signsCancel = signsCancel, mayAddSignatureKeys = mayAddSignatureKeys),
            nowMs = 100L,
        )
        // A books record that does not parse: its version byte is one no Lumio writes.
        if (bookUnread) session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))
        val wallet = PairedWallets.list(session).single()
        EvmSettingsStore.write(session, EvmSettings(addressCount = 1, enabled = setOf(SEPOLIA_ID), rpc = mapOf(SEPOLIA_ID to rpcInUse(server.url("/").toString()))))
        OpenWallet(gate, session, wallet.id, AccountId.of(Networks.evm(SEPOLIA_ID), wallet.evmAccounts[0].address))
    }

    /** A token that is no longer in the holdings is never swapped for the native coin: the Recipient page says so and goes no further. */
    @Test
    fun aSendOfATokenThatIsNotHeldOffersNoSendOfTheNativeCoin() {
        tokenBalance = BigInteger.ZERO
        val wallet = openVaultWithEthereumWallet(attached = true)
        CustomTokenStore.add(wallet.session, TOKEN)
        compose.setContent { LumenTheme { ClearAirTheme { sendRouteOf(wallet, rememberNavController(), initialContract = TOKEN.contract) } } }
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(RECIPIENT)
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown(TOKEN_NOT_OFFERED) }

        assertTrue(shown(TOKEN_NOT_OFFERED), "The page does not say the token cannot be sent: ${compose.onRoot(useUnmergedTree = true).printToString()}")
        assertFalse(compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty(), "Continue is offered for a token that is not held.")
    }

    /** #4270: a listed token the balance cache has no entry for is read live; a positive balance offers it, and the page never says it cannot be sent. */
    @Test
    fun aTokenWithNoCacheEntryButABalanceOnTheNetworkIsOffered() {
        tokenBalance = BigInteger.valueOf(5_000_000)
        val wallet = openVaultWithEthereumWallet(attached = true)
        CustomTokenStore.add(wallet.session, TOKEN)
        compose.setContent { LumenTheme { ClearAirTheme { sendRouteOf(wallet, rememberNavController(), initialContract = TOKEN.contract) } } }
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(RECIPIENT)
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }

        assertFalse(shown(TOKEN_NOT_OFFERED), "The page refuses a token the address holds.")
    }

    /** #4270: while the balance is read the page says so, and never says the token cannot be sent. */
    @Test
    fun aTokenWhoseBalanceIsBeingReadIsNotRefused() {
        tokenBalance = BigInteger.valueOf(5_000_000)
        val hold = CountDownLatch(1)
        holdBalance = hold
        try {
            val wallet = openVaultWithEthereumWallet(attached = true)
            CustomTokenStore.add(wallet.session, TOKEN)
            compose.setContent { LumenTheme { ClearAirTheme { sendRouteOf(wallet, rememberNavController(), initialContract = TOKEN.contract) } } }
            compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(hasSetTextAction())[0].performTextInput(RECIPIENT)
            compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Reading the coin to send.") }

            assertFalse(shown(TOKEN_NOT_OFFERED), "The page refuses a token while its balance is read.")
        } finally {
            hold.countDown()
            holdBalance = null
        }
    }

    /** #4270: a balance read that fails says it could not be read, and never claims the token cannot be sent. */
    @Test
    fun aTokenWhoseBalanceCannotBeReadIsNotRefused() {
        tokenBalance = null
        val wallet = openVaultWithEthereumWallet(attached = true)
        CustomTokenStore.add(wallet.session, TOKEN)
        compose.setContent { LumenTheme { ClearAirTheme { sendRouteOf(wallet, rememberNavController(), initialContract = TOKEN.contract) } } }
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(RECIPIENT)
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("The balance of this token could not be read.") }

        assertFalse(shown(TOKEN_NOT_OFFERED), "A failed read is shown as a refusal about the funds.")
        assertFalse(compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty(), "Continue is offered with no balance read.")
    }

    /** The coin picked on the Amount page stays the send's coin when the screen is recreated, as by a rotation. */
    @Test
    fun aPickedTokenStaysTheSendsCoinAfterTheScreenIsRecreated() {
        val wallet = openVaultWithEthereumWallet(attached = true)
        CustomTokenStore.add(wallet.session, TOKEN)
        val address = wallet.accountId.caip10.substringAfterLast(':')
        TokenBalanceCache.write(wallet.session, listOf(CachedTokenBalance(wallet.walletId, SEPOLIA_ID, address, TOKEN.contract, "5000000", 1_000L)))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { LumenTheme { ClearAirTheme { sendRouteOf(wallet, rememberNavController()) } } }
        typeAmount()
        compose.onNodeWithText("Asset").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("TST") }
        compose.onNodeWithText("TST", substring = true).performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Send TST") }

        restoration.emulateSavedInstanceStateRestore()

        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Review") }
        assertTrue(shown("Send TST"), "The send changed its coin: ${compose.onRoot(useUnmergedTree = true).printToString()}")
    }

    /** #4239: while the Asset sheet of the Amount page is open, the page is hidden from accessibility, and not once the sheet closes. */
    @Test
    fun theAssetSheetHidesTheAmountPageWhileItIsOpen() {
        val wallet = openVaultWithEthereumWallet(attached = true)
        CustomTokenStore.add(wallet.session, TOKEN)
        val address = wallet.accountId.caip10.substringAfterLast(':')
        TokenBalanceCache.write(wallet.session, listOf(CachedTokenBalance(wallet.walletId, SEPOLIA_ID, address, TOKEN.contract, "5000000", 1_000L)))
        compose.setContent { LumenTheme { ClearAirTheme { sendRouteOf(wallet, rememberNavController()) } } }
        typeAmount()
        assertFalse(pageHidden("Asset"))

        compose.onNodeWithText("Asset").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("TST") }
        assertTrue(pageHidden("Asset"))

        compose.onNodeWithText("TST", substring = true).performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Send TST") }
        assertFalse(pageHidden("Send TST"))
    }

    /** The native coin picked on a send that opened on a token stays the send's coin when the screen is recreated: the token does not come back. */
    @Test
    fun thePickedNativeCoinStaysTheSendsCoinAfterTheScreenIsRecreated() {
        val wallet = openVaultWithEthereumWallet(attached = true)
        CustomTokenStore.add(wallet.session, TOKEN)
        val address = wallet.accountId.caip10.substringAfterLast(':')
        TokenBalanceCache.write(wallet.session, listOf(CachedTokenBalance(wallet.walletId, SEPOLIA_ID, address, TOKEN.contract, "5000000", 1_000L)))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { LumenTheme { ClearAirTheme { sendRouteOf(wallet, rememberNavController(), initialContract = TOKEN.contract) } } }
        typeAmount()
        compose.onNodeWithText("Asset").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("ETH") }
        compose.onNodeWithText("ETH", substring = true).performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Send ETH") }

        restoration.emulateSavedInstanceStateRestore()

        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { shown("Review") }
        assertTrue(shown("Send ETH"), "The send changed its coin: ${compose.onRoot(useUnmergedTree = true).printToString()}")
    }

    private fun showSend(wallet: OpenWallet) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                sendRouteOf(wallet, rememberNavController())
            }
        }
    }

    @Composable
    private fun sendRouteOf(
        wallet: OpenWallet,
        navController: NavHostController,
        replyCheck: CoroutineContext = Dispatchers.IO,
        newRequestId: () -> ByteArray = { ByteArray(16).also { java.security.SecureRandom().nextBytes(it) } },
        initialContract: String? = null,
    ) {
        SendRoute(
            navController = navController,
            gate = wallet.gate,
            walletId = wallet.walletId,
            account = wallet.accountId,
            mode = NetworkMode.TESTNET,
            chainId = SEPOLIA_ID,
            initialContract = initialContract,
            scanFirst = false,
            onLock = {},
            replyCheck = replyCheck,
            newRequestId = newRequestId,
        )
    }

    /** Types the recipient, goes on to the Amount page and types an amount the account holds. */
    private fun typeAmount() {
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(RECIPIENT)
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Review")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.01")
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()


    /** Whether a node with this text, or one of its parents, is hidden from accessibility. */
    private fun pageHidden(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().any { hiddenFromAccessibility(it) }

    private fun hiddenFromAccessibility(node: SemanticsNode): Boolean {
        var current: SemanticsNode? = node
        while (current != null) {
            if (current.config.contains(SemanticsProperties.HideFromAccessibility)) return true
            current = current.parent
        }
        return false
    }

    /** Show to Lensly is on the page before it is enabled: a send's own pending check finishes after the page is shown (#1894). */
    private fun showEnabled(): Boolean = compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty()

    private fun reviewEnabled(): Boolean = compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty()

    /** Answers as the RPC of Sepolia does for a plain ETH send from an account that holds 1 ETH. */
    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            calls.incrementAndGet()
            val body = request.body?.utf8().orEmpty()
            val result = when (Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1)) {
                "eth_chainId" -> "\"0x" + SEPOLIA_ID.toString(16) + "\""
                "eth_getBalance" -> "\"0x" + BigInteger.TEN.pow(18).toString(16) + "\""
                "eth_getTransactionCount" -> "\"0x29\""
                "eth_feeHistory" -> "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
                "eth_maxPriorityFeePerGas" -> "\"0x3b9aca00\""
                "eth_estimateGas" -> "\"0x5208\""
                "eth_getCode" -> "\"0x\""
                "eth_call" -> run { holdBalance?.await(30, TimeUnit.SECONDS); tokenBalance }?.let { "\"0x" + it.toString(16).padStart(64, '0') + "\"" } ?: return MockResponse.Builder().code(400).build()
                "eth_sendRawTransaction" -> return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"insufficient funds for gas * price + value"}}""").build()
                else -> return MockResponse.Builder().code(400).build()
            }
            return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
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
        const val SEPOLIA_ID = 11_155_111L
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val RECIPIENT = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"
        const val PREPARE_FAILED = "The send could not be prepared. Try again."
        const val WAIT_MS = 10_000L
        const val SAME_AMOUNT = "Lensly shows this same amount, address and fee next."
        const val SAME_SENTENCE = "Lensly shows this same sentence, address and fee next."
        // The words of #3581, written out so the test reads the screen, not the constants it checks.
        const val BOOK_UNREAD = "Lumio could not read your Address Book, so it could not check this address for a lookalike."
        const val BOOK_TICK = "I checked this address myself."
        const val UNREADABLE =
            "Lumio could not read the record of your earlier sends, so it could not check whether this send replaces one that is still pending."
        const val START = "start"
        const val SCAN_NEXT = "Next: Scan Lensly's Reply"
        const val SIGNATURE_READ = "Signature read."
        const val MISMATCH = "This Signature Is for a Different Send"
        const val SEND = "send"
        const val TOKEN_NOT_OFFERED = "This token cannot be sent from here."
        val TOKEN = Token(SEPOLIA_ID, "0x" + "c2".repeat(20), "TST", "Test Token", 6)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
