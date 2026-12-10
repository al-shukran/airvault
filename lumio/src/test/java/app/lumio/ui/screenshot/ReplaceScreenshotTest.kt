package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.transactions.ReplaceFrames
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
 * the light one: the replacement as it starts (redit-eth) and its review (rreview-eth). Recorded with `record-goldens.yml`.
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
    private fun Edit() = ReplaceEditPage(
        view = ReplaceFrames.reditEth(),
        onChangeRecipient = {},
        onChangeAmount = {},
        onChangeFee = {},
        onReview = {},
        canReview = true,
        onExplorer = {},
        backLabel = "",
        offline = null,
        onBack = {},
        onLock = {},
    )

    @Composable
    private fun Review() = ReplaceReviewPage(
        view = ReplaceFrames.rreviewEth(),
        heading = AnnotatedString("Replace Your Send with 4.85 ETH to Lena Park?"),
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
}
