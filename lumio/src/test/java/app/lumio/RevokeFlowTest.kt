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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.signedFields
import app.lensly.DebugBtcFixture
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.export.partsOf
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.approvals.ApprovalKey
import app.lumio.approvals.RevokeCopy
import app.lumio.approvals.RevokeReads
import app.lumio.approvals.RevokeReview
import app.lumio.approvals.RevokeState
import app.lumio.approvals.RevokeWatches
import app.lumio.approvals.SpenderSource
import app.lumio.approvals.mark
import app.lumio.approvals.reviewOf
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.ProviderError
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.OwnPendingCheck
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendKind
import app.lumio.send.NoArrivalNotice
import app.lumio.send.SendArrivals
import app.lumio.tokens.Erc20
import app.lumio.tokens.Permit2
import app.lumio.tokens.Token
import app.lumio.tokens.TokenCatalog
import com.sparrowwallet.hummingbird.URDecoder
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.web3j.utils.Numeric

/**
 * The revoke flow of a token approval (#2762 T6), with fake network reads and Lensly's reply signed here by the test key of the "abandon ... art"
 * mnemonic: the review leads to Show to Lensly, whose request carries the revoke's own payload, and reading the whole reply sends the revoke at once,
 * once, with nothing to tap. The sent page says "Revoked" only after an allowance read of 0 after the receipt, never on the receipt alone. A reply that
 * signs anything else is never sent, and an account that cannot pay the fee gets no Show to Lensly.
 */
