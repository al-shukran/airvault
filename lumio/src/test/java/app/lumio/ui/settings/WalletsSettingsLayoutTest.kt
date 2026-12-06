package app.lumio.ui.settings

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.pair.PairedWallet
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The gap from the top of Pair Another Wallet to the top of the caption, in dp, as the approved frame p2-45 sets it (72 dp before the caption moved up 11 dp). */
private const val CAPTION_GAP_DP = 61f

/** The left edge of Pair Another Wallet, in dp: the frame sets its plus at 26 dp, so the action starts at 25 dp, 5 dp past the 20 dp gutter. */
private const val PAIR_ACTION_LEFT_DP = 25f

/** The Wallets page's layout against the approved frame p2-45. measure-bands skips the caption (wider than 300 dp), so its position is pinned here. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class WalletsSettingsLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var density: Density

    private fun showWallets() {
        compose.setContent {
            density = LocalDensity.current
            LumenTheme {
                ClearAirTheme {
                    WalletsSettings(
                        wallets = listOf(PairedWallet(id = "wallet-Demo", name = "Air 1", fingerprint = 0x1a2b3c4dL, createdAtMs = 0L, bitcoin = emptyList())),
                        activeId = "wallet-Demo",
                        onOpen = {},
                        onPair = {},
                    )
                }
            }
        }
    }

    @Test
    fun theCaptionSitsTheFrameGapBelowPairAnotherWallet() {
        showWallets()
        val pair = compose.onNodeWithTag(PAIR_WALLET_TAG).fetchSemanticsNode().positionInRoot
        val caption = compose.onNodeWithText("Wallet and account names come from Lensly", substring = true).fetchSemanticsNode().positionInRoot
        val gapDp = with(density) { (caption.y - pair.y).toDp().value }
        assertEquals(CAPTION_GAP_DP, gapDp, "caption top minus Pair Another Wallet top, in dp")
    }

    @Test
    fun thePairActionStartsWhereTheFrameSetsIt() {
        showWallets()
        val pair = compose.onNodeWithTag(PAIR_WALLET_TAG).fetchSemanticsNode().positionInRoot
        val leftDp = with(density) { pair.x.toDp().value }
        assertEquals(PAIR_ACTION_LEFT_DP, leftDp, "left edge of Pair Another Wallet, in dp")
    }
}
