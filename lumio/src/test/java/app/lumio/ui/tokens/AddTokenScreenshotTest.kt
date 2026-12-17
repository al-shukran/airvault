package app.lumio.ui.tokens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.tokens.Token
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.kit.ClearAirTestnetHatch
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import app.lumio.ui.screenshot.lumioSnapshot
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The shared registry, read the way the registry tests read it, so the chain's logo is the one the app ships. */
private val registry: Registry = RegistryLoader.load { path ->
    listOf("../shared/src/main/assets", "../shared/src/debug/assets").map { File(it, path) }.firstOrNull(File::isFile)?.readText()
}

/**
 * The golden of the Add Token screen in its fullest state: a lookup has found a token, the owner has one token of their own, and the chain's default
 * tokens are listed. The testnet band is drawn over the page, as the navigation draws it on the testnet side. It is recorded with `:lumio:recordRoborazziDebug` and checked with `:lumio:verifyRoborazziDebug`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddTokenScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun addToken() = compose.lumioSnapshot("add_token", frame = DpSize(360.dp, 740.dp)) {
        Column(modifier = Modifier.fillMaxSize()) {
            ClearAirTestnetHatch(text = "TESTNET · TEST FUNDS HAVE NO VALUE")
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AddTokenScreen(
                    chainName = "Ethereum",
                    chainIcon = chainIconOf(registry, 1L, "Ethereum"),
                    defaults = listOf(
                        Token(1L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6),
                        Token(1L, "0xdac17f958d2ee523a2206206994597c13d831ec7", "USDT", "Tether USD", 6),
                        Token(1L, "0x2260fac5e5542a773aa44fbcfedf7c193bc2c599", "WBTC", "Wrapped BTC", 8),
                    ),
                    custom = listOf(Token(1L, "0x6b175474e89094c44da98b954eedeac495271d0f", "DAI", "Dai Stablecoin", 18)),
                    address = "0x6982508145454ce325ddbe47a25d4ec3d2311933",
                    busy = false,
                    checking = false,
                    found = Token(1L, "0x6982508145454ce325ddbe47a25d4ec3d2311933", "PEPE", "Pepe", 18),
                    holding = TokenHolding("PulsarNova Holds", "1,200 PEPE"),
                    problem = null,
                    offline = null,
                    onAddress = { _, _ -> },
                    onLookUp = {},
                    onAdd = {},
                    onChangeNetwork = {},
                    onRemove = {},
                    onBack = {},
                    onLock = {},
                )
            }
        }
    }
}
