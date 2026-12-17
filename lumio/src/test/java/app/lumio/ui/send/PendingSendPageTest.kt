package app.lumio.ui.send

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.tx.AttemptKind
import app.lumio.transactions.PendingSendFrames
import app.lumio.transactions.PendingSendView
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pending Send's actions (#2764 T1): Cancel This Send leads while no cancel is out, and Close leads once one is (frame cancelling-eth, #2805 T6), so
 * a second cancel is never offered from it; each attempt's transaction ID opens that attempt on the explorer; and the Pending Send row of the sent
 * screen's card opens the screen, while a chain whose screen is not built keeps the row with no action.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1600dp-port-420dpi")
class PendingSendPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var cancels = 0
    private var replaces = 0
    private var closes = 0
    private val opened = mutableListOf<String>()

    private fun show(view: PendingSendView, cancel: Boolean = true, explorer: Boolean = true) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PendingSendPage(
                        view = view,
                        onCancel = if (cancel) ({ cancels++ }) else null,
                        onExplorer = if (explorer) ({ opened += it }) else null,
                        onClose = { closes++ },
                        backLabel = "Back",
                        onBack = {},
                        onLock = {},
                        onReplace = { replaces++ },
                    )
                }
            }
        }
    }

    @Test
    fun replaceSendIsOfferedWhileTheSendIsPendingAndOnceItsCancelIsOutButNeverOnAnOutcome() {
        var view by androidx.compose.runtime.mutableStateOf(PendingSendFrames.pendEth())
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PendingSendPage(
                        view = view,
                        onCancel = { cancels++ },
                        onExplorer = { opened += it },
                        onClose = { closes++ },
                        backLabel = "Back",
                        onBack = {},
                        onLock = {},
                        onReplace = { replaces++ },
                    )
                }
            }
        }
        compose.onNodeWithText("Replace Send").performClick()
        assertEquals(1, replaces)

        view = PendingSendFrames.cancellingEth()
        compose.onNodeWithText("Replace Send").performClick()
        assertEquals(2, replaces)

        view = PendingSendFrames.cancelledEth()
        compose.onAllNodesWithText("Replace Send").assertCountEquals(0)
        view = PendingSendFrames.lateEth()
        compose.onAllNodesWithText("Replace Send").assertCountEquals(0)
    }

    @Test
    fun aPendingSendLeadsWithCancelThisSendAndClosesFromItsTextAction() {
        show(PendingSendFrames.pendEth())
        compose.onNodeWithText("Sending 4.85 ETH").assertExists()
        compose.onNodeWithText("Cancel This Send").performClick()
        compose.onNodeWithText("Close").performClick()
        assertEquals(1, cancels)
        assertEquals(1, closes)
    }

    @Test
    fun withACancelOutCloseLeadsAndNoSecondCancelIsOffered() {
        show(PendingSendFrames.cancellingEth())
        compose.onNodeWithText("Cancelling Your Send").assertExists()
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onNodeWithText("Close").performClick()
        assertEquals(1, closes)
        assertEquals(0, cancels)
    }

    @Test
    fun aChainWithNoCancelLeadsWithClose() {
        show(PendingSendFrames.pendEth(), cancel = false)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onAllNodesWithText("Close").assertCountEquals(1)
    }

    @Test
    fun eachTransactionIdOpensItsOwnAttemptAndViewOnExplorerTheSend() {
        val view = PendingSendFrames.cancellingEth()
        show(view)
        compose.onNodeWithText(view.attempts[1].shortTxid).performScrollTo().performClick()
        compose.onNodeWithText("View on Explorer").performClick()
        assertEquals(listOf(view.attempts[1].txid, view.attempts[0].txid), opened)
    }

    /** #3773: after Replace Send, View on Explorer opens the replacement, the newest attempt that is not a cancel, not the first attempt. */
    @Test
    fun afterAReplacementViewOnExplorerOpensTheReplacement() {
        val replaced = PendingSendFrames.send()
            .copy(index = 1, kind = AttemptKind.REPLACE, txid = "0x" + "ab".repeat(32), sentAtMs = PendingSendFrames.CANCEL_MS)
        show(PendingSendFrames.view(listOf(PendingSendFrames.send(), replaced, PendingSendFrames.cancel().copy(index = 2))))
        compose.onNodeWithText("View on Explorer").performClick()
        assertEquals(listOf(replaced.txid), opened)
    }

    @Test
    fun withNoExplorerNoLinkShows() {
        show(PendingSendFrames.pendEth(), explorer = false)
        compose.onAllNodesWithText("View on Explorer").assertCountEquals(0)
    }

    @Test
    fun thePendingSendRowOfTheSentScreenOpensPendingSendOnlyWhenTheChainHasIt() {
        var opens = 0
        var withScreen by androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendOnItsWayPage(
                        headline = "Your ETH Is on Its Way",
                        summary = "4.85 ETH to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2",
                        network = "Ethereum",
                        timing = "Waiting for the network to confirm the transaction.",
                        recipient = "0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2",
                        signedAtMs = 0L,
                        sentAtMs = 0L,
                        arrived = false,
                        explorerLabel = null,
                        onExplorer = {},
                        onDone = {},
                        onCancel = {},
                        backLabel = "Back",
                        onBack = {},
                        onLock = {},
                        onPendingSend = if (withScreen) ({ opens++ }) else null,
                    )
                }
            }
        }
        compose.onNodeWithText("Pending Send").performClick()
        assertEquals(1, opens)
        withScreen = false
        compose.waitForIdle()
        compose.onNodeWithText("Pending Send").performClick()
        assertEquals(1, opens)
    }

    @Test
    fun aConfirmedCancelLeadsWithCloseOffersNoCancelAndTheExplorerOpensTheCancel() {
        val view = PendingSendFrames.cancelledEth()
        show(view)
        compose.onNodeWithText("Send Cancelled").assertExists()
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onAllNodesWithText("Copy Transaction ID").assertCountEquals(0)
        compose.onNodeWithText("View on Explorer").performClick()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf(view.attempts[1].txid), opened)
        assertEquals(1, closes)
        assertEquals(0, cancels)
    }

    /** #4121: the LATE copy button reads "Copied ✓" after a tap, as the Receive copy button does. */
    @Test
    fun theLateCopyButtonSaysCopiedAfterATap() {
        show(PendingSendFrames.lateEth())
        compose.onNodeWithText("Copy Transaction ID").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Copied ✓").assertExists()
    }

    /** #4227: the LATE copy button is a polite live region, and its label reads Copy Transaction ID again 1.5 s after the tap. */
    @Test
    fun theLateCopyButtonIsAPoliteLiveRegionAndRevertsAfter1500Ms() {
        show(PendingSendFrames.lateEth())
        compose.onNodeWithText("Copy Transaction ID").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Copied ✓").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
        compose.onNodeWithText("Copy Transaction ID").assertExists()
        compose.onAllNodesWithText("Copied ✓").assertCountEquals(0)
    }

    @Test
    fun aSendThatConfirmedFirstLeadsWithCopyTransactionIdOfTheSend() {
        val view = PendingSendFrames.lateEth()
        show(view)
        compose.onNodeWithText("Confirmed · 14:11 · $20,785.65").assertExists()
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onNodeWithText("Copy Transaction ID").performClick()
        val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
        assertEquals(view.attempts[0].txid, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        compose.onNodeWithText("View on Explorer").performClick()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf(view.attempts[0].txid), opened)
        assertEquals(1, closes)
    }
}
