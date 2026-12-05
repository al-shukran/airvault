package app.lumio.ui.screenshot

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.portfolio.PortfolioFilter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The light-theme goldens of the consolidated views: the Portfolio balances, the activity and an address sheet. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConsolidatedViewsLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun portfolioBalancesLight() = compose.portfolioFrame("portfolio_balances_light") { PortfolioSample(PortfolioFilter()) }

    @Test
    fun activityListLight() = compose.pageFrame("activity_list_light", "Activity") { ActivitySample() }

    @Test
    fun addressKnownLight() = compose.lumioSnapshot("address_known_light", frame = DpSize(360.dp, 740.dp)) { AddressSheetSample(known = true) }
}
