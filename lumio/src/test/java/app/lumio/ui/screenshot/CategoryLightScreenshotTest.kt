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
import app.lumio.ui.market.CategoryScreen
import app.lumio.ui.market.MoreScreen
import app.lumio.ui.settings.SettingsFrame
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The goldens of the marketplace's category pages and More in the light theme, at 100% and 200% font. Recorded with the record-goldens workflow. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CategoryLightScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun swap() = category("market_light_swap", MarketCategory.SWAP, MarketChip.ALL)

    @Test
    fun swapAtFontTwo() = category("market_light_swap_font_2", MarketCategory.SWAP, MarketChip.ALL, fontScale = 2f)

    @Test
    fun perps() = category("market_light_perps", MarketCategory.TRADE_PERPS, MarketChip.ALL)

    @Test
    fun perpsAtFontTwo() = category("market_light_perps_font_2", MarketCategory.TRADE_PERPS, MarketChip.ALL, fontScale = 2f)

    @Test
    fun lend() = category("market_light_lend", MarketCategory.LEND_AND_BORROW, MarketChip.ALL)

    @Test
    fun lendAtFontTwo() = category("market_light_lend_font_2", MarketCategory.LEND_AND_BORROW, MarketChip.ALL, fontScale = 2f)

    @Test
    fun nftsSolana() = category("market_light_nfts_solana", MarketCategory.NFTS, MarketChip.SOLANA)

    @Test
    fun nftsSolanaAtFontTwo() = category("market_light_nfts_solana_font_2", MarketCategory.NFTS, MarketChip.SOLANA, fontScale = 2f)

    @Test
    fun restakingSolana() = category("market_light_restaking_solana", MarketCategory.RESTAKING, MarketChip.SOLANA)

    @Test
    fun restakingSolanaAtFontTwo() = category("market_light_restaking_solana_font_2", MarketCategory.RESTAKING, MarketChip.SOLANA, fontScale = 2f)

    /** Snapshot's white mark on its dark disc, beside Safe. */
    @Test
    fun voting() = category("market_light_voting", MarketCategory.MULTISIG_AND_VOTING, MarketChip.ALL)

    @Test
    fun more() = page("market_light_more", "More") { More() }

    @Test
    fun moreAtFontTwo() = page("market_light_more_font_2", "More", fontScale = 2f) { More() }

    @Composable
    private fun More() = MoreScreen(apps = MarketApps.listed(debug = true), initialChip = MarketChip.ALL, onCategory = { _, _ -> })

    private fun category(name: String, category: MarketCategory, chip: MarketChip, fontScale: Float = 1f) =
        page(name, category.label, fontScale) {
            CategoryScreen(apps = MarketApps.listed(debug = true), category = category, initialChip = chip, registry = registry)
        }

    private fun page(name: String, title: String, fontScale: Float = 1f, body: @Composable () -> Unit) =
        compose.lumioSnapshot(name, frame = if (fontScale == 1f) FRAME else FRAME_TWO, fontScale = fontScale) {
            SettingsFrame(title = title, offline = null, onBack = {}, onLock = {}, backLabel = "Explore", content = body)
        }

    /** The shared registry, read the way the registry tests read it, so the chain marks show the logos the app ships. */
    private val registry: Registry = RegistryLoader.load { path ->
        listOf("../shared/src/main/assets", "../shared/src/debug/assets")
            .map { File(it, path) }
            .firstOrNull(File::isFile)
            ?.readText()
    }

    private companion object {
        val FRAME = DpSize(360.dp, 780.dp)
        val FRAME_TWO = DpSize(360.dp, 640.dp)
    }
}
