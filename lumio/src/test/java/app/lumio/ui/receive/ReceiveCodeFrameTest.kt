package app.lumio.ui.receive

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The code step of the Receive sheet follows its approved frame (p1-18): its Copy Address label is set in the button style, not the row title's. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveCodeFrameTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theCopyAddressLabelIsSetInTheButtonStyle() {
        val address = "0x102030405060708090112131415161718191122b"
        val pulsar = ReceiveAccount(name = "PulsarNova", label = "Trading", group = "DeFi", address = address, index = 5)
        val monad = ReceiveNetwork(name = "Monad Testnet", icon = AssetIconSpec.Letter("M"), accounts = listOf(pulsar))
        val mon = ReceiveCoin(symbol = "MON", name = "Monad", subtitle = "", held = true, icon = AssetIconSpec.Letter("M"), networks = listOf(monad))
        compose.setContent {
            ClearAirTheme {
                ReceiveFlowSheet(visible = true, opening = 0, start = ReceiveAnswers(coin = mon, network = monad, account = pulsar), assets = emptyList(), onClose = {})
            }
        }

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Copy Address", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(ClearAirType.button.fontSize, layouts.single().layoutInput.style.fontSize)
    }
}