@RunWith(CborRobolectricRunner::class)
@Config(qualifiers = "w411dp-h2000dp-port-420dpi")
class RevokeFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val chain = EvmChain(11_155_111L, "Sepolia", "ETH", 18, true, "https://sepolia.etherscan.io")
    private val usdc = Token(11_155_111L, "0x1c7d4b196cb0c7b01d743fbc6116a902379c7238", "USDC", "USD Coin", 6)
    private val from = AccountAddresses.addressAt(HdWallet(Mnemonic.toSeed(EvmFixtures.artMnemonic)).accountXpub(), 0)
    private val spender = "0x9c2B7a41E0d83F5a61c7D4b0e2A9F13c58E6d70B".let(org.web3j.crypto.Keys::toChecksumAddress)
    private val key = ApprovalKey(chain.chainId, usdc.contract, from.lowercase(), spender.lowercase())
    private val requestId = ByteArray(16) { 7 }
    private val fingerprint = 0x12345678L
    private val txid = "0x" + "ab".repeat(32)
    private val unlimited = BigInteger.TWO.pow(256) - BigInteger.ONE
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun revoke(balance: BigInteger = BigInteger.TEN.pow(18)) = PreparedSend(
        chain = chain, index = 0, from = from, to = spender, valueWei = BigInteger.ZERO, nonce = 12, gasLimit = BigInteger.valueOf(69_000),
        maxFeePerGas = BigInteger.valueOf(3_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L), balanceWei = balance, token = usdc,
        kind = SendKind.REVOKE,
    )

    private val copy = RevokeCopy(
        symbol = "USDC", tokenName = "USD Coin", decimals = 6, network = "Sepolia", chainId = chain.chainId, coin = "ETH", coinDecimals = 18,
        spender = "Unknown Spender", source = SpenderSource.UNKNOWN, spenderAddress = spender, account = "PulsarNova", index = 0, walletName = "Air 1",
        owner = from,
    )

    /** The chain after the broadcast: a receipt once [receipt] is set, and the allowance [allowance] gives, from the block it is asked for. */
    private class Chain : RevokeReads {
        val receipt = AtomicReference<EvmReceipt?>(null)
        val allowance = AtomicReference<() -> BigInteger> { throw IOException("down") }
        val minBlocks = CopyOnWriteArrayList<Long>()

        override suspend fun confirmedNonce(chain: EvmChain, owner: String): Long = 12

        override suspend fun receipt(chain: EvmChain, hash: String): EvmReceipt? = receipt.get()

        override suspend fun head(chain: EvmChain): Long = 4_200

        override suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger {
            minBlocks += minBlock
            return allowance.get()()
        }

        override suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): Permit2.Allowance =
            error("Only a Permit2 revoke reads Permit2.")

        override suspend fun blockTime(chain: EvmChain, height: Long): Long = error("Only a Permit2 revoke reads a block time.")
    }

    private val network = Chain()
    private val watches = RevokeWatches(SendArrivals(scope, NoArrivalNotice) { true })

    @Before
    fun clear() {
        DebugBtcFixture.take()
    }

    @After
    fun stop() {
        DebugBtcFixture.take()
        scope.cancel()
    }

    /** Lensly's signature of [signed] under the request ID, as the frames of its code. */
    private fun replySigning(signed: PreparedSend): String = partsOf(
        EthSignatureEncoder.encode(requestId, TxSigner.signatureOf(signed.payload, EvmSigned(signed.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))),
    ).joinToString(" ")

    private fun showFlow(
        send: PreparedSend,
        broadcasts: AtomicInteger,
        sent: MutableList<PreparedSend> = mutableListOf(),
        review: suspend () -> RevokeReview = { reviewOf({ unlimited }) { send } },
        failure: (Int) -> Exception? = { null },
        onLeave: () -> Unit = {},
        copy: RevokeCopy = this.copy,
        ownPending: (PreparedSend) -> OwnPendingCheck = { OwnPendingCheck.CLEAR },
        replyCheck: CoroutineContext = Dispatchers.IO,
    ) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    RevokeFlow(
                        copy = copy,
                        key = key,
                        load = review,
                        fingerprint = fingerprint,
                        broadcast = { _, signed ->
                            failure(broadcasts.incrementAndGet())?.let { throw it }
                            sent += signed.value.send
                            txid
                        },
                        attempts = { emptyList() },
                        ownPending = ownPending,
                        watches = watches,
                        watch = { revoke, id -> watches.watch(key, NetworkId(Networks.evm(chain.chainId), chain.testnet), id, network, revoke) },
                        explorerUrl = { null },
                        onExplorer = {},
                        onLeave = onLeave,
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                        newRequestId = { requestId.copyOf() },
                        replyCheck = replyCheck,
                    )
                }
            }
        }
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun enabled(text: String): Boolean = runCatching { compose.onNodeWithText(text).assertIsEnabled() }.isSuccess

    /**
     * Show to Lensly is enabled once the review's own pending check has come back: it starts off, and a tap before that does nothing. The wait is for
     * that state, not for the button to exist.
     */
    private fun waitForShow() = compose.waitUntil(timeoutMillis = 10_000) { enabled(RevokeCopy.SHOW) }

    /** #3724: the review of a revoke of a token only the owner added marks the token as a custom token that is not verified and names its contract. */
    @Test
    fun theReviewOfAnAddedTokenMarksItAndNamesItsContract() {
        val contract = org.web3j.crypto.Keys.toChecksumAddress(usdc.contract)
        val added = RevokeCopy(
            symbol = "USDC", tokenName = "USD Coin", decimals = 6, network = "Sepolia", chainId = chain.chainId, coin = "ETH", coinDecimals = 18,
            spender = "Unknown Spender", source = SpenderSource.UNKNOWN, spenderAddress = spender, account = "PulsarNova", index = 0, walletName = "Air 1",
            owner = from, customContract = contract,
        )
        showFlow(revoke(), AtomicInteger(), copy = added)

        compose.waitUntil(timeoutMillis = 10_000) { shown(TokenCatalog.customTokenValue("USDC")) }
        compose.onNodeWithText(RevokeCopy.CONTRACT).assertExists()
        compose.onNodeWithText(groupAddress(contract)).assertExists()
    }

    /**
     * A revoke at the nonce of an own pending send shows the revoke's warning, and Show to Lensly stays off until its box is ticked, as on a send's
     * review (#2764 review).
     */
    @Test
    fun aRevokeAtAnOwnPendingSendsNonceNeedsTheTickBeforeShowToLensly() {
        showFlow(revoke(), AtomicInteger(), ownPending = { OwnPendingCheck.PENDING })

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmOwnPending.revokeWarning(12)) }
        compose.onNodeWithText(EvmOwnPending.REVOKE_HINT).assertExists()
        compose.onNodeWithText(RevokeCopy.SHOW).assertIsNotEnabled()
        compose.onNodeWithText(EvmOwnPending.TICK).performScrollTo().performClick()
        compose.onNodeWithText(RevokeCopy.SHOW).assertIsEnabled()
    }

    /** A revoke whose record of own sends cannot be read shows the revoke's unreadable warning, and Show to Lensly waits for the tick (#3576). */
    @Test
    fun aRevokeWhenTheRecordCannotBeReadNeedsTheTickBeforeShowToLensly() {
        showFlow(revoke(), AtomicInteger(), ownPending = { OwnPendingCheck.UNREADABLE })

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmOwnPending.REVOKE_UNREADABLE) }
        compose.onNodeWithText(EvmOwnPending.REVOKE_HINT).assertExists()
        compose.onNodeWithText(RevokeCopy.SHOW).assertIsNotEnabled()
        compose.onNodeWithText(EvmOwnPending.TICK).performScrollTo().performClick()
        compose.onNodeWithText(RevokeCopy.SHOW).assertIsEnabled()
    }

    /**
     * A nonce typed in the fee sheet shows its warning on the revoke review once the sheet closes, as on a send's review, so the nonce Lensly will sign
     * is on the review; the own pending check is asked about the revoke with that nonce (#2764 review).
     */
    @Test
    fun aNonceTypedInTheSheetWarnsOnTheReviewAndIsCheckedForAnOwnPendingSend() {
        val asked = CopyOnWriteArrayList<Long>()
        showFlow(revoke(), AtomicInteger(), ownPending = { asked += it.nonce; OwnPendingCheck.CLEAR })
        compose.waitUntil(timeoutMillis = 10_000) { shown(RevokeCopy.SHOW) }

        compose.onNodeWithText(RevokeCopy.MAX_FEE).performClick()
        compose.onNodeWithText("Advanced").performClick()
        compose.onNode(hasSetTextAction() and hasText("12")).performTextReplacement("11")
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

        // The sheet is closed, so the warning is the review's (a status mark: "! " and the sentence).
        val warning = "! Nonce 11 belongs to a transaction that is still pending. This send can replace it if it pays a higher fee."
        compose.waitUntil(timeoutMillis = 5_000) { shown(warning) }
        compose.onNodeWithText("Fee and Nonce").assertDoesNotExist()
        compose.waitUntil(timeoutMillis = 5_000) { asked.lastOrNull() == 11L }
    }

    @Test
    fun theSignRequestCarriesTheRevokesOwnPayload() {
        val send = revoke()
        val decoder = URDecoder()
        revokeRequestParts(send, fingerprint, requestId).forEach { decoder.receivePart(it) }
        val request = (EthSignRequest.decode(decoder.result.ur) as EthSignRequest.Result.Ok).request

        assertContentEquals(send.payload, request.signData)
        assertContentEquals(requestId, request.requestId)
        // The payload is approve(spender, 0) to the token contract, of 0 in the coin, and nothing else.
        assertEquals(Erc20.approve(spender, BigInteger.ZERO), send.tx.data)
        assertEquals(BigInteger.ZERO, send.tx.value)
    }

    @Test
    fun fromReviewToBroadcastTheRevokeIsSentAtOnceOnceAndOnlyAReadOfZeroSaysRevoked() {
        val send = revoke()
        val broadcasts = AtomicInteger()
        val sent = mutableListOf<PreparedSend>()
        showFlow(send, broadcasts, sent)

        compose.waitUntil(timeoutMillis = 10_000) { shown("Revoke This USDC Approval?") }
        compose.onNodeWithText("Unlimited → 0 USDC").assertExists()
        compose.onNodeWithText(RevokeCopy.NEXT).assertExists()
        waitForShow()
        compose.onNodeWithText(RevokeCopy.SHOW).performClick()
        compose.onNodeWithText("Show This to Lensly").assertExists()
        compose.onNodeWithText(RevokeCopy.CANCEL_REVOKE).assertExists()
        compose.onAllNodesWithText("Cancel Send").assertCountEquals(0)

        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(send)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(RevokeCopy.SENT_HEADING) }
        assertEquals(1, broadcasts.get())
        assertContentEquals(send.payload, sent.single().payload)
        compose.onNodeWithText(RevokeCopy.BECOMES_ZERO).assertExists()

        // The receipt alone: the allowance read fails, so the page says it is not checked yet, and never Revoked.
        network.receipt.set(EvmReceipt(success = true, blockNumber = 4_200))
        compose.waitUntil(timeoutMillis = 15_000) { shown(RevokeCopy.UNREAD_HEADING) }
        compose.onAllNodesWithText(copy.revokedHeading).assertCountEquals(0)
        compose.onAllNodesWithText(RevokeCopy.IS_ZERO).assertCountEquals(0)
        assertEquals(RevokeState.Unread, watches.states.value[key])

        network.allowance.set { BigInteger.ZERO }
        compose.waitUntil(timeoutMillis = 15_000) { shown(copy.revokedHeading) }
        compose.onNodeWithText(RevokeCopy.IS_ZERO).assertExists()
        assertTrue(network.minBlocks.all { it == 4_200L })
        assertEquals(1, broadcasts.get())
    }

    /**
     * Decision 2026-12-10: a broadcast whose outcome is unknown is recorded, and the row says "Revoke not confirmed", also after an earlier try the
     * network did not take (lane a and lane b of the #3332 review): the row never says nothing, or "Revoke failed", for a revoke that may be on its way.
     */
    @Test
    fun aBroadcastWithAnUnknownOutcomeMarksItsRowNotConfirmed() {
        val send = revoke()
        val broadcasts = AtomicInteger()
        // The first try is not taken (a known failure); the second fails with an answer that does not read, so it may have reached the network.
        showFlow(send, broadcasts, failure = { n -> if (n == 1) IOException("refused") else ProviderError.Unreadable("no answer that reads") })

        waitForShow()
        compose.onNodeWithText(RevokeCopy.SHOW).performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(send)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(RevokeCopy.NOT_TAKEN_HEADING) }
        compose.waitUntil(timeoutMillis = 5_000) { watches.states.value[key] == RevokeState.NotTaken }
        compose.onNodeWithText(RevokeCopy.TRY_AGAIN).performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(RevokeCopy.UNKNOWN_HEADING) }
        compose.waitUntil(timeoutMillis = 5_000) { watches.states.value[key]?.mark()?.words == "Revoke not confirmed" }
        assertEquals(2, broadcasts.get())
    }

    @Test
    fun anAllowanceAboveZeroAfterTheReceiptOffersRevokeAgainFirst() {
        val send = revoke()
        network.receipt.set(EvmReceipt(success = true, blockNumber = 4_200))
        network.allowance.set { unlimited }
        showFlow(send, AtomicInteger())

        waitForShow()
        compose.onNodeWithText(RevokeCopy.SHOW).performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(send)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 15_000) { shown(RevokeCopy.STILL_OPEN_HEADING) }
        compose.onNodeWithText("It reads Unlimited, so the spender can still move your USDC.").assertExists()
        compose.onNodeWithText(RevokeCopy.REVOKE_AGAIN).performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Revoke This USDC Approval?") }
    }

    /** #3695: on the real revoke route, a code that is not part of Lensly's reply shows the line and Start Scan Again, which starts the scan again. */
    @Test
    fun aCodeThatIsNotPartOfTheReplyShowsStartScanAgain() {
        showFlow(revoke(), AtomicInteger())
        waitForShow()
        compose.onNodeWithText(RevokeCopy.SHOW).performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", NotPartScan.REPLY))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        NotPartScan.assertStartScanAgain(compose)
    }

    @Test
    fun aReplyThatSignsAnythingElseIsNeverSent() {
        val send = revoke()
        val other = PreparedSend(chain, 0, from, spender, BigInteger.ZERO, 12, BigInteger.valueOf(69_000), BigInteger.valueOf(3_000_000_000L), BigInteger.valueOf(1_000_000_000L), BigInteger.TEN.pow(18), usdc)
        val broadcasts = AtomicInteger()
        showFlow(send, broadcasts)

        waitForShow()
        compose.onNodeWithText(RevokeCopy.SHOW).performClick()
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(other)))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(RevokeCopy.MISMATCH_HEADING) }
        compose.onNodeWithText(RevokeCopy.MISMATCH_BODY).assertExists()
        assertEquals(0, broadcasts.get())
    }

    /** Shows the revoke's code for Lensly with [onLeave] counted in [leaves]; [reply], when given, is read by the scan. */
    private fun cancelFrom(leaves: AtomicInteger, reply: PreparedSend? = null) {
        showFlow(revoke(), AtomicInteger(), onLeave = { leaves.incrementAndGet() })
        waitForShow()
        compose.onNodeWithText(RevokeCopy.SHOW).performClick()
        reply?.let { DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(it))) }
    }

    /** A cancel in Lumio leaves the flow for Token Approvals at once and never says Lensly refused. */
    private fun assertCancelReturnsToApprovals(leaves: AtomicInteger) {
        compose.onNodeWithText(RevokeCopy.CANCEL_REVOKE).performClick()
        compose.waitForIdle()
        assertEquals(1, leaves.get())
        compose.onAllNodesWithText(LENSLY_DIDNT_SIGN).assertCountEquals(0)
    }

    /** Decision 2026-12-10 (#3337): Cancel Revoke on the show page returns to Token Approvals. */
    @Test
    fun cancelRevokeOnTheShowPageReturnsToTokenApprovals() {
        val leaves = AtomicInteger()
        cancelFrom(leaves)
        compose.onNodeWithText("Show This to Lensly").assertExists()
        assertCancelReturnsToApprovals(leaves)
    }

    /** Decision 2026-12-10 (#3337): Cancel Revoke on the scan page returns to Token Approvals. */
    @Test
    fun cancelRevokeOnTheScanPageReturnsToTokenApprovals() {
        val leaves = AtomicInteger()
        cancelFrom(leaves)
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        compose.onNodeWithText(RevokeCopy.SCAN_BODY).assertExists()
        assertCancelReturnsToApprovals(leaves)
    }

    /**
     * #3769: Cancel Revoke on the scan page while Lensly's reply is still checked sends nothing. Cancel pops the route, so the flow stays composed while
     * the page slides out; here onLeave only counts, which keeps it composed. The check that finishes afterwards is dropped: no broadcast, no sent page.
     */
    @Test
    fun cancelRevokeWhileTheReplyIsCheckedSendsNothing() {
        val check = Executors.newSingleThreadExecutor()
        val release = CountDownLatch(1)
        val queued = CountDownLatch(1)
        // The check of the reply waits behind this task until the test releases it, as a slow check does.
        check.execute { release.await() }
        val held = Executor { task -> queued.countDown(); check.execute(task) }.asCoroutineDispatcher()
        try {
            val send = revoke()
            val broadcasts = AtomicInteger()
            val leaves = AtomicInteger()
            showFlow(send, broadcasts, onLeave = { leaves.incrementAndGet() }, replyCheck = held)
            waitForShow()
            compose.onNodeWithText(RevokeCopy.SHOW).performClick()
            // Lensly's genuine signature of this revoke: applied, it sends the revoke at once.
            DebugBtcFixture.offer(Intent().putExtra("debugPsbt", replySigning(send)))
            compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
            // The reply is decoded off the main thread and delivered on the main looper: the looper must run for the check to start.
            compose.waitUntil(timeoutMillis = 10_000) { compose.waitForIdle(); queued.count == 0L }

            compose.onNodeWithText(RevokeCopy.CANCEL_REVOKE).performClick()
            compose.waitForIdle()
            release.countDown()
            // The check has ended once a task queued after it runs; its result then reaches the flow on the main thread.
            check.submit {}.get(10_000, TimeUnit.MILLISECONDS)
            compose.waitForIdle()

            assertEquals(1, leaves.get())
            assertEquals(0, broadcasts.get(), "The check of a scan left with Cancel Revoke sent the revoke")
            assertFalse(shown(RevokeCopy.SENT_HEADING), "The check of a scan left with Cancel Revoke opened the sent page.")
        } finally {
            release.countDown()
            check.shutdown()
        }
    }

    /** Cancel Revoke after a reply for another request returns to Token Approvals too: Lensly's reply was read, so nothing says it did not sign. */
    @Test
    fun cancelRevokeAfterAReplyForAnotherRequestReturnsToTokenApprovals() {
        val leaves = AtomicInteger()
        val other = PreparedSend(chain, 0, from, spender, BigInteger.ZERO, 12, BigInteger.valueOf(69_000), BigInteger.valueOf(3_000_000_000L), BigInteger.valueOf(1_000_000_000L), BigInteger.TEN.pow(18), usdc)
        cancelFrom(leaves, reply = other)
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(RevokeCopy.MISMATCH_HEADING) }
        assertCancelReturnsToApprovals(leaves)
    }

    @Test
    fun anAccountThatCannotPayTheFeeIsToldSoAndGetsNoShowToLensly() {
        val send = revoke(balance = BigInteger.valueOf(10_000_000_000_000L))
        showFlow(send, AtomicInteger())

        compose.waitUntil(timeoutMillis = 10_000) { shown(copy.noFundsTitle) }
        compose.onNodeWithText(copy.noFundsBody(send)).assertExists()
        compose.onAllNodesWithText(RevokeCopy.SHOW).assertCountEquals(0)
        compose.onNodeWithText(RevokeCopy.TRY_AGAIN).assertExists()
    }

    @Test
    fun aRefusedEstimateIsRefusedAndAnAllowanceOfZeroHasNothingToRevoke() {
        showFlow(revoke(), AtomicInteger(), review = { RevokeReview.NoEstimate(null, unlimited) })
        compose.waitUntil(timeoutMillis = 10_000) { shown(RevokeCopy.NO_ESTIMATE_TITLE) }
        compose.onAllNodesWithText(RevokeCopy.SHOW).assertCountEquals(0)
    }

    @Test
    fun anAllowanceOfZeroHasNothingToRevoke() {
        showFlow(revoke(), AtomicInteger(), review = { reviewOf({ BigInteger.ZERO }) { error("No revoke is built for an allowance of 0.") } })
        compose.waitUntil(timeoutMillis = 10_000) { shown(RevokeCopy.ZERO_TITLE) }
        compose.onAllNodesWithText(RevokeCopy.SHOW).assertCountEquals(0)
        compose.onNodeWithText(RevokeCopy.BACK).assertExists()
    }

    /** #3386: the review draws the reason on the spender card and on the From row, above the line each had, when the name there is not shown. */
    @Test
    fun theReviewDrawsWhyAnAddressLikeNameIsNotShown() {
        val marked = RevokeCopy(
            symbol = "USDC", tokenName = "USD Coin", decimals = 6, network = "Sepolia", chainId = chain.chainId, coin = "ETH", coinDecimals = 18,
            spender = "Unknown Spender", source = SpenderSource.UNKNOWN, spenderAddress = spender, account = "Air 1 0", index = 0, walletName = "Air 1",
            owner = from, accountAddressLike = true, spenderAddressLike = true,
        )
        showFlow(revoke(), AtomicInteger(), copy = marked)

        compose.waitUntil(timeoutMillis = 10_000) { shown(marked.heading) }
        compose.onNodeWithText("$ADDRESS_LIKE_NAME_REASON\n${SpenderSource.UNKNOWN.detail}").assertExists()
        compose.onNodeWithText(marked.fromDetail).assertExists()
        assertTrue(marked.fromDetail.startsWith("$ADDRESS_LIKE_NAME_REASON\nAir 1"))
    }

    private companion object {
        const val LENSLY_DIDNT_SIGN = "Lensly Didn't Sign, and That's Fine"
    }
}
