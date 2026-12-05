package app.lumio.ui.receive

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ROW_CHEVRON_TAG
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The asset step's rows against the approved frame (p2-23) at 1 px = 1 dp, which is what the mdpi qualifier gives: each row's chevron is centred on its
 * logo, and each row's divider is one pixel row 13 dp above its logo, as the frame has them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-port-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveRowFrameTest {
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

    private fun show() {
        compose.setContent {
            ClearAirTheme {
                ReceiveFlowSheet(visible = true, opening = 0, start = ReceiveAnswers(), assets = listOf(mon, usdc), onClose = {})
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun eachChevronIsCentredOnItsRowsLogo() {
        show()

        val chevrons = compose.onAllNodes(hasTestTag(ROW_CHEVRON_TAG), useUnmergedTree = true).fetchSemanticsNodes()
        val logos = compose.onAllNodes(hasTestTag(RECEIVE_LOGO_TAG), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, chevrons.size)
        assertEquals(2, logos.size)
        chevrons.indices.forEach { row ->
            val chevron = chevrons[row].boundsInRoot.center.y
            val logo = logos[row].boundsInRoot.center.y
            assertTrue(abs(chevron - logo) <= 0.5f, "row $row: the chevron is centred at $chevron, its logo at $logo (frame: the same)")
        }
    }

    @Test
    fun theDividerIsOnePixelRowThirteenDpAboveTheSecondRowsLogo() {
        show()

        val logo = compose.onAllNodes(hasTestTag(RECEIVE_LOGO_TAG), useUnmergedTree = true).fetchSemanticsNodes()[1].boundsInRoot
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        // The frame has the rule 349 and the logo's disc at 362, so 13 px above the disc's top. Column 300 is inside the rule's span and clear of text.
        val expected = (logo.top - 13f).roundToInt()
        val inkRows = (expected - 4..expected + 4).filter { y -> differs(bitmap.getPixel(300, y), bitmap.getPixel(5, y)) }
        assertEquals(listOf(expected), inkRows, "the rule's pixel rows, against the sheet's background at the same height")
    }

    /** Whether two ARGB pixels differ by more than a step in any channel. */
    private fun differs(a: Int, b: Int): Boolean = (0..16 step 8).any { shift ->
        abs(((a shr shift) and 0xFF) - ((b shr shift) and 0xFF)) > 6
    }
}
