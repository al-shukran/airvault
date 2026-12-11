package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.btc.BELOW_DUST_WORDS
import app.lumio.btc.BtcCancel
import app.lumio.btc.DUST_SATS
import app.lumio.btc.BtcReadException
import app.lumio.btc.BtcReadStep
import app.lumio.btc.BtcSend
import app.lumio.btc.BtcSendPlan
import app.lumio.btc.BtcSignedCancel
import app.lumio.btc.BtcSpendable
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.ProviderError
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.pair.PairFixtures
import app.lumio.send.SendAccountName
import app.lumio.send.algorand.AlgorandCancel
import app.lumio.ui.kit.addressLineText
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.SendFeeRateSheet
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import fr.acinq.bitcoin.Transaction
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
 * The cancel flow of a pending Bitcoin send (#2805 T4) with a fake network: the review names the send's coins and the cancel's fee, Show This Cancel to
 * Lensly names what Lensly shows, and the signed cancel, once sent, is stored as the send's CANCEL attempt over the same coins. A cancel the network
 * refuses after an attempt of the send confirmed shows that the send is no longer pending, with no Try Again; any other refusal never says the send is
 * unchanged. The cancel's fee sheet offers no rate below the replacement minimum. Lensly's signed answer is checked against the cancel in
 * [app.lumio.btc.BtcCancelTest]: under Robolectric the platform's own CBOR classes shadow the ones the UR reader needs, so the scan is not driven here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp-port-420dpi")
class BtcCancelRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val testnet4 = BtcNetwork.TESTNET4
    private val account = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val other = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
    private val sendTxid = "b".repeat(64)
    private val cancelTxid = "c".repeat(64)
    private val first = BtcCoin(BtcFixtures.funding(account, 0, 0, 40_000_000, 1), 0, 0, 0)
    private val second = BtcCoin(BtcFixtures.funding(account, 0, 1, 35_000_000, 2), 0, 0, 1)
    private lateinit var database: LumioDatabase
    private lateinit var store: TxAttemptStore

    /** The pending send: 0.73 BTC from both coins at 3 sat/vB. */
    private val send: BtcSendPlan = BtcSend.plan(watch, BtcSpendable(listOf(first, second), nextChangeIndex = 0), other, 73_000_000, 3.0)

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "tx.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() })
        store = TxAttemptStore(database.attempts(), TxKeys.from(session))
    }

    @After
    fun close() {
        database.close()
    }

    /** The send stored as its first attempt, its coins pending under its txid, and its cancel at 22 sat/vB. */
    private fun cancelOfStoredSend(): Pair<BtcSendPlan, List<SendAttempt>> {
        runBlocking { store.recordBtcBroadcast(send, sendTxid) }
        val attempts = runBlocking { store.attempts(send.sendId) }
        val pool = BtcSpendable(emptyList(), nextChangeIndex = 1, heldByPendingSend = true, pendingCoins = mapOf(sendTxid to send.coins))
        return BtcCancel.plan(watch, pool, attempts, 22.0) to attempts
    }

    private fun copyOf(plan: BtcSendPlan, attempts: List<SendAttempt>) = BtcCancel.copyOf(plan, attempts, SendAccountName("Savings", null), null, "Bitcoin Testnet4")

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** The pages of [cancel] being sent through [network], which reads an attempt as confirmed when [confirmed] says so. */
    private fun sendCancel(cancel: BtcSendPlan, attempts: List<SendAttempt>, broadcasts: AtomicInteger, network: () -> String, confirmed: () -> Boolean = { false }) {
        val machine = btcCancelMachine(Unit, cancel, Transaction.write(cancel.tx), { broadcasts.incrementAndGet(); network() }, { confirmed() }, store)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BtcCancelSending(machine, copyOf(cancel, attempts), null, onTryAgain = {}, onExplorer = {}, onLeave = {}, backLabel = "Back", onLock = {})
                }
            }
        }
        runBlocking { machine.submit() }
    }

    @Test
    fun theReviewNamesTheSendsCoinsAndShowThisCancelNamesWhatLenslyShows() {
        val (cancel, attempts) = cancelOfStoredSend()
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BtcCancelFlow(
                        start = cancel,
                        planAt = { cancel },
                        leastRate = 1.0,
                        suggestedRate = 11.0,
                        copyOf = { copyOf(it, attempts) },
                        broadcast = { cancelTxid },
                        attempts = store,
                        sendConfirmed = { false },
                        onExplorer = {},
                        onLeave = {},
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Cancel Your 0.73 BTC Send?").assertExists()
        compose.onNodeWithText("Same Coins").assertExists()
        compose.onNodeWithText("2 Coins").assertExists()
        compose.onNodeWithText("0.00003916 BTC").assertExists()
        compose.onNodeWithText("Change Fee").assertExists()
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.onNodeWithText("Show This Cancel to Lensly").assertExists()
        compose.onNodeWithText("Lensly shows: send 0.74996084 BTC back to this account (${addressLineText(cancel.recipient)}), fee 0.00003916 BTC.").assertExists()
        compose.onNodeWithText("Go Back").assertExists()
        compose.onAllNodesWithText("Cancel Send").assertCountEquals(0)
    }

    @Test
    fun aSentCancelIsStoredAsTheSendsCancelOverTheSameCoins() {
        val (cancel, attempts) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        sendCancel(cancel, attempts, broadcasts, network = { cancel.tx.txid.toString() })

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, broadcasts.get())
        val stored = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        val stop = stored.last()
        // Stored under the ID of its bytes, with the bytes, so Pending Send can send them again (#3422).
        assertEquals(cancel.tx.txid.toString(), stop.txid)
        assertEquals(Transaction.write(cancel.tx).toHex(), stop.raw)
        assertEquals(stored.first().slot, stop.slot, "the cancel spends the send's coins, in its order")
        assertEquals(watch.changeAddress(1), stop.recipient)
        assertEquals(cancel.feeSats, stop.plannedFee.toLong())
    }

    /** The send confirmed while the cancel was signed, so the node refuses the cancel: the page says an attempt confirmed and offers no Try Again. */
    @Test
    fun aRefusalAfterTheSendConfirmedShowsTheSendIsNoLongerPending() {
        val (cancel, attempts) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        val reads = AtomicInteger()
        sendCancel(
            cancel,
            attempts,
            broadcasts,
            network = { throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.Fatal("bad-txns-inputs-missingorspent")) },
            confirmed = { reads.incrementAndGet() > 0 },
        )

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.USED_HEADING) }
        compose.onNodeWithText(BtcCancel.CONFIRMED).assertExists()
        compose.onNodeWithText(AlgorandCancel.NO_LONGER_SENDABLE).assertExists()
        compose.onNodeWithText(AlgorandCancel.CHECK_ACTIVITY).assertExists()
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
        compose.onAllNodesWithText(EvmCancelCopy.NOT_SENT_HEADING).assertCountEquals(0)
        assertEquals(1, broadcasts.get())
        assertEquals(1, reads.get())
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /** A refusal while no attempt reads as confirmed keeps Try Again, and the page never says the send is unchanged or that nothing left the account. */
    @Test
    fun aRefusalWhileTheSendIsPendingKeepsTryAgainAndNeverSaysTheSendIsUnchanged() {
        val (cancel, attempts) = cancelOfStoredSend()
        val broadcasts = AtomicInteger()
        sendCancel(cancel, attempts, broadcasts, network = { throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.Fatal("insufficient fee, rejecting replacement")) })

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        compose.onNodeWithText(EvmCancelCopy.NOT_SENT).assertExists()
        compose.onNodeWithText("Try Again").assertExists()
        compose.onAllNodesWithText("unchanged", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Nothing Left Your Account").assertCountEquals(0)
        compose.onAllNodesWithText(EvmCancelCopy.USED_HEADING).assertCountEquals(0)
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * PR #3301 review (lanes A and B, finding 1): the node's own refusal of a cancel signed on Lensly keeps its bytes with the send, so the cancel planned
     * again pays 1 sat more than each refused one.
     */
    @Test
    fun theNodesRefusalOfACancelSignedOnLenslyStaysWithTheSend() {
        val (cancel, attempts) = cancelOfStoredSend()
        sendCancel(cancel, attempts, AtomicInteger(), network = { throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.BroadcastRefused()) })

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        val refused = refusedCancelsOf(runBlocking { store.attempts(send.sendId) })
        assertContentEquals(Transaction.write(cancel.tx), refused.single())
        // Once the cancel that paid 1 sat more is refused too, the next pays 2 sat more.
        val once = BtcCancel.unlike(cancel, refused)
        assertEquals(cancel.feeSats + 1, once.feeSats)
        assertEquals(cancel.feeSats + 2, BtcCancel.unlike(cancel, refused + Transaction.write(once.tx)).feeSats)
    }

    /** Decision 2026-12-10 (#2805 OPEN-2): the cancel's fee sheet starts its range at the replacement minimum and offers no stop below it. */
    @Test
    fun theCancelFeeSheetOffersNoRateBelowTheReplacementMinimum() {
        val applied = mutableListOf<String>()
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendFeeRateSheet(
                        visible = true,
                        suggestedRate = 9.0,
                        rate = 3.0,
                        networkFee = "0.00003916 BTC",
                        timing = BTC_TIMING,
                        onApply = { applied += it },
                        onClose = {},
                        minimum = 18.0,
                    )
                }
            }
        }
        compose.onNodeWithText("Any whole number from 18 to 1,000").assertExists()
        // Slow (4) and Normal (9) are below the minimum; Fast (18) is not.
        compose.onAllNodesWithText("Slow").assertCountEquals(0)
        compose.onAllNodesWithText("Normal").assertCountEquals(0)
        compose.onNodeWithText("Fast").assertExists()
        // The sheet opens at no less than the minimum, with no refusal (PR #3244 review, lane A finding 1), and refuses a rate below it.
        compose.onNode(hasSetTextAction() and hasText("18")).assertExists()
        compose.onAllNodesWithText("The fee rate must be from", substring = true).assertCountEquals(0)
        compose.onNode(hasSetTextAction()).performTextReplacement("17")
        compose.onNodeWithText("The fee rate must be from 18 to 1,000 sat/vB.").assertExists()
    }

    /**
     * PR #3244 review (lane B, finding 3; Decision 2026-12-10): a cancel of a send that spent a held coin shows the send review's Coins row for it, and
     * Cancel This Send needs no tick: the owner confirmed those coins for the send.
     */
    @Test
    fun aCancelOfHeldCoinsShowsTheirCoinsRowWithNoTick() {
        val marked = BtcCoin(BtcFixtures.funding(account, 0, 4, 40_000_000, 6), 0, 0, 4, riskMarked = true)
        val held = BtcSend.plan(watch, BtcSpendable(listOf(marked, second), nextChangeIndex = 0), other, 50_000_000, 3.0)
        runBlocking { store.recordBtcBroadcast(held, sendTxid) }
        val attempts = runBlocking { store.attempts(held.sendId) }
        val pool = BtcSpendable(emptyList(), nextChangeIndex = 1, heldByPendingSend = true, pendingCoins = mapOf(sendTxid to held.coins))
        val cancel = BtcCancel.plan(watch, pool, attempts, 22.0)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BtcCancelFlow(
                        start = cancel,
                        planAt = { cancel },
                        leastRate = 1.0,
                        suggestedRate = 11.0,
                        copyOf = { copyOf(it, attempts) },
                        broadcast = { cancelTxid },
                        attempts = store,
                        sendConfirmed = { false },
                        onExplorer = {},
                        onLeave = {},
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Coins").assertExists()
        compose.onNodeWithText("1 Marked, 1 Unchecked").assertExists()
        compose.onAllNodesWithText(COINS_TICK).assertCountEquals(0)
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Show This Cancel to Lensly").assertExists()
    }

    /**
     * #3422: a cancel whose broadcast had an unknown outcome may be on the network, so it is stored as the send's CANCEL attempt with its bytes, and a
     * later cancel pays above it. Try Again of the same bytes then keeps that one attempt. A refusal stores nothing.
     */
    @Test
    fun aCancelWithAnUnknownOutcomeIsStoredOnceWithItsBytes() {
        val (cancel, _) = cancelOfStoredSend()
        val tries = AtomicInteger()
        val machine = btcCancelMachine(Unit, cancel, Transaction.write(cancel.tx), {
            if (tries.incrementAndGet() == 1) throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.Transient(java.io.IOException("timeout")))
            cancel.tx.txid.toString()
        }, { false }, store)

        runBlocking { machine.submit() }
        val unknown = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), unknown.map { it.kind })
        assertEquals(cancel.tx.txid.toString(), unknown.last().txid)
        assertEquals(Transaction.write(cancel.tx).toHex(), unknown.last().raw)

        runBlocking { machine.submit() }
        assertEquals(2, tries.get())
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    @Test
    fun aCancelTheServerRefusedIsNotStored() {
        val (cancel, _) = cancelOfStoredSend()
        val machine = btcCancelMachine(Unit, cancel, Transaction.write(cancel.tx), {
            throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.BroadcastRefused())
        }, { false }, store)

        runBlocking { machine.submit() }
        assertEquals(listOf(AttemptKind.SEND), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /** #3422: the cancel Lensly signed with the send is stored with its bytes after an unknown outcome too. */
    @Test
    fun aStoredCancelWithAnUnknownOutcomeIsStoredWithItsBytes() {
        val (signed, _, _) = storedCancelOfStoredSend()
        val machine = btcStoredCancelMachine(signed, {
            throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.Unreadable("The server's answer is not a transaction id."))
        }, { false }, store)

        runBlocking { machine.submit() }
        val stored = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        assertEquals(signed.tx.txid.toString(), stored.last().txid)
        assertEquals(Transaction.write(signed.tx).toHex(), stored.last().raw)
    }

    /** The send stored as its first attempt with [signed], the cancel Lensly signed with it (#2806), and the review's words for that cancel. */
    private fun storedCancelOfStoredSend(): Triple<BtcSignedCancel, List<SendAttempt>, app.lumio.ui.send.BtcCancelCopy> {
        val plan = checkNotNull(BtcCancel.presigned(send, 0, 11.0, signsCancel = true))
        // The route does not check the bytes again (BtcCancel.stored does, in BtcCancelPresignedTest), so the unsigned transaction stands in for them.
        val signed = BtcSignedCancel(plan, plan.tx, 0L)
        runBlocking { store.recordBtcBroadcast(send, sendTxid, cancel = signed) }
        val attempts = runBlocking { store.attempts(send.sendId) }
        return Triple(signed, attempts, BtcCancel.copyOf(plan, attempts, SendAccountName("Savings", null), null, "Bitcoin Testnet4", signedAtMs = 0L))
    }

    /** The cancel flow of the send with its stored cancel [signed], sent through [network]. */
    private fun storedFlow(signed: BtcSignedCancel, attempts: List<SendAttempt>, copy: app.lumio.ui.send.BtcCancelCopy, network: () -> String, confirmed: () -> Boolean = { false }) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BtcCancelFlow(
                        start = signed.plan,
                        planAt = { signed.plan },
                        leastRate = 1.0,
                        suggestedRate = 11.0,
                        copyOf = { copyOf(it, attempts) },
                        broadcast = { error("flow A is not used") },
                        attempts = store,
                        sendConfirmed = { confirmed() },
                        onExplorer = {},
                        onLeave = {},
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                        stored = signed,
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
        val (signed, attempts, copy) = storedCancelOfStoredSend()
        val broadcasts = AtomicInteger()
        storedFlow(signed, attempts, copy, network = { broadcasts.incrementAndGet(); signed.tx.txid.toString() })

        compose.onNodeWithText("Lensly signed this cancel with your send at", substring = true).assertExists()
        compose.onNodeWithText("Set at", substring = true).assertExists()
        compose.onAllNodesWithText("Change Fee").assertCountEquals(0)
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        compose.onAllNodesWithText("Show This Cancel to Lensly").assertCountEquals(0)
        assertEquals(1, broadcasts.get())
        val stored = runBlocking { store.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        assertEquals(signed.tx.txid.toString(), stored.last().txid)
        assertEquals(Transaction.write(signed.tx).toHex(), stored.last().raw)
        assertEquals(signed.plan.feeSats, stored.last().plannedFee.toLong())
    }

    /** #2806 T6: the node's own refusal of the stored bytes drops them from the send's attempt, and Try Again opens a new cancel for Lensly to sign. */
    @Test
    fun theNodesRefusalDropsTheStoredCancelAndTryAgainSignsANewOne() {
        val (signed, attempts, copy) = storedCancelOfStoredSend()
        storedFlow(signed, attempts, copy, network = { throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.BroadcastRefused()) })
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        compose.onNodeWithText(EvmCancelCopy.START_NEW, substring = true).assertExists()
        compose.waitUntil(timeoutMillis = 10_000) { runBlocking { store.attempts(send.sendId) }.single().presignedCancel == null }
        compose.onNodeWithText("Try Again").performClick()
        compose.onNodeWithText("Change Fee").assertExists()
    }

    /**
     * #3294: the stored cancel and the cancel this flow plans can be one transaction (same rate, same change address). After the node refused the stored
     * cancel, Try Again opens a cancel that pays 1 sat more, so Lensly is never asked to sign the refused transaction again.
     */
    @Test
    fun tryAgainAfterTheNodesRefusalOpensACancelThatIsNotTheRefusedTransaction() {
        val (signed, attempts, copy) = storedCancelOfStoredSend()
        storedFlow(signed, attempts, copy, network = { throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.BroadcastRefused()) })
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        compose.onNodeWithText("Try Again").performClick()

        compose.onNodeWithText("Change Fee").assertExists()
        val refused = Transaction.write(signed.tx)
        val next = BtcCancel.unlike(signed.plan, listOf(refused))
        assertEquals(signed.plan.feeSats + 1, next.feeSats)
        assertTrue(shown(copyOf(next, attempts).cancelFee), "the review shows the cancel that pays 1 sat more")
        assertFalse(shown(copyOf(signed.plan, attempts).cancelFee), "never the refused one")
        assertEquals(listOf(refused.toHex()), runBlocking { store.attempts(send.sendId) }.single().refusedCancels)
    }

    /** A send of one coin stored as its first attempt, and its cancel at 22 sat/vB, whose one output is exactly the dust limit. */
    private fun dustCancelOfStoredSend(): Pair<BtcSendPlan, List<SendAttempt>> {
        fun cancelOf(value: Long): Pair<BtcSendPlan, List<SendAttempt>> {
            val coin = BtcCoin(BtcFixtures.funding(account, 0, 6, value, 8), 0, 0, 6)
            val small = BtcSend.plan(watch, BtcSpendable(listOf(coin), nextChangeIndex = 0), other, 600, 3.0)
            runBlocking { store.recordBtcBroadcast(small, sendTxid) }
            val attempts = runBlocking { store.attempts(small.sendId) }
            val pool = BtcSpendable(emptyList(), nextChangeIndex = 1, heldByPendingSend = true, pendingCoins = mapOf(sendTxid to small.coins))
            return BtcCancel.plan(watch, pool, attempts, 22.0) to attempts
        }
        // The cancel's size, so its fee, does not depend on the coin's value.
        return cancelOf(DUST_SATS + cancelOf(100_000).first.feeSats)
    }

    /**
     * PR #3301 review (lane B finding 2, lane A finding 5; Decision 2026-12-10): when the cancel that opens is the refused transaction and its output
     * less 1 sat would be dust, the review stays open with the dust words and Cancel This Send off, never a page with no cancel.
     */
    @Test
    fun aRefusedCancelWhoseRaisedFeeWouldLeaveDustKeepsTheReviewWithCancelThisSendOff() {
        val (cancel, attempts) = dustCancelOfStoredSend()
        assertEquals(DUST_SATS, cancel.amountSats)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BtcCancelFlow(
                        start = cancel,
                        planAt = { cancel },
                        leastRate = 1.0,
                        suggestedRate = 11.0,
                        copyOf = { copyOf(it, attempts) },
                        broadcast = { cancelTxid },
                        attempts = store,
                        sendConfirmed = { false },
                        onExplorer = {},
                        onLeave = {},
                        backLabel = "Back",
                        offline = null,
                        onLock = {},
                        refused = listOf(Transaction.write(cancel.tx)),
                    )
                }
            }
        }
        compose.onNodeWithText(BELOW_DUST_WORDS, substring = true).assertExists()
        compose.onNodeWithText("Change Fee").assertExists()
        compose.onNodeWithText("Cancel This Send").assertIsNotEnabled()
    }

    /** The words of the stored cancel [signed] when Blocks take 1,000 sat/vB now: its fee is low (frame presign-low). */
    private fun lowCopyOf(signed: BtcSignedCancel, attempts: List<SendAttempt>) =
        BtcCancel.copyOf(signed.plan, attempts, SendAccountName("Savings", null), null, "Bitcoin Testnet4", signedAtMs = 0L, blocksRate = 1_000.0)

    /**
     * PR #3265 review (lane A, finding 1): a stored cancel whose fee is low now shows the presign-low page with the sat/vB sentence, and its primary action
     * opens a new cancel for Lensly to sign (the Change Fee review), sending nothing.
     */
    @Test
    fun aLowStoredCancelOffersANewCancelSignedOnLenslyFirst() {
        val (signed, attempts, _) = storedCancelOfStoredSend()
        val broadcasts = AtomicInteger()
        storedFlow(signed, attempts, lowCopyOf(signed, attempts), network = { broadcasts.incrementAndGet(); cancelTxid })

        compose.onNodeWithText("Blocks take about 1000 sat/vB now, above this cancel's", substring = true).assertExists()
        compose.onNodeWithText(EvmCancelCopy.SEND_SIGNED).assertExists()
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onNodeWithText(EvmCancelCopy.SIGN_NEW).performClick()

        compose.onNodeWithText("Change Fee").assertExists()
        compose.onNodeWithText("Cancel This Send").assertExists()
        assertEquals(0, broadcasts.get())
    }

    /** PR #3265 review (lane A, finding 1): on the presign-low page, Send the Signed Cancel Now sends the stored bytes at once. */
    @Test
    fun aLowStoredCancelIsSentAtOnceFromSendTheSignedCancelNow() {
        val (signed, attempts, _) = storedCancelOfStoredSend()
        val broadcasts = AtomicInteger()
        storedFlow(signed, attempts, lowCopyOf(signed, attempts), network = { broadcasts.incrementAndGet(); cancelTxid })
        compose.onNodeWithText(EvmCancelCopy.SEND_SIGNED).performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown("Your Cancel Is on Its Way") }
        assertEquals(1, broadcasts.get())
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), runBlocking { store.attempts(send.sendId) }.map { it.kind })
    }

    /**
     * PR #3265 review (lane A, finding 3): a first try that never left (no network at all) is no unknown outcome, so the node's refusal of the second try is
     * final, as the page says, and drops the stored cancel; it is not offered again.
     */
    @Test
    fun theNodesRefusalAfterATryThatNeverLeftDropsTheStoredCancel() {
        val (signed, attempts, copy) = storedCancelOfStoredSend()
        val tries = AtomicInteger()
        storedFlow(signed, attempts, copy, network = {
            if (tries.incrementAndGet() == 1) throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.Transient(app.lumio.data.provider.NotSent("no network")))
            throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.BroadcastRefused())
        })
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { tries.get() == 1 && shown("Try Again") }
        compose.onNodeWithText("Try Again").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { tries.get() == 2 && shown(EvmCancelCopy.START_NEW) }
        compose.waitUntil(timeoutMillis = 10_000) { runBlocking { store.attempts(send.sendId) }.single().presignedCancel == null }
    }

    /** A refusal that says nothing about the bytes (a rejected key) keeps the stored cancel and Try Again sends the same bytes again. */
    @Test
    fun aRefusalByTheProviderKeepsTheStoredCancel() {
        val (signed, attempts, copy) = storedCancelOfStoredSend()
        val broadcasts = AtomicInteger()
        storedFlow(signed, attempts, copy, network = {
            broadcasts.incrementAndGet()
            throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.Fatal("The provider rejected the request."))
        })
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.NOT_SENT_HEADING) }
        assertEquals(signed.signedAtMs, runBlocking { store.attempts(send.sendId) }.single().presignedCancel?.signedAtMs)
        compose.onNodeWithText("Try Again").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { broadcasts.get() == 2 }
    }

    /** The send confirmed before the stored cancel reached the node: the page says the send is no longer pending. */
    @Test
    fun aStoredCancelRefusedAfterTheSendConfirmedShowsTheSendIsNoLongerPending() {
        val (signed, attempts, copy) = storedCancelOfStoredSend()
        storedFlow(signed, attempts, copy, network = { throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.BroadcastRefused()) }, confirmed = { true })
        compose.onNodeWithText("Cancel This Send").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { shown(EvmCancelCopy.USED_HEADING) }
        compose.onNodeWithText(BtcCancel.CONFIRMED).assertExists()
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
    }
}
