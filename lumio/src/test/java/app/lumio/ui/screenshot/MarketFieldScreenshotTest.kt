package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.market.MarketApps
import app.lumio.network.NetworkMode
import app.lumio.ui.kit.LumioTab
import app.lumio.ui.market.ExploreMarketScreen
import app.lumio.ui.shell.LumioRootScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The goldens of the address field and what shows under it, in the dark theme, at 100% and 200% font. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarketFieldScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun webAddress() = compose.lumioSnapshot("market_field_web", frame = FIELD_FRAME) { FieldPage(WEB) }

    @Test
    fun webAddressAtFontTwo() = compose.lumioSnapshot("market_field_web_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(WEB) }

    @Test
    fun appName() = compose.lumioSnapshot("market_field_app", frame = FIELD_FRAME) { FieldPage(APP) }

    @Test
    fun appNameAtFontTwo() = compose.lumioSnapshot("market_field_app_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(APP) }

    @Test
    fun noMatch() = compose.lumioSnapshot("market_field_none", frame = FIELD_FRAME) { FieldPage(NONE) }

    @Test
    fun noMatchAtFontTwo() = compose.lumioSnapshot("market_field_none_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(NONE) }

    @Test
    fun httpAddress() = compose.lumioSnapshot("market_field_insecure", frame = FIELD_FRAME) { FieldPage(INSECURE) }

    @Test
    fun httpAddressAtFontTwo() = compose.lumioSnapshot("market_field_insecure_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(INSECURE) }

    @Test
    fun longAddress() = compose.lumioSnapshot("market_field_long", frame = FIELD_FRAME) { FieldPage(LONG) }

    @Test
    fun longAddressAtFontTwo() = compose.lumioSnapshot("market_field_long_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(LONG) }
}

/** The same pages in the light theme. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarketFieldLightScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun webAddressLight() = compose.lumioSnapshot("market_field_web_light", frame = FIELD_FRAME) { FieldPage(WEB) }

    @Test
    fun webAddressAtFontTwoLight() = compose.lumioSnapshot("market_field_web_light_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(WEB) }

    @Test
    fun appNameLight() = compose.lumioSnapshot("market_field_app_light", frame = FIELD_FRAME) { FieldPage(APP) }

    @Test
    fun appNameAtFontTwoLight() = compose.lumioSnapshot("market_field_app_light_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(APP) }

    @Test
    fun noMatchLight() = compose.lumioSnapshot("market_field_none_light", frame = FIELD_FRAME) { FieldPage(NONE) }

    @Test
    fun noMatchAtFontTwoLight() = compose.lumioSnapshot("market_field_none_light_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(NONE) }

    @Test
    fun httpAddressLight() = compose.lumioSnapshot("market_field_insecure_light", frame = FIELD_FRAME) { FieldPage(INSECURE) }

    @Test
    fun httpAddressAtFontTwoLight() = compose.lumioSnapshot("market_field_insecure_light_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(INSECURE) }

    @Test
    fun longAddressLight() = compose.lumioSnapshot("market_field_long_light", frame = FIELD_FRAME) { FieldPage(LONG) }

    @Test
    fun longAddressAtFontTwoLight() = compose.lumioSnapshot("market_field_long_light_font_2", frame = FIELD_FRAME_TWO, fontScale = 2f) { FieldPage(LONG) }
}

/** The Explore tab in its shell, as the mock draws it: the root top bar with the title, the tab bar under the content. */
@Composable
private fun FieldPage(typed: String) {
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
            Shell {
                ExploreMarketScreen(
                    apps = MarketApps.listed(debug = true),
                    recent = emptyList(),
                    onClear = {},
                    onNetwork = {},
                    onArticle = {},
                    onCategory = { _, _ -> },
                    onMore = {},
                    initialText = typed,
                    readerApps = ExplorePositions.READERS,
                )
            }
        }
        Spacer(Modifier.height(GESTURE_AREA))
    }
}

@Composable
private fun Shell(content: @Composable ColumnScope.() -> Unit) = LumioRootScreen(
    tab = LumioTab.EXPLORE,
    mode = NetworkMode.MAINNET,
    onMode = {},
    panelWallets = emptyList(),
    activeWalletId = null,
    onWallet = {},
    testNetworks = 0,
    networkSentence = "",
    offline = null,
    onTab = {},
    onScan = {},
    onTestNetworks = {},
    onPair = {},
    onLock = {},
    search = { _ -> },
    content = content,
)

/** The mock's gesture area under the tab bar, which a phone's navigation inset gives it. */
private val GESTURE_AREA = 24.dp
private val FIELD_FRAME = DpSize(360.dp, 780.dp)
private val FIELD_FRAME_TWO = DpSize(360.dp, 640.dp)

/** The text of each approved frame. */
private const val WEB = "beefy.finance"
private const val APP = "uni"
private const val NONE = "moonswap"
private const val INSECURE = "http://beefy.finance"
private const val LONG = "app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance"
