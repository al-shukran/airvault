package app.lumio.ui.asset

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.price.ChartFrame
import app.lumio.data.price.PricePoint
import app.lumio.data.price.PriceSeries
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The chart's content description: its direction and its change over the window of the selected range, for each range. */
@RunWith(RobolectricTestRunner::class)
class TickChartDescriptionTest {

    @get:Rule
    val compose = createComposeRule()

    /** A series of [frame]'s points, spaced by its interval, that moves from [first] to [last]. */
    private fun seriesOf(frame: ChartFrame, first: Double, last: Double) = PriceSeries(
        List(frame.points) { index -> PricePoint(timeMs = index * frame.periodMs, usd = if (index == frame.points - 1) last else first) },
    )

    private fun assertDescribed(series: PriceSeries, description: String) {
        compose.setContent { ClearAirTheme { TickChart(series = series) } }
        compose.onNodeWithContentDescription(description).assertExists()
    }

    @Test
    fun fiveMinuteRangeSaysTheRiseOverFourHours() = assertDescribed(seriesOf(ChartFrame.M5, 1.0, 1.1), "Price up 10.0% over the last 4 hours")

    @Test
    fun fifteenMinuteRangeSaysTheFallOverTwelveHours() = assertDescribed(seriesOf(ChartFrame.M15, 2.0, 1.9), "Price down 5.0% over the last 12 hours")

    @Test
    fun oneHourRangeSaysUnchangedOver23Hours() = assertDescribed(seriesOf(ChartFrame.H1, 1.0, 1.0), "Price unchanged over the last 23 hours")

    @Test
    fun fourHourRangeSaysTheRiseOverEightDays() = assertDescribed(seriesOf(ChartFrame.H4, 1.0, 1.1), "Price up 10.0% over the last 8 days")

    @Test
    fun dayRangeSaysTheRiseOver47Days() = assertDescribed(seriesOf(ChartFrame.D1, 1.0, 1.1), "Price up 10.0% over the last 47 days")

    @Test
    fun aSeriesWithOnePointSaysThereIsNoData() = assertDescribed(PriceSeries(listOf(PricePoint(0L, 1.0))), "Price chart, no data")

    @Test
    fun aSeriesWithNoPointsSaysThereIsNoData() = assertDescribed(PriceSeries(emptyList()), "Price chart, no data")
}
