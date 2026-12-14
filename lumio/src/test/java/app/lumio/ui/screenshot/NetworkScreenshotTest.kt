package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.data.provider.ProviderCatalog
import app.lumio.ui.explore.ChainRow
import app.lumio.ui.explore.NetworkScreen
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.settings.ProviderRow
import app.lumio.ui.settings.ProviderStatus
import app.lumio.ui.settings.SettingsFrame
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the Network page, as the Explore tab's Network row opens it: the page header, the chains group and the data providers group. Day and
 * night, at 100% and 200% font. Recorded with `:lumio:recordRoborazziDebug`, like [ExploreScreenshotTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun networkPage() = page("network_page")

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun networkPageLight() = page("network_page_light")

    @Test
    fun networkPageFont2() = page("network_page_font_2", frame = FRAME_200, fontScale = 2f)

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun networkPageFont2Light() = page("network_page_font_2_light", frame = FRAME_200, fontScale = 2f)

    private fun page(name: String, frame: DpSize = FRAME_100, fontScale: Float = 1f) =
        compose.lumioSnapshot(name, frame = frame, fontScale = fontScale) {
            SettingsFrame(title = "Network", offline = null, onBack = {}, onLock = {}, backLabel = "Explore") {
                NetworkScreen(
                    chains = listOf(
                        ChainRow("Ethereum", "Layer 1 · 4 of your accounts", AssetIconSpec.Chain(registry.network(1L))),
                        ChainRow("Base", "L2 on Ethereum · ID 8453", AssetIconSpec.Chain(registry.network(8453L))),
                        ChainRow("Solana", "Layer 1 · 1 of your accounts", AssetIconSpec.Solana),
                    ),
                    networks = 55,
                    providers = listOf(
                        ProviderRow("blockscout", true, true, null, ProviderStatus.Healthy(score = 120.0)),
                        ProviderRow("mempool", false, true, null, ProviderStatus.CoolingDown(inMs = 4_000)),
                    ),
                    providerCount = LISTED_PROVIDERS,
                    onChains = {},
                    onProviders = {},
                    onProvider = {},
                )
            }
        }

    /** The shared registry, read the way the registry tests read it, so the chain rows show the logos the app ships. */
    private val registry: Registry = RegistryLoader.load { path ->
        listOf("../shared/src/main/assets", "../shared/src/debug/assets")
            .map { File(it, path) }
            .firstOrNull(File::isFile)
            ?.readText()
    }

    private companion object {
        /** The approved Network frame at 100% font: 360 x 780 dp. */
        val FRAME_100 = DpSize(360.dp, 780.dp)

        /** The approved Network frame at 200% font: 360 x 640 dp. */
        val FRAME_200 = DpSize(360.dp, 640.dp)

        /** The providers the Data providers page lists, which the group's "All" action counts. */
        val LISTED_PROVIDERS = with(ProviderCatalog) { dataProviders().size + priceProviders().size + rpcProviders(allowLocalHttp = false).size }
    }
}
