package app.lumio.ui.receive

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import app.airvault.core.model.AddressGroups
import org.web3j.crypto.Keys
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The network and account steps of a Receive: each choice is a radio row that names what it is, and a tap picks it and goes on to the next step. The
 * network's short name is its title, and the rest of its name is the line under it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveRadioStepsTest {
    @get:Rule
    val compose = createComposeRule()

    private val pulsar = ReceiveAccount(name = "PulsarNova", label = "Trading", group = "DeFi", address = "0x1020304050607080901122b", index = 5)
    private val felix = ReceiveAccount(name = "FelixStone", label = "Savings", group = "Core", address = "0x1020304050607080901127a", index = 0)
    private val checksummed = ReceiveAccount(name = "Vault", label = "Cold", group = null, address = "0x5aaeb6053f3e94c9b9a09f33669435e7ef1beaed")
    private val ethereum = ReceiveNetwork(name = "Ethereum", icon = AssetIconSpec.Letter("E"), accounts = listOf(pulsar))
    private val base = ReceiveNetwork(
        name = "Base L2 on Ethereum",
        icon = AssetIconSpec.Letter("B"),
        accounts = listOf(pulsar, felix),
        label = "Base",
    )
    private val usdc = ReceiveCoin(
        symbol = "USDC",
        name = "USD Coin",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Letter("U"),
        networks = listOf(ethereum, base),
        networkNote = "Bridged USDC, such as USDC.e, is a different asset and isn't listed here.",
    )

    private fun show() {
        compose.setContent {
            ClearAirTheme {
                ReceiveFlowSheet(
                    visible = true,
                    opening = 0,
                    start = ReceiveAnswers(coin = usdc),
                    assets = emptyList(),
                    onClose = {},
                )
            }
        }
    }

    private fun showAccounts(network: ReceiveNetwork) {
        compose.setContent {
            ClearAirTheme {
                ReceiveFlowSheet(
                    visible = true,
                    opening = 0,
                    start = ReceiveAnswers(coin = usdc.copy(networks = listOf(network)), network = network),
                    assets = emptyList(),
                    onClose = {},
                )
            }
        }
    }

    @Test
    fun theNetworkStepNamesEachNetworkWithWhatItIs() {
        show()

        compose.onNodeWithText("On Which Network?").assertIsDisplayed()
        compose.onNodeWithText("Ethereum").assertIsDisplayed()
        compose.onNodeWithText("Base").assertIsDisplayed()
        compose.onNodeWithText("L2 on Ethereum").assertIsDisplayed()
        compose.onNodeWithText("Bridged USDC, such as USDC.e", substring = true).assertIsDisplayed()
    }

    @Test
    fun pickingANetworkGoesOnToTheAccountStep() {
        show()

        compose.onNodeWithText("Base").performClick()

        compose.onNodeWithText("Into Which Account?").assertIsDisplayed()
        compose.onNodeWithText("PulsarNova").assertIsDisplayed()
        compose.onNodeWithText("#5").assertIsDisplayed()
        compose.onNodeWithText("Trading · Group DeFi · 0x1020…122b").assertIsDisplayed()
    }

    @Test
    fun anAccountRowHoldsItsLabelGroupAndShortAddressOnOneLine() {
        show()

        compose.onNodeWithText("Base").performClick()

        val row = "Trading · Group DeFi · 0x1020…122b"
        compose.onNodeWithText(row, useUnmergedTree = true).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(row, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(1, layouts.single().lineCount)
    }

    @Test
    fun anAccountAddressIsSetInTheAddressFaceAndItsLabelInSans() {
        show()

        compose.onNodeWithText("Base").performClick()

        val row = "Trading · Group DeFi · 0x1020…122b"
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(row, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val input = layouts.single().layoutInput
        val run = "0x1020…122b"
        val start = input.text.text.indexOf(run)
        val span = input.text.spanStyles.first { it.start == start && it.end == start + run.length }
        assertEquals(ClearAirType.address.fontFamily, span.item.fontFamily)
        assertEquals(ClearAirType.body.fontFamily, input.style.fontFamily)
    }

    @Test
    fun anAccountRowSpeaksTheWholeAddressNotItsShortForm() {
        show()

        compose.onNodeWithText("Base").performClick()

        val row = "Trading · Group DeFi · 0x1020…122b"
        val spoken = compose.onNodeWithText(row, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
        assertEquals("Trading · Group DeFi · address 0x1020, 3040, 5060, 7080, 9011, 22b", spoken)
    }

    @Test
    fun anAccountRowShowsTheChecksumAddressAndSpeaksAllItsGroups() {
        showAccounts(ReceiveNetwork(name = "Ethereum", icon = AssetIconSpec.Letter("E"), accounts = listOf(checksummed, felix)))

        val row = "Cold · 0x5aAe…eAed"
        compose.onNodeWithText(row, useUnmergedTree = true).assertIsDisplayed()
        val spoken = compose.onNodeWithText(row, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
        val groups = AddressGroups.group(Keys.toChecksumAddress(checksummed.address)).split(" ").joinToString(", ")
        assertEquals("Cold · address $groups", spoken)
    }

    @Test
    fun anAccountMonogramIsTheLabelFaceBoldAtTwelveAndAHalfPoints() {
        show()

        compose.onNodeWithText("Base").performClick()

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("PN", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val style = layouts.single().layoutInput.style
        assertEquals(ClearAirType.label.fontFamily, style.fontFamily)
        assertEquals(12.5.sp, style.fontSize)
        assertEquals(FontWeight.Bold, style.fontWeight)
    }

    @Test
    fun anAccountWithNeitherLabelNorGroupSaysNoLabelAndItsShortAddress() {
        val plain = ReceiveAccount(name = "Account 3", label = null, group = null, address = "0x1020304050607080901127a1020304050607080")
        showAccounts(ReceiveNetwork(name = "Ethereum", icon = AssetIconSpec.Letter("E"), accounts = listOf(plain, felix)))

        compose.onNodeWithText("No label · 0x1020…7080").assertIsDisplayed()
    }

    /** A coin with one network that has two accounts: the network step is skipped and the account step is the one asked. */
    private val solana = ReceiveCoin(
        symbol = "SOL",
        name = "Solana",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Letter("S"),
        networks = listOf(ReceiveNetwork(name = "Solana", icon = AssetIconSpec.Letter("S"), accounts = listOf(pulsar, felix))),
    )

    private fun showStart(start: ReceiveAnswers, assets: List<ReceiveCoin>) {
        compose.setContent {
            ClearAirTheme {
                ReceiveFlowSheet(visible = true, opening = 0, start = start, assets = assets, onClose = {})
            }
        }
    }

    @Test
    fun aOneNetworkCoinPickedFromTheAssetsCountsOnlyTheStepsItShows() {
        showStart(ReceiveAnswers(), listOf(usdc, solana))

        compose.onNodeWithText("Solana").performClick()

        compose.onNodeWithText("Into Which Account?").assertIsDisplayed()
        compose.onNodeWithContentDescription("Receive SOL on Solana, step 2 of 2").fetchSemanticsNode()
    }

    @Test
    fun aKnownOneNetworkCoinAsksOnlyTheAccountStep() {
        showStart(ReceiveAnswers(coin = solana), emptyList())

        compose.onNodeWithText("Into Which Account?").assertIsDisplayed()
        compose.onNodeWithContentDescription("Receive SOL on Solana, step 1 of 1").fetchSemanticsNode()
    }
}
