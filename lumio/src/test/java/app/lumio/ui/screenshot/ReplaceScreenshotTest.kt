package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.transactions.AlgorandPendingFrames
import app.lumio.transactions.BtcPendingFrames
import app.lumio.transactions.ReplaceFrames
import app.lumio.transactions.ReplaceView
import app.lumio.transactions.SolanaPendingFrames
import app.lumio.ui.send.ReplaceEditPage
import app.lumio.ui.send.ReplaceReviewPage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of Replace Send (#2764 T3), with the approved frames' sample data, at 411 dp and 100 % and at 360 dp and 130 %, in the dark theme and
 * the light one: the replacement as it starts (redit-eth) and its review (rreview-eth), and the same of a Bitcoin send (redit-btc, rreview-btc, #2764 T4)
 * and of a Solana send (redit-sol, rreview-sol, #2764 T5) and of an Algorand send (redit-algo, rreview-algo, #2764 T6), whose fee has no Change.
 * Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReplaceScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** The frames' 360 dp phone, at 130 % font. */
    private val small = DpSize(360.dp, 800.dp)

    @Composable
    private fun Edit(view: ReplaceView = ReplaceFrames.reditEth(), feeSheet: Boolean = true) = ReplaceEditPage(
        view = view,
        onChangeRecipient = {},
        onChangeAmount = {},
        onChangeFee = if (feeSheet) ({}) else null,
        onReview = {},
        canReview = true,
        onExplorer = {},
        backLabel = "",
        offline = null,
        onBack = {},
        onLock = {},
    )

    @Composable
    private fun Review(view: ReplaceView = ReplaceFrames.rreviewEth(), heading: String = "Replace Your Send with 4.85 ETH to Lena Park?") = ReplaceReviewPage(
        view = view,
        heading = AnnotatedString(heading),
        warnings = emptyList(),
        confirms = emptyList(),
        canShow = true,
        onShow = {},
        onExplorer = {},
        backLabel = "",
        offline = null,
        onBack = {},
        onLock = {},
    )

    @Test
    fun reditEth() = compose.lumioSnapshot("redit_eth") { Edit() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun reditEthLight() = compose.lumioSnapshot("redit_eth_light") { Edit() }

    @Test
    fun reditEthLargeFont() = compose.lumioSnapshot("redit_eth_font_1_3", frame = small, fontScale = 1.3f) { Edit() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun reditEthLargeFontLight() = compose.lumioSnapshot("redit_eth_font_1_3_light", frame = small, fontScale = 1.3f) { Edit() }

    @Test
    fun rreviewEth() = compose.lumioSnapshot("rreview_eth") { Review() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rreviewEthLight() = compose.lumioSnapshot("rreview_eth_light") { Review() }

    @Test
    fun rreviewEthLargeFont() = compose.lumioSnapshot("rreview_eth_font_1_3", frame = small, fontScale = 1.3f) { Review() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rreviewEthLargeFontLight() = compose.lumioSnapshot("rreview_eth_font_1_3_light", frame = small, fontScale = 1.3f) { Review() }

    @Test
    fun reditBtc() = compose.lumioSnapshot("redit_btc") { Edit(BtcPendingFrames.reditBtc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun reditBtcLight() = compose.lumioSnapshot("redit_btc_light") { Edit(BtcPendingFrames.reditBtc()) }

    @Test
    fun reditBtcLargeFont() = compose.lumioSnapshot("redit_btc_font_1_3", frame = small, fontScale = 1.3f) { Edit(BtcPendingFrames.reditBtc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun reditBtcLargeFontLight() = compose.lumioSnapshot("redit_btc_font_1_3_light", frame = small, fontScale = 1.3f) { Edit(BtcPendingFrames.reditBtc()) }

    @Test
    fun rreviewBtc() = compose.lumioSnapshot("rreview_btc") { Review(BtcPendingFrames.rreviewBtc(), "Replace Your Send with 0.73 BTC to Lena Park?") }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rreviewBtcLight() = compose.lumioSnapshot("rreview_btc_light") { Review(BtcPendingFrames.rreviewBtc(), "Replace Your Send with 0.73 BTC to Lena Park?") }

    @Test
    fun rreviewBtcLargeFont() = compose.lumioSnapshot("rreview_btc_font_1_3", frame = small, fontScale = 1.3f) { Review(BtcPendingFrames.rreviewBtc(), "Replace Your Send with 0.73 BTC to Lena Park?") }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rreviewBtcLargeFontLight() = compose.lumioSnapshot("rreview_btc_font_1_3_light", frame = small, fontScale = 1.3f) { Review(BtcPendingFrames.rreviewBtc(), "Replace Your Send with 0.73 BTC to Lena Park?") }

    @Test
    fun reditSol() = compose.lumioSnapshot("redit_sol") { Edit(SolanaPendingFrames.reditSol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun reditSolLight() = compose.lumioSnapshot("redit_sol_light") { Edit(SolanaPendingFrames.reditSol()) }

    @Test
    fun reditSolLargeFont() = compose.lumioSnapshot("redit_sol_font_1_3", frame = small, fontScale = 1.3f) { Edit(SolanaPendingFrames.reditSol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun reditSolLargeFontLight() = compose.lumioSnapshot("redit_sol_font_1_3_light", frame = small, fontScale = 1.3f) { Edit(SolanaPendingFrames.reditSol()) }

    @Test
    fun rreviewSol() = compose.lumioSnapshot("rreview_sol") { Review(SolanaPendingFrames.rreviewSol(), "Replace Your Send with 2,400 SOL to Lena Park?") }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rreviewSolLight() = compose.lumioSnapshot("rreview_sol_light") { Review(SolanaPendingFrames.rreviewSol(), "Replace Your Send with 2,400 SOL to Lena Park?") }

    @Test
    fun rreviewSolLargeFont() = compose.lumioSnapshot("rreview_sol_font_1_3", frame = small, fontScale = 1.3f) { Review(SolanaPendingFrames.rreviewSol(), "Replace Your Send with 2,400 SOL to Lena Park?") }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rreviewSolLargeFontLight() = compose.lumioSnapshot("rreview_sol_font_1_3_light", frame = small, fontScale = 1.3f) { Review(SolanaPendingFrames.rreviewSol(), "Replace Your Send with 2,400 SOL to Lena Park?") }

    @Test
    fun reditAlgo() = compose.lumioSnapshot("redit_algo") { Edit(AlgorandPendingFrames.reditAlgo(), feeSheet = false) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun reditAlgoLight() = compose.lumioSnapshot("redit_algo_light") { Edit(AlgorandPendingFrames.reditAlgo(), feeSheet = false) }

    @Test
    fun reditAlgoLargeFont() = compose.lumioSnapshot("redit_algo_font_1_3", frame = small, fontScale = 1.3f) { Edit(AlgorandPendingFrames.reditAlgo(), feeSheet = false) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun reditAlgoLargeFontLight() = compose.lumioSnapshot("redit_algo_font_1_3_light", frame = small, fontScale = 1.3f) { Edit(AlgorandPendingFrames.reditAlgo(), feeSheet = false) }

    @Test
    fun rreviewAlgo() = compose.lumioSnapshot("rreview_algo") { Review(AlgorandPendingFrames.rreviewAlgo(), "Replace Your Send with 18,000 ALGO to Lena Park?") }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rreviewAlgoLight() = compose.lumioSnapshot("rreview_algo_light") { Review(AlgorandPendingFrames.rreviewAlgo(), "Replace Your Send with 18,000 ALGO to Lena Park?") }

    @Test
    fun rreviewAlgoLargeFont() = compose.lumioSnapshot("rreview_algo_font_1_3", frame = small, fontScale = 1.3f) { Review(AlgorandPendingFrames.rreviewAlgo(), "Replace Your Send with 18,000 ALGO to Lena Park?") }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rreviewAlgoLargeFontLight() = compose.lumioSnapshot("rreview_algo_font_1_3_light", frame = small, fontScale = 1.3f) { Review(AlgorandPendingFrames.rreviewAlgo(), "Replace Your Send with 18,000 ALGO to Lena Park?") }
}
