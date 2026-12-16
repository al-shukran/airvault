package app.lumio.ui.send

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.transactions.EvmReplace
import app.lumio.transactions.ReplaceFrames
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The review of a replacement keeps Show to Lensly off while a confirm row is not ticked, whatever the route passes as `canShow`, as the send review
 * does (#3591).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReplaceReviewTickTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun showToLenslyWaitsForEveryConfirmEvenWhenTheRouteAllowsIt() {
        compose.setContent {
            ClearAirTheme {
                var ticked by remember { mutableStateOf(false) }
                ReplaceReviewPage(
                    view = ReplaceFrames.rreviewEth(),
                    heading = AnnotatedString("Replace Your Send with 4.85 ETH to Lena Park?"),
                    warnings = emptyList(),
                    confirms = listOf(SendConfirm("A warning that needs its tick.", TICK, "Tick the box to show this send.", ticked) { ticked = it }),
                    canShow = true,
                    onShow = {},
                    onExplorer = {},
                    backLabel = "",
                    offline = null,
                    onBack = {},
                    onLock = {},
                )
            }
        }
        compose.onNodeWithText(EvmReplace.SHOW).assertIsNotEnabled()

        compose.onNodeWithText(TICK).performScrollTo().performClick()
        compose.onNodeWithText(EvmReplace.SHOW).assertIsEnabled()
    }

    /** #3780: a replacement whose view carries base units shows them in a Base Units row under the amount. */
    @Test
    fun theBaseUnitsRowShowsWhenTheViewCarriesThem() {
        compose.setContent {
            ClearAirTheme {
                ReplaceReviewPage(
                    view = ReplaceFrames.rreviewEth().copy(baseUnits = "1500000 base units"),
                    heading = AnnotatedString("Replace Your Send with 1.5 TKN to Lena Park?"),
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
            }
        }
        compose.onNodeWithText(EvmReplace.BASE_UNITS).assertExists()
        compose.onNodeWithText("1500000 base units").assertExists()
    }

    @Test
    fun theTokenRowsShowOnTheReview() {
        compose.setContent {
            ClearAirTheme {
                ReplaceReviewPage(
                    view = ReplaceFrames.rreviewEth().copy(tokenRows = listOf(SummaryRow("Asset ID", "10458941"))),
                    heading = AnnotatedString("Replace Your Send"),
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
            }
        }
        compose.onNodeWithText("Asset ID").assertExists()
        compose.onNodeWithText("10458941").assertExists()
    }

    private companion object {
        const val TICK = "I checked this."
    }
}
