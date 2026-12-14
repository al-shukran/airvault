package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.market.MarketApps
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChip
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionState
import app.lumio.market.positions.Positions
import app.lumio.ui.market.CategoryScreen
import app.lumio.ui.market.PositionDetailFooter
import app.lumio.ui.market.PositionDetailScreen
import app.lumio.ui.market.PositionOptionsSheet
import app.lumio.ui.settings.SettingsFrame
import java.io.File
import java.math.BigDecimal
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The goldens of positions on category pages, of a row's options and of Position Details, in the dark theme. Recorded with the record-goldens workflow. */
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class PositionScreenshotTest : PositionScreenshots("market", fontScale = 1f)

/** [PositionScreenshotTest] at 200% font. */
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class PositionFontTwoScreenshotTest : PositionScreenshots("market", fontScale = 2f)

/** [PositionScreenshotTest] in the light theme. */
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
class PositionLightScreenshotTest : PositionScreenshots("market_light", fontScale = 1f)

/** [PositionLightScreenshotTest] at 200% font. */
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
class PositionLightFontTwoScreenshotTest : PositionScreenshots("market_light", fontScale = 2f)

/** The screens of the approved position frames, each golden named after [prefix] and the font scale. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class PositionScreenshots(private val prefix: String, private val fontScale: Float) {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lend() = category("lend_positions", MarketCategory.LEND_AND_BORROW, ExplorePositions.HELD)

    @Test
    fun lendNone() = category("lend_positions_none", MarketCategory.LEND_AND_BORROW, ExplorePositions.NONE)

    @Test
    fun lendLoading() = category("lend_positions_loading", MarketCategory.LEND_AND_BORROW, ExplorePositions.LOADING)

    @Test
    fun lendFailed() = category("lend_positions_failed", MarketCategory.LEND_AND_BORROW, ExplorePositions.FAILED)

    @Test
    fun lendHidden() = category("lend_positions_hidden", MarketCategory.LEND_AND_BORROW, ExplorePositions.HELD, hidden = true)

    @Test
    fun lendEarlier() = category("lend_positions_earlier", MarketCategory.LEND_AND_BORROW, ExplorePositions.EARLIER)

    @Test
    fun stake() = category("stake_positions", MarketCategory.STAKE, ExplorePositions.HELD)

    @Test
    fun stakeNone() = category("stake_positions_none", MarketCategory.STAKE, ExplorePositions.NONE)

    @Test
    fun stakeLoading() = category("stake_positions_loading", MarketCategory.STAKE, ExplorePositions.LOADING)

    @Test
    fun stakeFailed() = category("stake_positions_failed", MarketCategory.STAKE, ExplorePositions.FAILED)

    @Test
    fun perps() = category("perps_positions", MarketCategory.TRADE_PERPS, ExplorePositions.HELD)

    @Test
    fun perpsNone() = category("perps_positions_none", MarketCategory.TRADE_PERPS, ExplorePositions.NONE)

    @Test
    fun perpsLoading() = category("perps_positions_loading", MarketCategory.TRADE_PERPS, ExplorePositions.LOADING)

    @Test
    fun perpsFailed() = category("perps_positions_failed", MarketCategory.TRADE_PERPS, ExplorePositions.FAILED)

    @Test
    fun options() = both("position_options") {
        SettingsFrame(
            title = MarketCategory.LEND_AND_BORROW.label,
            offline = null,
            onBack = {},
            onLock = {},
            backLabel = "Explore",
            sheet = { PositionOptionsSheet(app = app("Aave"), onClose = {}, onOpen = {}, onDetails = {}) },
        ) { Category(MarketCategory.LEND_AND_BORROW, ExplorePositions.HELD) }
    }

    @Test
    fun aave() = detail("position_aave", "Aave", aaveLoan)

    @Test
    fun aaveEarlier() = detail("position_aave_earlier", "Aave", aaveLoan.copy(readAgainFailed = true))

    @Test
    fun compound() = detail("position_compound", "Compound", has(supplied("USDC", "2500", 2500.0)))

    @Test
    fun kamino() = detail(
        "position_kamino",
        "Kamino",
        has(supplied("SOL", "10", 1842.0), borrowed("500", 500.0), Position.LoanToValue(DEMO, "Main Market", BigDecimal("27"))),
    )

    @Test
    fun lido() = detail("position_lido", "Lido", has(Position.Staked(DEMO, "stETH", BigDecimal("4"), 17142.80)))

    @Test
    fun hyperliquid() = detail(
        "position_hyperliquid",
        "Hyperliquid",
        has(Position.Perp(DEMO, "ETH", true, BigDecimal("2"), 214.30, 8571.40, 3410.0), Position.Perp(DEMO, "SOL", false, BigDecimal("10"), -36.80, 1842.0, 231.50)),
    )

    private fun app(name: String) = MarketApps.listed(debug = true).first { it.name == name }

    private fun category(name: String, category: MarketCategory, positions: Positions, hidden: Boolean = false) = both(name) {
        SettingsFrame(title = category.label, offline = null, onBack = {}, onLock = {}, backLabel = "Explore") {
            Category(category, positions, hidden)
        }
    }

    @Composable
    private fun Category(category: MarketCategory, positions: Positions, hidden: Boolean = false) = CategoryScreen(
        apps = MarketApps.listed(debug = true),
        category = category,
        initialChip = MarketChip.ALL,
        registry = registry,
        readerApps = ExplorePositions.READERS,
        positions = positions,
        hidden = hidden,
        nowMs = NOW,
        zone = ZoneId.of("UTC"),
    )

    private fun detail(name: String, appName: String, state: PositionState) = both(name) {
        val shown = app(appName)
        SettingsFrame(title = shown.name, offline = null, onBack = {}, onLock = {}, footer = { PositionDetailFooter(shown, onOpen = {}) }) {
            PositionDetailScreen(shown, state, hidden = false, offline = false, reading = false, nowMs = NOW, onRetry = {}, zone = ZoneId.of("UTC"))
        }
    }

    /** Captures [content] as the golden of [name]; a golden at 200% font ends in `_font_2`. */
    private fun both(name: String, content: @Composable () -> Unit) {
        val large = fontScale > 1f
        compose.lumioSnapshot(
            "${prefix}_$name" + if (large) "_font_2" else "",
            frame = if (large) FRAME_TWO else FRAME,
            fontScale = fontScale,
            content = content,
        )
    }

    private fun has(vararg positions: Position) = PositionState.Has(positions.toList(), AT)

    private fun supplied(symbol: String, amount: String, usd: Double) = Position.Supplied(DEMO, symbol, BigDecimal(amount), usd)

    private fun borrowed(amount: String, usd: Double) = Position.Borrowed(DEMO, "USDC", BigDecimal(amount), usd)

    /** The shared registry, read the way the registry tests read it, so the chain marks show the logos the app ships. */
    private val registry: Registry = RegistryLoader.load { path ->
        listOf("../shared/src/main/assets", "../shared/src/debug/assets")
            .map { File(it, path) }
            .firstOrNull(File::isFile)
            ?.readText()
    }

    private val aaveLoan
        get() = has(supplied("WETH", "3", 12857.10), borrowed("4000", 4000.0), Position.HealthFactor(DEMO, "V3 Core", BigDecimal("2.678")))

    private companion object {
        val DEMO = PositionAccount("Demo 0", "0x1")

        /** 13:42 UTC, and two minutes later. */
        const val AT = 49_320_000L
        const val NOW = AT + 120_000L

        val FRAME = DpSize(360.dp, 780.dp)
        val FRAME_TWO = DpSize(360.dp, 640.dp)
    }
}
