package app.lumio.ui.receive

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEditable
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

/** The asset step's search field is named by its placeholder (WCAG 4.1.2, #4264). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-port-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveSearchFieldNameTest {

    @get:Rule
    val compose = createComposeRule()

    private val pulsar = ReceiveAccount(name = "PulsarNova", label = "Trading", group = "DeFi", address = "0x1020304050607080901122b", index = 5)
    private val monad = ReceiveNetwork(name = "Monad Testnet", icon = AssetIconSpec.Letter("M"), accounts = listOf(pulsar))
    private val ethereum = ReceiveNetwork(name = "Ethereum", icon = AssetIconSpec.Letter("E"), accounts = listOf(pulsar))
    private val mon = ReceiveCoin(symbol = "MON", name = "Monad", subtitle = "", held = true, icon = AssetIconSpec.Letter("M"), networks = listOf(monad))
    private val usdc = ReceiveCoin(symbol = "USDC", name = "USD Coin", subtitle = "", held = true, icon = AssetIconSpec.Letter("U"), networks = listOf(ethereum))

    @Test
    fun theAssetSearchIsNamedByItsPlaceholder() {
        compose.setContent {
            ClearAirTheme {
                ReceiveFlowSheet(visible = true, opening = 0, start = ReceiveAnswers(), assets = listOf(mon, usdc), onClose = {})
            }
        }
        compose.waitForIdle()
        compose.onNode(isEditable()).assert(hasContentDescription("Search assets"))
    }
}
