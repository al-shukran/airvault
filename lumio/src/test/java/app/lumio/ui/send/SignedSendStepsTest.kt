package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.app.isolated
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.provider.ProviderError
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import java.net.SocketTimeoutException // CI_ALLOW_NETWORK_REFERENCE: exception type only, used as a fixture; no network access
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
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

    private fun show(machine: SubmitMachine<*, String>, seconds: Int, onStop: () -> Unit = {}) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SignedSendSteps(
                        machine = machine,
                        headline = "Your MON Is on Its Way",
                        amount = "0.25 MON",
                        recipient = "FelixStone",
                        address = "0x1020000000000000000000000000000000001234",
                        network = "Monad Testnet",
                        timing = "About 1 second",
                        fromName = "Account 1",
                        arrival = null,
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
}
