package app.lensly.ui.sign

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import app.airvault.core.model.ChainId
import app.lensly.app.ALGORAND_FAMILY
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.SOLANA_FAMILY
import app.lensly.ui.screenshot.sampleNativeReview
import app.lensly.ui.theme.LumenTheme
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The review the sign route shows for a Bitcoin, a Solana or an Algorand request, and for a send with its cancel, draws in the Lensly Clear
 * look at night (#3516). The route hands the review to [ReviewScreen] inside the Lumen theme, so the page colour tells which theme the screen
 * drew in: Lensly Clear ink (#151317) when the screen installs its own theme, Lumen night (#0A0C10) when it does not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-port-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewRoutesThemeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test fun bitcoin() = assertClearPage(BITCOIN_FAMILY, signsBoth = false)

    @Test fun solana() = assertClearPage(SOLANA_FAMILY, signsBoth = false)

    @Test fun algorand() = assertClearPage(ALGORAND_FAMILY, signsBoth = false)

    @Test fun bitcoinWithItsCancel() = assertClearPage(BITCOIN_FAMILY, signsBoth = true)

    @Test fun solanaWithItsCancel() = assertClearPage(SOLANA_FAMILY, signsBoth = true)

    @Test fun algorandWithItsCancel() = assertClearPage(ALGORAND_FAMILY, signsBoth = true)

    /** Shows the review of a request of [family] as the sign route does, and reads the page colour at the left edge, half way down. */
    private fun assertClearPage(family: ChainId, signsBoth: Boolean) {
        compose.setContent {
            LumenTheme {
                ReviewScreen(
                    review = sampleNativeReview.copy(chain = family),
                    signer = SAMPLE_SIGNER,
                    addressNotes = emptyMap(),
                    addressChain = family,
                    onApprove = {},
                    onReject = {},
                    signsBoth = signsBoth,
                )
            }
        }
        compose.waitForIdle()
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val page = pixels[1, pixels.height / 2]
        assertTrue(close(page, CLEAR_INK), "the review of ${family} draws its page in #${Integer.toHexString(page.toArgb())}, not the Lensly Clear ink colour")
    }

    private fun close(a: Color, b: Color): Boolean =
        abs(a.red - b.red) < TOLERANCE && abs(a.green - b.green) < TOLERANCE && abs(a.blue - b.blue) < TOLERANCE

    private companion object {
        /** The page colour of the dark Lensly Clear theme (ClearAirInkPalette.background); Lumen night draws #0A0C10. */
        val CLEAR_INK = Color(0xFF151317)
        const val TOLERANCE = 2f / 255f
    }
}
