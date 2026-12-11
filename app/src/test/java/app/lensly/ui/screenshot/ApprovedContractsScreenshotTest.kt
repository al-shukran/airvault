package app.lensly.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.airvault.abi.WhitelistParam
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyBinding
import app.lensly.core.registry.WhitelistEntry
import app.lensly.ui.settings.ApprovedContractsScreen
import app.lensly.ui.theme.LenslyClearTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val CLEAR_THEME: @Composable (@Composable () -> Unit) -> Unit = { LenslyClearTheme(content = it) }

/** Approved contracts: the empty state that names the signed update, and approved calls grouped by network, one of them a proxy. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ApprovedContractsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val ethereum = NetworkEntry(
        chainId = 1L,
        name = "Ethereum",
        nativeSymbol = "ETH",
        feeModel = FeeModel.L1,
        explorerName = "Etherscan",
        testnet = false,
        icon = "chain_ethereum",
        featured = false, kind = NetworkKind.LAYER_1, parentChainId = null,
    )

    private val approvals = listOf(
        WhitelistEntry(
            chainId = 1L,
            contract = "0x" + "5".repeat(40),
            selector = "0x6e17e9f6",
            signature = "swapExactTokensForTokens(uint256,uint256,address)",
            meaning = "Swap an exact amount of one token for another, along the route in the call.",
            params = listOf(
                WhitelistParam("amountIn", "uint256"),
                WhitelistParam("amountOutMin", "uint256"),
                WhitelistParam("to", "address"),
            ),
            upgradeable = false,
        ),
        WhitelistEntry(
            chainId = 1L,
            contract = "0x" + "6".repeat(40),
            selector = "0x7acb7757",
            signature = "stake(uint256,address)",
            meaning = "Stake an amount for a recipient in a proxy-fronted pool.",
            proxy = ProxyBinding(implementationAddress = "0x" + "7".repeat(40)),
            params = listOf(WhitelistParam("amount", "uint256"), WhitelistParam("recipient", "address")),
            upgradeable = true,
        ),
    )

    @Test
    fun empty() = compose.snapshot("approved_contracts_empty", theme = CLEAR_THEME) { EmptySnapshot() }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun emptyNight() = compose.snapshot("approved_contracts_empty_night", theme = CLEAR_THEME) { EmptySnapshot() }

    @Test
    fun populated() = compose.snapshot("approved_contracts_populated", theme = CLEAR_THEME) { PopulatedSnapshot() }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun populatedNight() = compose.snapshot("approved_contracts_populated_night", theme = CLEAR_THEME) { PopulatedSnapshot() }

    @Composable
    private fun EmptySnapshot() {
        ApprovedContractsScreen(entries = emptyList(), networks = emptyList(), onUpdateCatalog = {}, onBack = {})
    }

    @Composable
    private fun PopulatedSnapshot() {
        ApprovedContractsScreen(entries = approvals, networks = listOf(ethereum), onUpdateCatalog = {}, onBack = {})
    }
}
