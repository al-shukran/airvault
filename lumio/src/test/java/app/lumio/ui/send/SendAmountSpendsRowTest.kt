package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.lensly.ui.theme.ClearAirTheme
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Spends row of the Bitcoin amount page: its label "Spends" on the left, its value "5 Inputs" on the right before the chevron. The owner saw
 * the whole row as one grey label on 2026-12-06.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class SendAmountSpendsRowTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theSpendsLabelIsOnTheLeftAndItsInputsAreRightAligned() {
        compose.setContent { ClearAirTheme { amountPage() } }

        val label = compose.onNodeWithText("Spends").fetchSemanticsNode()
        val value = compose.onNodeWithText("5 Inputs").fetchSemanticsNode()
        val screen = compose.onRoot().fetchSemanticsNode()

        assertTrue(label.positionInRoot.x < screen.size.width / 2f, "the label Spends is on the left")
        assertTrue(value.positionInRoot.x + value.size.width > screen.size.width / 2f, "the value 5 Inputs is right of the screen centre")
    }

    @Composable
    private fun amountPage() {
        SendAmountPage(
            symbol = "BTC",
            toTitle = "Ana",
            toDetail = "",
            toAddress = "tb1q5k8h7sx9a0m6y2l4d3f8n0c7u9t2e6r4w1z3x5",
            fromTitle = "Native SegWit",
            fromDetail = "0.0051 BTC available",
            asset = null,
            onAsset = null,
            amount = "0.0044",
            onAmount = {},
            amountError = null,
            leaves = null,
            onUseMax = null,
            networkName = "Bitcoin Testnet4",
            feeText = "0.00000826 BTC",
            onFee = {},
            spends = "5 Inputs",
            onSpends = {},
            note = null,
            canReview = true,
            onReview = {},
            onChangeRecipient = {},
            backLabel = "Recipient",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }
}
