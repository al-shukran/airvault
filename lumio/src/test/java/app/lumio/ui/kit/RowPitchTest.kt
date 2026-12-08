package app.lumio.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenTheme
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.receive.ReceiveFlowSheet
import app.lumio.ui.settings.AboutSettingsPage
import app.lumio.ui.settings.SettingsFrame
import app.lumio.ui.settings.SettingsGroup
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A phone 360 dp wide and 1400 dp tall at 1.75 px a dp (280 dpi): the window is in the same pixels the test draws in. */
private const val AT_1_75 = "w360dp-h1400dp-280dpi"

/** The same phone at 2.75 px a dp (440 dpi). */
private const val AT_2_75 = "w360dp-h1400dp-440dpi"

/**
 * The rows of a Settings page, of a Settings group and of the Receive network step keep the frames' 62 dp pitch at a fractional density (#2816). A row is
 * 108.5 px at 1.75 px a dp and 170.5 px at 2.75, and a plain Column draws each row in whole pixels, so the rows drift from their design. Row N must start
 * within half a dp of N times 62 dp below the first row.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowPitchTest {
    @get:Rule
    val compose = createComposeRule()

    private val titles = List(6) { "Row $it" }
    private val account = ReceiveAccount(name = "Account", label = null, group = null, address = "0x1020304050607080901122b", index = 1)
    private val networks = List(6) { ReceiveNetwork(name = "Network $it on Layer", label = "Network $it", icon = AssetIconSpec.Letter("N"), accounts = listOf(account)) }
    private val coin = ReceiveCoin(symbol = "TST", name = "Test Coin", subtitle = "", held = true, icon = AssetIconSpec.Letter("T"), networks = networks)

    @Test
    @Config(qualifiers = AT_1_75)
    fun settingsGroupRowsKeepTheirPitchAtOnePointSevenFiveDensity() = assertPitch(1.75f, titles) {
        SettingsGroup(title = "Group") { titles.forEach { ClearAirRow(title = it, description = "Description") } }
    }

    @Test
    @Config(qualifiers = AT_2_75)
    fun settingsGroupRowsKeepTheirPitchAtTwoPointSevenFiveDensity() = assertPitch(2.75f, titles) {
        SettingsGroup(title = "Group") { titles.forEach { ClearAirRow(title = it, description = "Description") } }
    }

    @Test
    @Config(qualifiers = AT_1_75)
    fun settingsPageRowsKeepTheirPitchAtOnePointSevenFiveDensity() = assertPitch(1.75f, titles) {
        SettingsFrame(title = "Pitch", offline = null, onBack = {}, onLock = {}) { titles.forEach { ClearAirRow(title = it, description = "Description") } }
    }

    @Test
    @Config(qualifiers = AT_2_75)
    fun settingsPageRowsKeepTheirPitchAtTwoPointSevenFiveDensity() = assertPitch(2.75f, titles) {
        SettingsFrame(title = "Pitch", offline = null, onBack = {}, onLock = {}) { titles.forEach { ClearAirRow(title = it, description = "Description") } }
    }

    @Test
    @Config(qualifiers = AT_1_75)
    fun receiveNetworkRowsKeepTheirPitchAtOnePointSevenFiveDensity() = assertPitch(1.75f, networks.map { it.label }) {
        ReceiveFlowSheet(visible = true, opening = 0, start = ReceiveAnswers(coin = coin), assets = listOf(coin), onClose = {})
    }

    @Test
    @Config(qualifiers = AT_2_75)
    fun receiveNetworkRowsKeepTheirPitchAtTwoPointSevenFiveDensity() = assertPitch(2.75f, networks.map { it.label }) {
        ReceiveFlowSheet(visible = true, opening = 0, start = ReceiveAnswers(coin = coin), assets = listOf(coin), onClose = {})
    }

    @Test
    @Config(qualifiers = AT_1_75)
    fun aboutLicencesRowKeepsItsTitlePitchAtOnePointSevenFiveDensity() = assertAboutTitlePitch(1.75f)

    @Test
    @Config(qualifiers = AT_2_75)
    fun aboutLicencesRowKeepsItsTitlePitchAtTwoPointSevenFiveDensity() = assertAboutTitlePitch(2.75f)

    /**
     * The Air Gap title must sit 62 dp under the Licences title. The gap above Licences is a spacer of its own, not padding on the row, so the row keeps its
     * 62 dp design (#2816).
     */
    private fun assertAboutTitlePitch(density: Float) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density), LocalReducedMotion provides true) {
                LumenTheme {
                    ClearAirTheme {
                        AboutSettingsPage(version = "1.0", offline = null, onLicences = {}, onAirGap = {}, onBack = {}, onLock = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        val licences = compose.onNodeWithText("Licences", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        val airGap = compose.onNodeWithText("How the Air Gap Works", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        val dp = (airGap - licences) / density
        assertTrue(abs(dp - 62f) <= 0.5f, "the Air Gap title starts $dp dp under the Licences title, not 62 dp")
    }

    /** Shows [content] at [density], then asserts that the rows titled [rows] start within half a dp of N times 62 dp below the first row. */
    private fun assertPitch(density: Float, rows: List<String>, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density), LocalReducedMotion provides true) {
                LumenTheme {
                    ClearAirTheme(content = content)
                }
            }
        }
        compose.waitForIdle()
        val tops = rows.map { compose.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top }
        rows.indices.forEach { row ->
            val dp = (tops[row] - tops[0]) / density
            val designed = row * 62f
            assertTrue(abs(dp - designed) <= 0.5f, "row $row starts $dp dp below row 0, not $designed dp")
        }
    }
}
