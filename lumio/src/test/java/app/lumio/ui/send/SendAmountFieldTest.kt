package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEditable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Send amount field is named Amount, and its error is bound to it and announced on the page (WCAG 1.3.1, 3.3.1, 4.1.3, #4264). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class SendAmountFieldTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theAmountFieldIsNamedAndItsErrorIsBoundToIt() {
        compose.setContent { ClearAirTheme { SendAmountInput(value = "1", onValueChange = {}, symbol = "BTC", error = ERROR) } }
        compose.onNode(isEditable()).assert(hasContentDescription("Amount", substring = true))
        compose.onNode(isEditable()).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, ERROR))
    }

    @Test
    fun theAmountErrorOnThePageIsAPoliteLiveRegion() {
        compose.setContent { ClearAirTheme { amountPage(amountError = ERROR) } }
        compose.onNode(hasText(ERROR) and isPolite, useUnmergedTree = true).assertExists()
    }

    @Composable
    private fun amountPage(amountError: String?) {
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
            amountError = amountError,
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

    private companion object {
        const val ERROR = "Enter a smaller amount."
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
