package app.lumio.ui.receive

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The initials of an account in its disc keep 12.5 dp at a large font scale (#1744). The letters are sized in the disc's own pixels, so 200% system text
 * does not grow them past the 12.5 dp the frame draws.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveMonogramFontScaleTest {
    @get:Rule
    val compose = createComposeRule()

    private val pulsar = ReceiveAccount(name = "PulsarNova", label = "Trading", group = "DeFi", address = "0x1020304050607080901122b", index = 5)
    private val felix = ReceiveAccount(name = "FelixStone", label = "Savings", group = "Core", address = "0x1020304050607080901122c", index = 0)
    private val base = ReceiveNetwork(name = "Base L2 on Ethereum", icon = AssetIconSpec.Letter("B"), accounts = listOf(pulsar, felix), label = "Base")
    private val usdc = ReceiveCoin(symbol = "USDC", name = "USD Coin", subtitle = "", held = true, icon = AssetIconSpec.Letter("U"), networks = listOf(base))

    @Test
    fun theInitialsStayAtTwelveAndAHalfDpAtFontScaleTwo() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY, fontScale = 2f)) {
                ClearAirTheme {
                    ReceiveFlowSheet(visible = true, opening = 0, start = ReceiveAnswers(coin = usdc, network = base), assets = emptyList(), onClose = {})
                }
            }
        }

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("PN", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        val size = with(layout.layoutInput.density) { layout.layoutInput.style.fontSize.toDp().value }
        assertTrue(abs(size - 12.5f) < 0.01f, "the initials are $size dp at font scale 2, not 12.5 dp")
    }

    private companion object {
        /** A 360 dp phone at 420 dpi, the density the Lumio frames are drawn at. */
        const val DENSITY = 2.625f
    }
}
