package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.receive.ReceiveFlowSheet
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the Receive sheet: the code of one address (the last step), the asset step of a global Receive, and its network and account steps,
 * reached by picking USD Coin and then Base. Each is a dark golden, and a light one with `_light` in its name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun receiveCode() = compose.receiveFrame("receive_code") { ReceiveSheetScene(start = monStart()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveCodeLight() = compose.receiveFrame("receive_code_light") { ReceiveSheetScene(start = monStart()) }

    @Test
    fun receiveChooseAsset() = compose.receiveFrame("receive_choose_asset") { ReceiveSheetScene(assets = assets()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveChooseAssetLight() = compose.receiveFrame("receive_choose_asset_light") { ReceiveSheetScene(assets = assets()) }

    @Test
    fun receiveChooseNetwork() = compose.receiveFrame(
        "receive_choose_network",
        beforeCapture = { pick("USD Coin") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveChooseNetworkLight() = compose.receiveFrame(
        "receive_choose_network_light",
        beforeCapture = { pick("USD Coin") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    fun receiveChooseAccount() = compose.receiveFrame(
        "receive_choose_account",
        beforeCapture = { pick("USD Coin", "Base") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveChooseAccountLight() = compose.receiveFrame(
        "receive_choose_account_light",
        beforeCapture = { pick("USD Coin", "Base") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    fun receiveChooseAccountFont13() = compose.receiveFrame(
        "receive_choose_account_font_1_3",
        fontScale = 1.3f,
        beforeCapture = { pick("USD Coin", "Base") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveChooseAccountFont13Light() = compose.receiveFrame(
        "receive_choose_account_font_1_3_light",
        fontScale = 1.3f,
        beforeCapture = { pick("USD Coin", "Base") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    fun receiveChooseAccountFont20() = compose.receiveFrame(
        "receive_choose_account_font_2_0",
        fontScale = 2f,
        beforeCapture = { pick("USD Coin", "Base") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveChooseAccountFont20Light() = compose.receiveFrame(
        "receive_choose_account_font_2_0_light",
        fontScale = 2f,
        beforeCapture = { pick("USD Coin", "Base") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    fun receiveChooseAccountLongestLabel() = compose.receiveFrame(
        "receive_choose_account_longest_1_0",
        beforeCapture = { pick("Algorand") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveChooseAccountLongestLabelLight() = compose.receiveFrame(
        "receive_choose_account_longest_1_0_light",
        beforeCapture = { pick("Algorand") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    fun receiveChooseAccountLongestLabelFont13() = compose.receiveFrame(
        "receive_choose_account_longest_1_3",
        fontScale = 1.3f,
        beforeCapture = { pick("Algorand") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveChooseAccountLongestLabelFont13Light() = compose.receiveFrame(
        "receive_choose_account_longest_1_3_light",
        fontScale = 1.3f,
        beforeCapture = { pick("Algorand") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    fun receiveChooseAccountLongestLabelFont20() = compose.receiveFrame(
        "receive_choose_account_longest_2_0",
        fontScale = 2f,
        beforeCapture = { pick("Algorand") },
    ) { ReceiveSheetScene(assets = assets()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun receiveChooseAccountLongestLabelFont20Light() = compose.receiveFrame(
        "receive_choose_account_longest_2_0_light",
        fontScale = 2f,
        beforeCapture = { pick("Algorand") },
    ) { ReceiveSheetScene(assets = assets()) }
}

/** A golden in the approved frame's 360 × 740 dp, as the Portfolio goldens are. */
private fun ComposeContentTestRule.receiveFrame(
    name: String,
    fontScale: Float = 1f,
    beforeCapture: ComposeContentTestRule.() -> Unit = {},
    content: @Composable () -> Unit,
) = lumioSnapshot(name = name, beforeCapture = beforeCapture, frame = DpSize(360.dp, 740.dp), fontScale = fontScale, content = content)

/**
 * Taps each row named in [rows], in order, as a person would: each tap is one step of the Receive. The clock runs during a tap, because the press
 * of a row times its tap with the clock.
 */
private fun ComposeContentTestRule.pick(vararg rows: String) {
    mainClock.autoAdvance = true
    rows.forEach { row ->
        onNodeWithText(row).performTouchInput { click() }
        waitForIdle()
    }
}

/** The Receive sheet open over the page, from [start], with the coins [assets] of a global Receive. */
@Composable
private fun ReceiveSheetScene(start: ReceiveAnswers = ReceiveAnswers(), assets: List<ReceiveCoin> = emptyList()) {
    ReceiveFlowSheet(visible = true, opening = 0, start = start, assets = assets, onClose = {})
}

/** The shared registry, read the way the registry tests read it, so the coins and networks show the logos the app ships. */
private val registry: Registry = RegistryLoader.load { path ->
    listOf("../shared/src/main/assets", "../shared/src/debug/assets").map { File(it, path) }.firstOrNull(File::isFile)?.readText()
}

private val pulsar = ReceiveAccount(name = "PulsarNova", label = "Trading", group = "DeFi", address = ADDRESS, index = 5)
private val felix = ReceiveAccount(name = "FelixStone", label = "Savings", group = "Core", address = FELIX, index = 0)
private val nothing = ReceiveAccount(name = "NothingLess", label = null, group = null, address = NOTHING, index = 1)

/** The Receive of MON into [pulsar] on Monad Testnet: the asset, the network and the account are known, as from an account page. */
private fun monStart(): ReceiveAnswers {
    val network = ReceiveNetwork(name = "Monad Testnet", icon = AssetIconSpec.Chain(registry.network(10143L)), accounts = listOf(pulsar))
    val mon = ReceiveCoin(
        symbol = "MON",
        name = "Monad",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Chain(registry.network(10143L)),
        networks = listOf(network),
    )
    return ReceiveAnswers(coin = mon, network = network, account = pulsar)
}

/** The coins of a global Receive, held ones first, as the asset step lists them. */
private fun assets(): List<ReceiveCoin> {
    val ethereum = AssetIconSpec.Chain(registry.network(1L))
    val ethereumNetworks = listOf(
        ReceiveNetwork("Ethereum Layer 1", ethereum, listOf(pulsar, felix, nothing), label = "Ethereum"),
        ReceiveNetwork("Base L2 on Ethereum", AssetIconSpec.Chain(registry.network(8453L)), listOf(pulsar, felix, nothing), "Only accounts that can hold USDC on Base are listed.", label = "Base"),
        ReceiveNetwork("Arbitrum L2 on Ethereum", AssetIconSpec.Chain(registry.network(42161L)), listOf(pulsar, felix, nothing), label = "Arbitrum"),
    )
    val usdc = AssetIconSpec.Token(registry.tokens().first { it.chainId == 1L && it.symbol == "USDC" }, registry.network(1L))
    val usdcNetworks = listOf(
        ReceiveNetwork("Ethereum Layer 1", ethereum, listOf(pulsar, felix, nothing), label = "Ethereum"),
        ReceiveNetwork("Base L2 on Ethereum", AssetIconSpec.Chain(registry.network(8453L)), listOf(pulsar, felix, nothing), "Only accounts that can hold USDC on Base are listed.", label = "Base"),
        ReceiveNetwork("Arbitrum L2 on Ethereum", AssetIconSpec.Chain(registry.network(42161L)), listOf(pulsar, felix, nothing), label = "Arbitrum"),
        ReceiveNetwork("Optimism L2 on Ethereum", AssetIconSpec.Chain(registry.network(10L)), listOf(pulsar, felix, nothing), label = "Optimism"),
        ReceiveNetwork("Solana SPL token", AssetIconSpec.Solana, listOf(pulsar), label = "Solana"),
        ReceiveNetwork("Algorand ASA 31566704", AssetIconSpec.Algorand, listOf(pulsar), label = "Algorand"),
    )
    val monad = ReceiveNetwork("Monad Testnet", AssetIconSpec.Chain(registry.network(10143L)), listOf(pulsar))
    return listOf(
        ReceiveCoin("ETH", "Ethereum", "ETH · on 3 networks you use", true, ethereum, ethereumNetworks),
        ReceiveCoin(
            symbol = "USDC",
            name = "USD Coin",
            subtitle = "USDC · on 6 networks",
            held = true,
            icon = usdc,
            networks = usdcNetworks,
            networkNote = "Bridged USDC, such as USDC.e, is a different asset and isn't listed here.",
        ),
        ReceiveCoin("BTC", "Bitcoin", "BTC · 2 accounts", true, AssetIconSpec.Bitcoin, listOf(ReceiveNetwork("Bitcoin Testnet4", AssetIconSpec.Bitcoin, listOf(pulsar)))),
        ReceiveCoin("SOL", "Solana", "SOL · 1 account", true, AssetIconSpec.Solana, listOf(ReceiveNetwork("Solana Devnet", AssetIconSpec.Solana, listOf(pulsar)))),
        ReceiveCoin("ALGO", "Algorand", "ALGO · 17 accounts", false, AssetIconSpec.Algorand, listOf(ReceiveNetwork("Algorand Testnet", AssetIconSpec.Algorand, listOf(pulsar, felix)))),
        ReceiveCoin("MON", "Monad", "MON · Ethereum App accounts", false, AssetIconSpec.Chain(registry.network(10143L)), listOf(monad)),
    )
}

private const val ADDRESS = "0x102030405060708090112131415161718191122b"
private const val FELIX = "0x102030405060708090112131415161718191122D"
private const val NOTHING = "0x102030405060708090112131415161718191127a"
