package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.app.isolated
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.ProviderError
import app.lumio.send.ArrivalWatch
import app.lumio.send.Landing
import app.lumio.send.NoArrivalNotice
import app.lumio.send.SendArrivals
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import java.net.SocketTimeoutException // CI_ALLOW_NETWORK_REFERENCE: exception type only, used as a fixture; no network access
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Last Chance pause of a signed send, as the Transactions settings set it: the countdown runs for that many seconds, then Lumio broadcasts the
 * transaction once. At zero there is no countdown: nothing is broadcast until Send Now, and Stop, Don't Send discards the signed send.
 */
@RunWith(RobolectricTestRunner::class)
class SignedSendStepsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun machine(broadcasts: AtomicInteger): SubmitMachine<Unit, String> = SubmitMachine(
        Unit,
        { broadcasts.incrementAndGet(); "id" },
        { e, _ -> SubmitFailure(e.message.orEmpty()) },
        clock = { 0L },
    )

    private fun show(
        machine: SubmitMachine<*, String>,
        seconds: Int,
        onStop: () -> Unit = {},
        arrival: ArrivalWatch? = null,
        droppedWords: DroppedSend = DroppedSend.SEND,
        recipient: String = "FelixStone",
        nameDropped: Boolean = false,
        fromAddress: String? = null,
    ) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SignedSendSteps(
                        machine = machine,
                        headline = "Your MON Is on Its Way",
                        amount = "0.25 MON",
                        recipient = recipient,
                        address = "0x1020000000000000000000000000000000001234",
                        network = "Monad Testnet",
                        timing = "About 1 second",
                        fromName = "Account 1",
                        arrival = arrival,
                        explorerUrl = { null },
                        onExplorer = {},
                        onSent = {},
                        onStop = onStop,
                        onDone = {},
                        onReview = {},
                        backLabel = "Review",
                        lastChanceSeconds = seconds,
                        offline = null,
                        onLock = {},
                        onCancel = {},
                        droppedWords = droppedWords,
                        nameDropped = nameDropped,
                        fromAddress = fromAddress,
                    )
                }
            }
        }
    }

    @Test
    fun theSendWaitsForThePauseThenBroadcastsOnce() {
        compose.mainClock.autoAdvance = false
        val broadcasts = AtomicInteger()
        show(machine(broadcasts), seconds = 2)

        compose.waitForIdle()
        compose.onAllNodesWithText("Sending 0.25 MON to FelixStone in 2 seconds.").assertCountEquals(1)
        assertEquals(0, broadcasts.get())

        compose.mainClock.advanceTimeBy(2_000L)
        compose.waitForIdle()
        assertEquals(1, broadcasts.get())
    }

    /** #3766: the failed page of an EVM send names the sender with its full address, in the address face. */
    @Test
    fun theFailedPageNamesTheSenderWithItsFullAddressInTheAddressFace() {
        compose.mainClock.autoAdvance = false
        val from = "0x1020000000000000000000000000000000001234"
        show(failing(ProviderError.Transient(SocketTimeoutException("timeout"))), seconds = 0, fromAddress = from)

        compose.waitForIdle()
        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("may have left", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertSenderWithAddress(layouts.single(), "Your 0.25 MON may have left ${isolated("Account 1")} (${groupAddress(from)}). Check its activity before you try again.", from)
    }

    /** #3766: the page of a broadcast the network refused names the sender with its full address too, in the address face. */
    @Test
    fun theRefusedPageNamesTheSenderWithItsFullAddressInTheAddressFace() {
        compose.mainClock.autoAdvance = false
        val from = "0x1020000000000000000000000000000000001234"
        show(failing(ProviderError.Fatal("The endpoint returned a JSON-RPC error.")), seconds = 0, fromAddress = from)

        compose.waitForIdle()
        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.onAllNodesWithText("Nothing Left Your Account", ignoreCase = true).assertCountEquals(1)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("is still in", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertSenderWithAddress(layouts.single(), "Your 0.25 MON is still in ${isolated("Account 1")} (${groupAddress(from)}). The network did not take this send.", from)
    }

    /** The body reads [expected], the sender's name then its full address, and the address of [from] is drawn in the address face. */
    private fun assertSenderWithAddress(layout: TextLayoutResult, expected: String, from: String) {
        val body = layout.layoutInput.text
        assertEquals(expected, body.text)
        val run = groupAddress(from)
        val start = body.text.indexOf(run)
        assertEquals(
            ClearAirType.address.fontFamily,
            body.spanStyles.lastOrNull { it.start <= start && it.end >= start + run.length }?.item?.fontFamily,
            "The sender's address on the failed page is not in the address face.",
        )
    }

    /** Taps Send Now: at zero seconds it is the only way the signed send goes out. */
    private fun sendNow() {
        compose.onNodeWithText("Send Now").performClick()
    }

    private fun failing(error: Exception): SubmitMachine<Unit, String> =
        SubmitMachine(Unit, { throw error }, { _, _ -> SubmitFailure("The endpoint did not answer.") }, clock = { 0L })

    @Test
    fun aBroadcastThatMayHaveLeftDoesNotSayNothingWasSent() {
        compose.mainClock.autoAdvance = false
        show(failing(ProviderError.Transient(SocketTimeoutException("timeout"))), seconds = 0)

        compose.waitForIdle()
        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.onAllNodesWithText("We Couldn't Confirm It Was Sent", ignoreCase = true).assertCountEquals(1)
        compose.onAllNodesWithText("Nothing Left Your Account", ignoreCase = true).assertCountEquals(0)
        compose.onAllNodesWithText("Nothing was sent.", substring = true, ignoreCase = true).assertCountEquals(0)
        compose.onAllNodesWithText("Your 0.25 MON may have left ${isolated("Account 1")}. Check its activity before you try again.").assertCountEquals(1)
        compose.onAllNodesWithText(
            "The network may have taken the transaction. Check the account's activity before you try again. " +
                "Try again sends the same signed transaction, and the network may answer that it already has it.",
        ).assertCountEquals(1)
    }

    @Test
    fun aRefusedBroadcastStillSaysNothingLeftTheAccount() {
        compose.mainClock.autoAdvance = false
        show(failing(ProviderError.Fatal("The endpoint returned a JSON-RPC error.")), seconds = 0)

        compose.waitForIdle()
        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.onAllNodesWithText("Nothing Left Your Account", ignoreCase = true).assertCountEquals(1)
        compose.onAllNodesWithText("We Couldn't Confirm It Was Sent", ignoreCase = true).assertCountEquals(0)
        compose.onAllNodesWithText("Your 0.25 MON is still in ${isolated("Account 1")}. The network did not take this send.").assertCountEquals(1)
        compose.onAllNodesWithText("Try Again sends the same signed transaction. Lensly does not need to sign it again.").assertCountEquals(1)
    }

    @Test
    fun aRefusedSendThatCanNeverBeSentAgainSaysItCanNoLongerBeSent() {
        compose.mainClock.autoAdvance = false
        val refused = SubmitMachine<Unit, String>(
            Unit,
            { throw ProviderError.Fatal("The endpoint returned a JSON-RPC error.") },
            { _, _ -> SubmitFailure("The endpoint returned a JSON-RPC error.", retryable = false) },
            clock = { 0L },
        )
        show(refused, seconds = 0)

        compose.waitForIdle()
        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.onAllNodesWithText("Nothing Left Your Account", ignoreCase = true).assertCountEquals(1)
        compose.onAllNodesWithText("Your 0.25 MON is still in ${isolated("Account 1")}. The network did not take this send.").assertCountEquals(1)
        compose.onAllNodesWithText("This signed transaction can no longer be sent. Start the send again, and Lensly signs it afresh.").assertCountEquals(1)
        compose.onAllNodesWithText("Try Again sends the same signed transaction", substring = true).assertCountEquals(0)
    }

    @Test
    fun anExpiredSendAfterATimeoutSaysItCanNoLongerBeSent() {
        compose.mainClock.autoAdvance = false
        val attempts = AtomicInteger()
        val machine = SubmitMachine<Unit, String>(
            Unit,
            {
                if (attempts.incrementAndGet() == 1) throw ProviderError.Transient(SocketTimeoutException("timeout"))
                throw ProviderError.Fatal("The blockhash expired.")
            },
            { e, _ -> SubmitFailure("The endpoint did not answer.", retryable = e is ProviderError.Transient) },
            clock = { 0L },
        )
        show(machine, seconds = 0)

        compose.waitForIdle()
        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.onAllNodesWithText("same signed transaction", substring = true, ignoreCase = true).assertCountEquals(1)
        compose.onNodeWithText("Try Again", ignoreCase = true).performClick()
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()

        assertEquals(2, attempts.get())
        compose.onAllNodesWithText("We Couldn't Confirm It Was Sent", ignoreCase = true).assertCountEquals(1)
        compose.onAllNodesWithText("Check the account's activity", substring = true, ignoreCase = true).assertCountEquals(1)
        compose.onAllNodesWithText("can no longer be sent", substring = true, ignoreCase = true).assertCountEquals(1)
        compose.onAllNodesWithText("same signed transaction", substring = true, ignoreCase = true).assertCountEquals(0)
        compose.onAllNodesWithText("Your 0.25 MON may have left ${isolated("Account 1")}. Check its activity before you try again.").assertCountEquals(1)
        compose.onAllNodesWithText(
            "The network may have taken the transaction. Check the account's activity before you try again. " +
                "This signed transaction can no longer be sent. Start the send again, and Lensly signs it afresh.",
        ).assertCountEquals(1)
    }

    @Test
    fun zeroNeverBroadcastsOnItsOwnAndSendNowSendsOnce() {
        compose.mainClock.autoAdvance = false
        val broadcasts = AtomicInteger()
        show(machine(broadcasts), seconds = 0)

        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(600_000L)
        compose.waitForIdle()
        assertEquals(0, broadcasts.get())
        compose.onAllNodesWithText("Lumio waits for Send Now to send 0.25 MON to FelixStone.").assertCountEquals(1)
        compose.onAllNodesWithText("0").assertCountEquals(0)
        compose.onNodeWithText("Send Now").assertIsEnabled()
        compose.onNodeWithText("Stop, Don't Send").assertIsEnabled()

        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
        assertEquals(1, broadcasts.get())
    }

    @Test
    fun zeroStopDontSendDiscardsTheSignedSend() {
        compose.mainClock.autoAdvance = false
        val broadcasts = AtomicInteger()
        var stopped = 0
        show(machine(broadcasts), seconds = 0, onStop = { stopped += 1 })

        compose.waitForIdle()
        compose.onNodeWithText("Stop, Don't Send").performClick()
        compose.mainClock.advanceTimeBy(600_000L)
        compose.waitForIdle()
        assertEquals(1, stopped)
        assertEquals(0, broadcasts.get())
    }

    @Test
    fun oneSecondStillCountsDownThenBroadcastsOnce() {
        compose.mainClock.autoAdvance = false
        val broadcasts = AtomicInteger()
        show(machine(broadcasts), seconds = 1)

        compose.waitForIdle()
        compose.onAllNodesWithText("Sending 0.25 MON to FelixStone in 1 second.").assertCountEquals(1)
        assertEquals(0, broadcasts.get())

        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
        assertEquals(1, broadcasts.get())
    }

    private val lastMoment = "Changed your mind? This is the last moment you can stop it. After this, no one can."

    /**
     * #3423: the recipient's name looks like part of an address, so the pages show its address alone. Last Chance starts its note under the sentence
     * with why, and On Its Way its line under the heading.
     */
    @Test
    fun lastChanceAndOnItsWaySayWhyTheRecipientsNameIsNotShown() {
        compose.mainClock.autoAdvance = false
        val grouped = "0x1020 0000 0000 0000 0000 0000 0000 0000 0000 1234"
        show(machine(AtomicInteger()), seconds = 0, recipient = grouped, nameDropped = true)
        compose.waitForIdle()
        shows("Lumio waits for Send Now to send 0.25 MON to $grouped.")
        shows("$ADDRESS_LIKE_NAME_REASON\n$lastMoment")

        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
        shows("Your MON Is on Its Way")
        shows("$ADDRESS_LIKE_NAME_REASON\n0.25 MON to $grouped")
    }

    /** #3423: a name that shows needs no reason on either page. */
    @Test
    fun aShownNameAddsNoReason() {
        compose.mainClock.autoAdvance = false
        show(machine(AtomicInteger()), seconds = 0)
        compose.waitForIdle()
        shows(lastMoment)
        compose.onAllNodesWithText(ADDRESS_LIKE_NAME_REASON, substring = true).assertCountEquals(0)

        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
        shows("0.25 MON to FelixStone")
        compose.onAllNodesWithText(ADDRESS_LIKE_NAME_REASON, substring = true).assertCountEquals(0)
    }

    /** A sent transaction whose watch reads [landing] on [network] at once. */
    private fun sentAndRead(network: NetworkId, landing: Landing, droppedWords: DroppedSend = DroppedSend.SEND) {
        compose.mainClock.autoAdvance = false
        val arrivals = SendArrivals(CoroutineScope(Dispatchers.Unconfined), NoArrivalNotice, foreground = { true })
        show(machine(AtomicInteger()), seconds = 0, arrival = ArrivalWatch(arrivals, network, "Your MON Has Arrived") { landing }, droppedWords = droppedWords)
        compose.waitForIdle()
        sendNow()
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
    }

    private fun shows(text: String, count: Int = 1) = compose.onAllNodesWithText(text).assertCountEquals(count)

    /** #3321: a reverted transaction is in a block, so the explorer shows its reason and it paid its fee. */
    @Test
    fun aRevertedSendSaysTheExplorerShowsTheReason() {
        sentAndRead(NetworkId(Networks.evm(10143), testnet = true), Landing.REFUSED)
        shows("It Did Not Go Through")
        shows("The network took the transaction, then did not complete it.")
        shows("The explorer shows the reason. A new send shows every detail again before Lensly signs it.")
        shows(DroppedSend.SEND.heading, 0)
    }

    private fun assertDroppedPage(happened: String) {
        shows("Your Send Did Not Confirm")
        shows("The network did not complete this send.")
        shows(happened)
        shows("Check the account's activity before you send again. A new send shows every detail again before Lensly signs it.")
        shows("It Did Not Go Through", 0)
        compose.onAllNodesWithText("The explorer shows the reason", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("the amount did not arrive", substring = true).assertCountEquals(0)
    }

    /** #3321: an EVM send whose nonce another transaction used is in no block: no explorer reason, no fee. */
    @Test
    fun aDroppedEvmSendSaysItsNonceWasUsedAndNoFeeWasPaid() {
        sentAndRead(NetworkId(Networks.evm(10143), testnet = true), Landing.DROPPED)
        assertDroppedPage("A confirmed transaction from this account used its nonce, so this send can no longer confirm. You paid no fee for it.")
    }

    /** #3321: a Solana send the network can no longer include. */
    @Test
    fun aDroppedSolanaSendSaysTheNetworkCanNoLongerIncludeIt() {
        sentAndRead(NetworkId(Networks.SOL_DEVNET, testnet = true), Landing.DROPPED)
        assertDroppedPage("The network can no longer include this send, so it will not confirm. You paid no fee for it.")
    }

    /** #3359: a Solana send whose nonce another transaction took is no longer pending, and the page makes no claim about the fee (Decision 2026-12-10). */
    @Test
    fun aSolanaSendWhoseNonceAnotherTransactionTookIsNoLongerPending() {
        sentAndRead(NetworkId(Networks.SOL_DEVNET, testnet = true), Landing.TAKEN)
        shows("Your Send Is No Longer Pending")
        shows("The network did not complete this send.")
        shows("Another transaction used this send's nonce, so this send can no longer confirm.")
        shows("Check the account's activity before you send again. A new send shows every detail again before Lensly signs it.")
        compose.onAllNodesWithText("fee", substring = true).assertCountEquals(0)
        shows("Your Send Did Not Confirm", 0)
        shows("It Did Not Go Through", 0)
    }

    /** The Solana one-time setup is not a send: its dropped page names the setup (Decision 2026-12-10). */
    @Test
    fun aDroppedSetupSaysTheSetupNotASend() {
        sentAndRead(NetworkId(Networks.SOL_DEVNET, testnet = true), Landing.DROPPED, DroppedSend.SETUP)
        shows("This Setup Did Not Confirm")
        shows("The network did not complete this setup.")
        shows("The network can no longer include this setup, so it will not confirm. You paid no fee for it.")
        shows("Start the setup again from the send. A new setup shows every detail again before Lensly signs it.")
        shows("Your Send Did Not Confirm", 0)
    }

    /** An Algorand opt-in is not a send: its dropped page names the opt-in (Decision 2026-12-10). */
    @Test
    fun aDroppedOptInSaysTheOptInNotASend() {
        sentAndRead(NetworkId(Networks.ALGO_TESTNET, testnet = true), Landing.DROPPED, DroppedSend.OPT_IN)
        shows("This Opt-In Did Not Confirm")
        shows("The network did not complete this opt-in.")
        shows("No block included this opt-in, so you paid no fee for it.")
        shows("Check the account's activity before you opt in again. A new opt-in shows every detail again before Lensly signs it.")
        shows("Your Send Did Not Confirm", 0)
    }

    /** #3321: an Algorand send past its last valid round. */
    @Test
    fun aDroppedAlgorandSendSaysNoBlockIncludedIt() {
        sentAndRead(NetworkId(Networks.ALGO_TESTNET, testnet = true), Landing.DROPPED)
        assertDroppedPage("No block included this send, so you paid no fee for it.")
    }
}
