package app.lumio.ui.kit

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import app.airvault.core.model.AccountId
import kotlin.test.assertTrue
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.Clock
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.home.NativeAsset
import app.lumio.network.NetworkMode
import app.lumio.ui.pair.PairChrome
import app.lumio.ui.pair.PairWithLensly
import app.lumio.ui.send.SendOutcomePage
import app.lumio.ui.wallets.WalletScreen
import app.lumio.wallets.AccountCoin
import app.lumio.wallets.WalletAccount
import java.math.BigDecimal
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.RobolectricTestRunner

/**
 * The expanded state and the revealed content of the Lumio toggles that open content (#4127): the folded accounts row of the wallet, Technical Details of
 * a send's outcome, and Where Is Pair on Lensly? Each toggle says Expanded or Collapsed, and a polite live region with static text tells a screen reader
 * what appeared. Advanced fees is covered in NetworkFeeSheetTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class RevealedContentSemanticsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun theFoldRowOfTheWalletExposesItsExpandedState() {
        setWallet()
        compose.onNodeWithText("More Accounts", substring = true).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        compose.onNodeWithText("More Accounts", substring = true).performClick()
        compose.onNodeWithText("More Accounts", substring = true).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }

    @Test
    fun theFoldRowAnnouncesTheNamesItRevealsWithNoLiveRegionAroundTheRows() {
        setWallet()
        compose.onNodeWithText("More Accounts", substring = true).performClick()
        compose.onNode(isPolite and hasContentDescription("PulsarNova, FelixStone, Trading"), useUnmergedTree = true).assertExists()
        // A row's balance refreshes, so no row may sit in a live region.
        compose.onAllNodes(isPolite and hasAnyDescendant(hasText("FelixStone")), useUnmergedTree = true).assertCountEquals(0)
    }

    /** #4245: the fold announcement exists only while the fold is open, and it is at least 1 dp in both dimensions, so a screen reader keeps it. */
    @Test
    fun theFoldAnnouncementExistsOnlyWhileTheFoldIsOpenAndHasASize() {
        setWallet()
        val announced = isPolite and hasContentDescription("PulsarNova, FelixStone, Trading")
        compose.onAllNodes(announced, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("More Accounts", substring = true).performClick()
        compose.onNode(announced, useUnmergedTree = true).assertExists()
        val dp = compose.activity.resources.displayMetrics.density
        val size = compose.onNode(announced, useUnmergedTree = true).fetchSemanticsNode().size
        assertTrue(size.width >= dp && size.height >= dp, "the announcement is ${size.width} x ${size.height} px, under 1 dp")
        compose.onNodeWithText("More Accounts", substring = true).performClick()
        compose.onAllNodes(announced, useUnmergedTree = true).assertCountEquals(0)
    }

    /** #4246: a refresh that moves an account into or out of the fold while it is open does not speak the names again. */
    @Test
    fun theFoldAnnouncementKeepsTheNamesItSpokeWhenARefreshChangesTheFold() {
        val nova = mutableStateOf(NOVA_USD)
        setWallet(nova)
        compose.onNodeWithText("More Accounts", substring = true).performClick()
        val spoken = isPolite and hasContentDescription("PulsarNova, FelixStone, Trading")
        compose.onNode(spoken, useUnmergedTree = true).assertExists()
        // The refresh lifts PulsarNova above the fold line, so the folded accounts are now FelixStone and Trading.
        compose.runOnUiThread { nova.value = NOVA_USD + 10_000.0 }
        compose.waitForIdle()
        compose.onNode(spoken, useUnmergedTree = true).assertExists()
    }

    @Test
    fun technicalDetailsExposesItsExpandedState() {
        setOutcome()
        compose.onNodeWithText("Technical Details").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        compose.onNodeWithText("Technical Details").performClick()
        compose.onNodeWithText("Technical Details").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }

    @Test
    fun theTechnicalDetailsTextIsAPoliteLiveRegion() {
        setOutcome()
        compose.onNodeWithText("Technical Details").performClick()
        compose.onNodeWithText(DETAIL).assert(isPolite)
    }

    @Test
    fun whereIsPairOnLenslyExposesItsExpandedState() {
        setPair()
        compose.onNodeWithText("Where Is Pair on Lensly?").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        compose.onNodeWithText("Where Is Pair on Lensly?").performClick()
        compose.onNodeWithText("Where Is Pair on Lensly?").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }

    @Test
    fun theWhereIsPairHelpIsAPoliteLiveRegion() {
        setPair()
        compose.onNodeWithText("Where Is Pair on Lensly?").performClick()
        compose.onNodeWithText(PAIR_HELP).assert(isPolite)
    }

    private fun setWallet(nova: MutableState<Double> = mutableStateOf(NOVA_USD)) {
        val accounts = listOf(monad(0, "PulsarNova", "4000"), monad(1, "FelixStone", "0"), monad(2, "Trading", "0"))
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    WalletScreen(
                        mode = NetworkMode.TESTNET,
                        accounts = accounts,
                        tokenCounts = emptyMap(),
                        totalUsd = 4_000.0,
                        usdOf = { account -> if (account.name == "PulsarNova") nova.value else if (account.namespace == Networks.EIP155) account.balance?.balance?.multiply(BigDecimal("2.5"))?.toDouble() else null },
                        showTotal = true,
                        showBalances = true,
                        updatedAtMs = NOW_MS - 3 * 60_000L,
                        notice = null,
                        pairedAtMs = NOW_MS - 86_400_000L,
                        zone = ZoneOffset.UTC,
                        onAccount = {},
                        onRefresh = {},
                        clock = Clock { NOW_MS },
                    )
                }
            }
        }
    }

    private fun setOutcome() {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendOutcomePage(
                        heading = "Nothing Left Your Account",
                        body = "The network did not take this send.",
                        notes = listOf("What Happened" to "The transaction could not be sent."),
                        detail = DETAIL,
                        primary = "Try Again",
                        onPrimary = {},
                        secondary = null,
                        onSecondary = null,
                        backLabel = "",
                        onBack = {},
                        onLock = {},
                    )
                }
            }
        }
    }

    private fun setPair() {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    PairWithLensly(
                        chrome = PairChrome.Page(title = "Pair with Lensly", onBack = {}, onLock = {}),
                        progress = null,
                        status = "",
                        complete = false,
                        denied = false,
                        onOpenSettings = {},
                    ) { }
                }
            }
        }
    }

    /** A Monad account of the test wallet with [coins] of the Monad coin, under [name]. */
    private fun monad(index: Int, name: String, coins: String) = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.evm(10143), "0x" + "%040x".format(index + 1)),
        index = index,
        networkName = "Monad testnet",
        coin = AccountCoin("MON", "Monad testnet", NetworkId(Networks.evm(10143), testnet = true)),
        balance = NativeAsset("EVM-10143", "MON", "Monad testnet", NetworkId(Networks.evm(10143), testnet = true), BigDecimal(coins)),
    ).copy(name = name)

    private companion object {
        const val NOW_MS = 1_731_800_000_000L
        const val NOVA_USD = 10_000.0
        const val DETAIL = "replacement transaction underpriced"
        const val PAIR_HELP = "On Lensly, open Pair and choose the wallet to share. Hold Lensly's code inside the frame."
    }
}
