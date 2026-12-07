package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.ChainDots
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The chain dots of one row with six chains, on the dark page: Ethereum, Base, Polygon, Bitcoin, Solana and Algorand. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChainDotsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun chainDotsDark() {
        val chains = chainDotsRow()
        compose.lumioSnapshot("chain_dots_dark", frame = CHAIN_DOTS_FRAME) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ChainDots(chains) }
        }
    }
}

/** The frame of a chain dots golden: 180 x 48 dp, so each golden is 315 x 84 px at the phone's density. */
internal val CHAIN_DOTS_FRAME = DpSize(180.dp, 48.dp)

/** The six chains of the row, in the order the row shows them, from the shipped registry. */
internal fun chainDotsRow(): List<AssetIconSpec> {
    val registry: Registry = RegistryLoader.load { path ->
        listOf("../shared/src/main/assets", "../shared/src/debug/assets")
            .map { File(it, path) }
            .firstOrNull(File::isFile)
            ?.readText()
    }
    return listOf(
        AssetIconSpec.Chain(registry.network(1L)),
        AssetIconSpec.Chain(registry.network(8453L)),
        AssetIconSpec.Chain(registry.network(137L)),
        AssetIconSpec.Bitcoin,
        AssetIconSpec.Solana,
        AssetIconSpec.Algorand,
    )
}
