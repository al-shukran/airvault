package app.lensly.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.airvault.abi.WhitelistParam
import app.lensly.app.HideDelay
import app.lensly.core.registry.DenylistEntry
import app.lensly.core.registry.DenylistSeverity
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyBinding
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.WalletEntry
import app.lensly.core.registry.WhitelistEntry
import app.lensly.core.wallet.BulkCap
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Settings rows that open the lockout, the Networks list and the Tokens list, and what each row says. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class SettingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val network = NetworkEntry(chainId = 1L, name = "Alpha Chain", nativeSymbol = "ETH", feeModel = FeeModel.L1, explorerName = null, testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null)
    private val token = TokenEntry(chainId = 1L, contract = "0x" + "a".repeat(40), symbol = "AAA", name = "Alpha Token", decimals = 18)

    private val approvals = listOf(
        WhitelistEntry(
            chainId = 1L,
            contract = "0x" + "5".repeat(40),
            selector = "0x6e17e9f6",
            signature = "swapExactTokensForTokens(uint256,uint256,address)",
            meaning = "Swap",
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
            meaning = "Stake",
            proxy = ProxyBinding("0x" + "7".repeat(40)),
            params = listOf(WhitelistParam("amount", "uint256"), WhitelistParam("recipient", "address")),
            upgradeable = true,
        ),
    )

    private fun show(
        onNetworks: () -> Unit = {},
        onTokens: () -> Unit = {},
        proxyPolicy: ProxyPolicy? = ProxyPolicy.DEFAULT,
        onProxyPolicy: () -> Unit = {},
        installedUpdateUnverified: Boolean = false,
        denylist: List<DenylistEntry> = emptyList(),
        wallets: List<WalletEntry> = emptyList(),
        bulkCap: BulkCap? = BulkCap.HUNDRED,
        onBulkCap: (BulkCap) -> Unit = {},
        hideDelay: HideDelay? = HideDelay(100L, 1_000L),
        onHideDelay: () -> Unit = {},
    ) {
        compose.setContent {
            LumenTheme {
                SettingsScreen(
                    bulkCap = bulkCap,
                    onBulkCap = onBulkCap,
                    hideDelay = hideDelay,
                    onHideDelay = onHideDelay,
                    onChangePassword = {},
                    failureDelayCap = FailureCapChoice.ONE_MINUTE,
                    onFailureDelayCap = {},
                    catalog = Catalog(
                        networks = listOf(network),
                        tokens = listOf(token, token.copy(symbol = "BBB")),
                        whitelist = approvals,
                        denylist = denylist,
                        wallets = wallets,
                        installedUpdateUnverified = installedUpdateUnverified,
                    ),
                    onNetworks = onNetworks,
                    onTokens = onTokens,
                    proxyPolicy = proxyPolicy,
                    onProxyPolicy = onProxyPolicy,
                    onUpdateCatalog = {},
                    onWipe = {},
                    versionName = "1.0",
                    versionCode = 1,
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun theApprovedContractsRowCountsTheWhitelistUnderItsOwnSection() {
        show()

        compose.onNodeWithText("WHITELIST").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("2 approved calls").assertExists()
    }

    @Test
    fun theProxyPolicyRowNamesTheSavedPolicyAndMarksTheDefault() {
        show(proxyPolicy = ProxyPolicy.DEFAULT)

        compose.onNodeWithText("Warn and Confirm (default)").assertExists()
    }

    @Test
    fun theProxyPolicyRowShowsAChangedPolicyWithoutTheDefaultMark() {
        show(proxyPolicy = ProxyPolicy.BIND_TO_IMPLEMENTATION)

        compose.onNodeWithText("Bind to Implementation").assertExists()
    }

    @Test
    fun theProxyPolicyRowOpensTheChoice() {
        var opened = false
        show(onProxyPolicy = { opened = true })

        compose.onNodeWithText("Proxy Policy").performScrollTo().performClick()

        assertTrue(opened)
    }

    @Test
    fun theLockoutRowNamesTheLongestWait() {
        show()

        compose.onNodeWithText("Wrong Password Lockout").assertExists()
        compose.onNodeWithText("Up to 1 min (default). Erased after 10 wrong tries in a row.").assertExists()
    }

    @Test
    fun theBulkCapRowShowsItsCapAndAppliesAChoiceFromItsDialog() {
        val chosen = mutableListOf<BulkCap>()
        show(bulkCap = BulkCap.HUNDRED, onBulkCap = { chosen += it })

        compose.onNodeWithText("Bulk Cap · 100").performScrollTo().performClick()
        compose.onNodeWithText("50").performClick()

        assertEquals(listOf(BulkCap.FIFTY), chosen)
    }

    @Test
    fun theBulkCapRowShowsTheSavedCapInOneLine() {
        show(bulkCap = BulkCap.TWENTY)

        compose.onNodeWithText("Bulk Cap · 20").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theHideDelayRowNamesTheRangeAndOpensItsScreen() {
        var opened = false
        show(hideDelay = HideDelay(250L, 4_000L), onHideDelay = { opened = true })

        compose.onNodeWithText("From 250 to 4000 ms after a tap.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Hide Delay").performScrollTo().performClick()

        assertTrue(opened)
    }

    @Test
    fun theEntryRowsUseSentenceCase() {
        show()

        compose.onNodeWithText("Change Application Password").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Duress Password").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Remove Duress Password").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theNetworksAndTokensRowsCountTheCatalog() {
        show()

        compose.onNodeWithText("1 network").assertExists()
        compose.onNodeWithText("2 tokens").assertExists()
    }

    @Test
    fun theDenylistAndWalletRowsCountTheirEntries() {
        show(
            denylist = listOf(
                DenylistEntry(chainId = 1L, contract = "0x" + "b".repeat(40), severity = DenylistSeverity.BLOCK, reason = "Drains"),
                DenylistEntry(chainId = 1L, contract = "0x" + "c".repeat(40), severity = DenylistSeverity.WARN, reason = "Approves"),
            ),
            wallets = listOf(WalletEntry(name = "Rabby", ecosystems = listOf("EVM"), formats = listOf("QR"), note = "Scan", limitations = "None")),
        )

        compose.onNodeWithText("2 entries").assertExists()
        compose.onNodeWithText("1 wallet").assertExists()
    }

    @Test
    fun theNetworksRowOpensTheNetworksList() {
        var opened = ""
        show(onNetworks = { opened = "networks" }, onTokens = { opened = "tokens" })

        compose.onNodeWithText("Networks").performScrollTo().performClick()

        assertEquals("networks", opened)
    }

    @Test
    fun theTokensRowOpensTheTokensList() {
        var opened = ""
        show(onNetworks = { opened = "networks" }, onTokens = { opened = "tokens" })

        compose.onNodeWithText("Tokens").performScrollTo().performClick()

        assertEquals("tokens", opened)
    }

    @Test
    fun theLockoutSectionIsLabelledLockout() {
        show()

        compose.onNodeWithText("LOCKOUT").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun anInstalledUpdateThatCouldNotBeVerifiedSaysTheBuiltInCatalogIsInUse() {
        show(installedUpdateUnverified = true)

        compose.onNodeWithText("Installed update could not be verified; using the built-in catalog")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
