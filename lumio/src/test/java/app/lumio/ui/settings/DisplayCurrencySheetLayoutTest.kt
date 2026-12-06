package app.lumio.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.Fiat
import app.lumio.ui.kit.LocalFiat
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Currency sheet's title sits this many dp below the sheet's top, where the approved frame p2-41 sets it (353 against 328). */
private const val CURRENCY_TITLE_GAP_DP = 25f

/** The Currency sheet over the Display page, against the approved frame p2-41. measure-bands reads the sheet's ink; this pins where its title box sits. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class DisplayCurrencySheetLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theCurrencySheetTitleSitsTheFrameGapBelowTheSheetTop() {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    // The goldens are drawn with reduced motion, so the sheet fades in where it stands instead of sliding up.
                    CompositionLocalProvider(LocalReducedMotion provides true, LocalFiat provides Fiat.USD) {
                        DisplaySettingsPage(
                            settings = DisplaySettings(), notice = null, onShowTotal = {}, onShowAssets = {}, onCurrency = {}, onTheme = {}, onSmallBalance = {},
                            offline = null, onLock = {}, onBack = {},
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("Currency").performClick()
        compose.waitForIdle()

        val sheetTop = compose.onNodeWithTag("clearAirSheet").fetchSemanticsNode().positionInRoot.y
        // The page's own Currency row is still composed under the sheet, so the sheet's title is the lower of the two.
        val titleTop = compose.onAllNodesWithText("Currency").fetchSemanticsNodes().maxBy { it.positionInRoot.y }.positionInRoot.y
        val gapDp = with(compose.density) { (titleTop - sheetTop).toDp().value }
        assertTrue(abs(gapDp - CURRENCY_TITLE_GAP_DP) <= 0.01f, "sheet top $sheetTop, title top $titleTop, gap $gapDp dp")
    }
}
