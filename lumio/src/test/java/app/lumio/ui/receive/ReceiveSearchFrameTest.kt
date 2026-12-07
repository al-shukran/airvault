package app.lumio.ui.receive

import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The asset step's search field against the approved frame (p2-23) at 1 px = 1 dp: the search glyph sits at 32 dp, and the field's text starts
 * at 62 dp, 10 dp after the glyph's 20 dp box.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-port-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveSearchFrameTest {
    @get:Rule
    val compose = createComposeRule()

    private val pulsar = ReceiveAccount(name = "PulsarNova", label = "Trading", group = "DeFi", address = "0x1020304050607080901122b", index = 5)
    private val monad = ReceiveNetwork(name = "Monad Testnet", icon = AssetIconSpec.Letter("M"), accounts = listOf(pulsar))
    private val ethereum = ReceiveNetwork(name = "Ethereum", icon = AssetIconSpec.Letter("E"), accounts = listOf(pulsar))
    private val mon = ReceiveCoin(
        symbol = "MON",
        name = "Monad",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Letter("M"),
        networks = listOf(monad),
    )
    private val usdc = ReceiveCoin(
        symbol = "USDC",
        name = "USD Coin",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Letter("U"),
        networks = listOf(ethereum),
    )

    @Test
    fun theSearchTextStartsAt62DpAsInTheFrame() {
        compose.setContent {
            ClearAirTheme {
                ReceiveFlowSheet(visible = true, opening = 0, start = ReceiveAnswers(), assets = listOf(mon, usdc), onClose = {})
            }
        }
        compose.waitForIdle()

        // The placeholder is a child of the field, so the merged tree gives the field's box; the unmerged text gives the text itself.
        compose.onNodeWithText("Search assets", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo(62.dp)
    }
}
