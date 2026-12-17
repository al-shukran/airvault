package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Solana Network Fee sheet (#2810): while a send of the account is pending with the nonce value the new send names, the sheet shows the Nonce section
 * with that send's row and the warning that only one of the two can go through. With no such send, it shows none of it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1000dp-port-420dpi")
class SolanaFeeSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(pending: PendingNonceRow?) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SolanaFeeSheet(
                        visible = true,
                        networkFee = "0.000005 SOL",
                        timing = "About 1 second on Solana",
                        priority = false,
                        priorityFee = "0.0000206 SOL",
                        onApply = {},
                        onClose = {},
                        pending = pending,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun aPendingSendWithTheSameNonceShowsTheNonceSection() {
        show(PendingNonceRow("12.5 SOL to Lena Park · sent 14:02"))
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("NONCE").assertExists()
        compose.onNodeWithText("Nonce Reused · Your Pending Send", substring = true).assertExists()
        compose.onNodeWithText("12.5 SOL to Lena Park · sent 14:02", substring = true).assertExists()
        compose.onNodeWithText("This send replaces your pending send. Only one of the two can go through.", substring = true).assertExists()
        compose.onNodeWithText("Changes apply when you close this sheet.").assertExists()
    }

    @Test
    fun noPendingSendShowsNoNonceSection() {
        show(null)
        compose.onAllNodesWithText("NONCE").assertCountEquals(0)
        compose.onAllNodesWithText("Nonce Reused", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Only one of the two can go through", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Priority Fee").assertExists()
        compose.onNodeWithText("A priority fee of 0.0000206 SOL can get it processed sooner.").assertExists()
        compose.onNodeWithText("Changes apply when you close this sheet.").assertExists()
    }

    /** The approved frame us-sheet-sol starts the sheet 112 dp below the screen's top, runs it to the bottom, and sets the title 26 dp below its top edge. */
    @Test
    fun theSheetSpansFromTheFramesTopToTheBottom() {
        show(PendingNonceRow("12.5 SOL to Lena Park · sent 14:02"))
        val sheet = compose.onNodeWithTag("clearAirSheet").getUnclippedBoundsInRoot()
        assertEquals(112f, sheet.top.value, 0.5f)
        assertEquals(1000f, sheet.bottom.value, 0.5f)
        val title = compose.onNodeWithText("Network Fee").getUnclippedBoundsInRoot()
        assertEquals(sheet.top.value + 26f, title.top.value, 0.5f)
    }
}
