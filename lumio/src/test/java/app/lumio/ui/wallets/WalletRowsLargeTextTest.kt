package app.lumio.ui.wallets

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.airvault.core.model.AccountId
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.Clock
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.home.NativeAsset
import app.lumio.network.NetworkMode
import app.lumio.wallets.WalletAccount
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Wallet page at large text (owner ruling 2026-12-06, #1746 and #1780). A name never breaks inside a word, "Algorand 0" stays on one line, an island's
 * heading never wraps, and when one name would break, every row of that island moves its value under its name. Each test draws the page in a 360 dp by 3000 dp window at 2.625 density, tall enough that every island is composed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h3000dp-port-420dpi")
class WalletRowsLargeTextTest {

    @get:Rule
    val compose = createComposeRule()


    @Test
    fun anUnnamedAccountTitleDoesNotBreakInsideAWordAtDoubleText() {
        show(fontScale = 2f, accounts = listOf(evm(name = null, index = 0, balance = "13.5")))

        assertNoMidWordBreak(text("Account", substring = true))
    }

    @Test
    fun algorandZeroStaysOnOneLineAtOnePointThreeText() {
        val account = evm(name = "Algorand 0", index = 0, balance = "13.5")
        show(fontScale = 1.3f, accounts = listOf(account), topTokens = mapOf(account to "20.1K USDC"))

        assertEquals(1, text("Algorand", substring = true).textLayout().lineCount, "\"Algorand 0\" wraps at 130%")
    }

    @Test
    fun algorandZeroStaysOnOneLineAtDoubleText() {
        show(fontScale = 2f, accounts = listOf(evm(name = "Algorand 0", index = 0, balance = "13.5")))

        assertEquals(1, text("Algorand", substring = true).textLayout().lineCount, "\"Algorand 0\" wraps at 200%")
    }

    @Test
    fun aGroupWhoseNameWouldBreakMovesEveryValueUnderItsName() {
        show(fontScale = 2f, accounts = listOf(evm(name = "Long-Term Savings for the Family", index = 0, balance = "13.5"), evm(name = null, index = 1, balance = "14")))

        val name = text("Long-Term Savings for the Family", substring = true)
        val value = text("13,500", substring = true)
        assertTrue(value.positionInRoot.y >= name.positionInRoot.y + name.size.height, "the value sits beside the name, not under it")
        assertEquals(name.positionInRoot.x, value.positionInRoot.x, 1f, "the value is not start-aligned under the name")
    }

    @Test
    fun anIslandHeadingDoesNotWrapAtDoubleText() {
        show(fontScale = 2f, accounts = listOf(algorand(index = 0, balance = "14"), algorand(index = 1, balance = "15")))

        assertEquals(1, text("App ·", substring = true, ignoreCase = true).textLayout().lineCount, "the island heading wraps at 200%")
    }

    /** The one text node that reads [text] in the unmerged tree, since a row's title sits inside its clickable, merged node. */
    private fun text(text: String, substring: Boolean = false, ignoreCase: Boolean = false): SemanticsNode {
        val nodes = compose.onAllNodes(hasText(text, substring = substring, ignoreCase = ignoreCase), useUnmergedTree = true).fetchSemanticsNodes()
        if (nodes.isEmpty()) {
            val shown = compose.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
                .map { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty() }
            throw AssertionError("no node reads \"$text\"; rendered: $shown")
        }
        return nodes.single()
    }

    /** Draws the Wallet page on a 360 dp phone at [fontScale]: the rows of [accounts] in one island, with their dollars at 1,000 per coin. */
    private fun show(fontScale: Float, accounts: List<WalletAccount>, topTokens: Map<WalletAccount, String> = emptyMap()) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2.625f, fontScale = fontScale)) {
                ClearAirTheme {
                    run {
                        WalletScreen(
                            mode = NetworkMode.TESTNET,
                            accounts = accounts,
                            tokenCounts = emptyMap(),
                            topTokens = topTokens,
                            totalUsd = accounts.sumOf { usdOf(it) ?: 0.0 },
                            usdOf = ::usdOf,
                            showTotal = true,
                            showBalances = true,
                            updatedAtMs = null,
                            notice = null,
                            onAccount = {},
                            onRefresh = {},
                            clock = Clock { FIXED_NOW },
                        )
                    }
                }
            }
        }
    }

    private fun evm(name: String?, index: Int, balance: String) = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.evm(10143), "0x" + "a1b2c3d4".repeat(5) + index),
        index = index,
        networkName = "Monad testnet",
        coin = null,
        balance = NativeAsset("EVM-10143", "MON", "Monad testnet", NetworkId(Networks.evm(10143), testnet = true), BigDecimal(balance)),
        name = name,
    )

    private fun algorand(index: Int, balance: String) = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.ALGO_TESTNET, "ALGOADDRESSEXAMPLEFORSCREENSHOTONLY0000000000000000000000000" + index),
        index = index,
        networkName = "Algorand Testnet",
        coin = null,
        balance = NativeAsset("ALGO-testnet", "ALGO", "Algorand Testnet", NetworkId(Networks.ALGO_TESTNET, testnet = true), BigDecimal(balance)),
    )

    /** The dollars of an account: 1,000 per coin of its native balance, so an account is over the fold threshold at 13 coins or more. */
    private fun usdOf(account: WalletAccount): Double? = account.balance?.balance?.multiply(BigDecimal("1000"))?.toDouble()

    private companion object {
        const val FIXED_NOW = 1_733_500_000_000L
    }
}

/** The one text node of [text] in the unmerged tree: a row's title sits inside its clickable, merged node. */
private fun SemanticsNode.textLayout(): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
    return layouts.single()
}

/** No line of this text ends inside a word: a break falls only between two words. */
private fun assertNoMidWordBreak(node: SemanticsNode) {
    val layout = node.textLayout()
    val text = layout.layoutInput.text.text
    for (line in 0 until layout.lineCount - 1) {
        val end = layout.getLineEnd(line, visibleEnd = true)
        assertFalse(text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit(), "line ${line} breaks inside a word of \"${text}\"")
    }
}
