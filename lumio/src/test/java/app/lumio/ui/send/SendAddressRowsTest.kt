package app.lumio.ui.send

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.kit.ADDRESS_LINE_TAG
import app.lumio.ui.kit.compactAddressText
import app.lumio.ui.kit.spokenAddress
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The To row of the amount page (#2667). An EVM address is its compact form after the detail, on one line at large text. Any other address keeps the
 * grouped short form under the header, as master draws it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendAddressRowsTest {
    @get:Rule
    val compose = createComposeRule()

    private val evm = "0xF278cF59F5d0E2A6d0C3c2f4A9d2a3D9f25C1cdb"
    private val bitcoin = "tb1q4p6657qf5zkglzhgr8nzqrm8693u5wwr7sftwc"

    @Test
    fun theBitcoinToRowShowsTheGroupedShortAddressNotTheCompactOne() {
        compose.setContent { ClearAirTheme { amountPage(toTitle = "Cold Storage", toDetail = "", toAddress = bitcoin) } }

        val line = compose.onNodeWithTag(ADDRESS_LINE_TAG, useUnmergedTree = true)
        line.assertIsDisplayed()
        assertEquals(spokenAddress(bitcoin).text, line.fetchSemanticsNode().config[SemanticsProperties.Text].single().text, "the grouped short form, as it is spoken")
        compose.onAllNodesWithText(compactAddressText(bitcoin), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun theCompactAddressOfAnEvmToRowIsOnOneLineAtLargeText() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
                ClearAirTheme { amountPage(toTitle = "Long Term Savings for the Family", toDetail = "Your account", toAddress = evm) }
            }
        }

        val row = compose.onNodeWithText("Your account", substring = true, useUnmergedTree = true)
        val text = row.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        val start = text.indexOf("0x")
        assertTrue(start >= 0, "the detail line holds the address: " + text)
        assertEquals(compactAddressText(evm), text.substring(start).replace("\u2060", ""), "the compact form, with no break inside it")
        val layouts = mutableListOf<TextLayoutResult>()
        row.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(layout.getLineForOffset(start), layout.getLineForOffset(text.length - 1), "the address is laid out on one line: " + text)
    }

    @Composable
    private fun amountPage(toTitle: String, toDetail: String, toAddress: String) {
        SendAmountPage(
            symbol = "ETH",
            toTitle = toTitle,
            toDetail = toDetail,
            toAddress = toAddress,
            fromTitle = "PulsarNova",
            fromDetail = "12.5 ETH available",
            asset = null,
            onAsset = null,
            amount = "0.25",
            onAmount = {},
            amountError = null,
            leaves = "Leaves 12.2466001 ETH after the fee",
            onUseMax = {},
            networkName = "Ethereum",
            feeText = "Up to 0.0033999 ETH",
            onFee = {},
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
