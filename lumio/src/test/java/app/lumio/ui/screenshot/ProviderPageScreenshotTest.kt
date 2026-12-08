package app.lumio.ui.screenshot

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.data.provider.ProviderInfos
import app.lumio.data.provider.Trait
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.settings.ProviderPage
import app.lumio.ui.settings.ProviderStatus
import app.lumio.ui.settings.providerTags
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the Provider page: a provider that works without a key and is anonymous, with the sample data of frame p2-39, and a provider that is
 * off for want of a key. Recorded with `:lumio:recordRoborazziDebug`, like [LumioScreenshotTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProviderPageScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val registry: Registry = RegistryLoader.load { path ->
        listOf("../shared/src/main/assets", "../shared/src/debug/assets")
            .map { File(it, path) }
            .firstOrNull(File::isFile)
            ?.readText()
    }

    @Test
    fun providerWorkingWithoutAKey() = compose.lumioSnapshot("provider_working", frame = FRAME) {
        ProviderPage(
            name = "Blockscout",
            status = ProviderStatus.Ready,
            enabled = true,
            onEnabled = {},
            info = ProviderInfos.of("blockscout"),
            tags = providerTags("blockscout", setOf(Trait.KEYLESS, Trait.KEY_OPTIONAL)),
            networks = FRAME_NETWORKS,
            networkIcons = listOf(1L, 8453L, 42161L, 10L).map { AssetIconSpec.Chain(registry.network(it)) },
            keyed = true,
            keyRequired = false,
            savedTail = null,
            offline = null,
            onSaveKey = {},
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun providerOffForWantOfAKey() = compose.lumioSnapshot("provider_needs_key", frame = FRAME) {
        ProviderPage(
            name = "Etherscan",
            status = ProviderStatus.NeedsKey,
            enabled = true,
            onEnabled = {},
            info = ProviderInfos.of("etherscan"),
            tags = providerTags("etherscan", setOf(Trait.KEY_REQUIRED)),
            networks = emptyList(),
            keyed = true,
            keyRequired = true,
            savedTail = null,
            offline = null,
            onSaveKey = {},
            onBack = {},
            onLock = {},
        )
    }

    private companion object {
        /** The approved frames' size. */
        val FRAME = DpSize(360.dp, 740.dp)

        /** Frame p2-39's fourteen networks: the four it names, then ten more. */
        val FRAME_NETWORKS = listOf(
            "Ethereum", "Base", "Arbitrum", "Optimism", "Polygon", "BNB Smart Chain", "Gnosis", "Celo", "Scroll", "Linea", "Mantle", "Zora",
            "Ethereum Classic", "Soneium",
        )
    }
}
