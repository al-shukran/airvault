package app.lumio.ui.receive

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveNetwork
import app.lumio.ui.home.AssetIconSpec
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The Receive screens follow their approved frames' fonts (owner ruling 2026-12-06): every address, and each address fragment, is in the address face
 * (JetBrains Mono), and the labels around it are in the sans face (Archivo). Each test reads the face a text is laid out in, not its colour or size.
 * The account step's address run is tested in ReceiveRadioStepsTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveFontsTest {
    @get:Rule
    val compose = createComposeRule()

    private val address = "0x1020304050607080901122b"
    private val pulsar = ReceiveAccount(name = "PulsarNova", label = "Trading", group = "DeFi", address = address, index = 5)
    private val monad = ReceiveNetwork(name = "Monad Testnet", icon = AssetIconSpec.Letter("M"), accounts = listOf(pulsar))
    private val ethereum = ReceiveNetwork(name = "Ethereum", icon = AssetIconSpec.Letter("E"), accounts = listOf(pulsar))
    private val base = ReceiveNetwork(name = "Base L2 on Ethereum", icon = AssetIconSpec.Letter("B"), accounts = listOf(pulsar), label = "Base")
    private val mon = ReceiveCoin(
        symbol = "MON",
        name = "Monad",
        subtitle = "",
        held = true,
        icon = AssetIconSpec.Letter("M"),
        networks = listOf(monad),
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

    private fun show(start: ReceiveAnswers, assets: List<ReceiveCoin> = emptyList()) {
        compose.setContent {
            ClearAirTheme {
                ReceiveFlowSheet(visible = true, opening = 0, start = start, assets = assets, onClose = {})
            }
        }
    }

    @Test
    fun theAssetStepLabelsAreInTheSansFaces() {
        show(ReceiveAnswers(), assets = listOf(usdc, mon))

        assertEquals(ClearAirType.titleL.fontFamily, familyOf("Receive What?"))
        assertEquals(ClearAirType.eyebrow.fontFamily, familyOf("YOUR ASSETS"))
        assertEquals(ClearAirType.rowTitle.fontFamily, familyOf("USD Coin"))
    }

    @Test
    fun theNetworkStepLabelsAreInTheSansFaces() {
        show(ReceiveAnswers(coin = usdc))

        assertEquals(ClearAirType.titleL.fontFamily, familyOf("On Which Network?"))
        assertEquals(ClearAirType.rowTitle.fontFamily, familyOf("Ethereum"))
        assertEquals(ClearAirType.label.fontFamily, familyOf("Bridged USDC, such as USDC.e", substring = true))
    }

    @Test
    fun theCodeStepAddressIsInTheAddressFaceAndItsLabelsInSans() {
        show(ReceiveAnswers(coin = mon, network = monad, account = pulsar))

        val code = familyOf("0x1020", substring = true)
        assertEquals(ClearAirType.address.fontFamily, code)
        assertNotEquals(ClearAirType.body.fontFamily, code)
        assertEquals(ClearAirType.titleL.fontFamily, familyOf("Receive MON"))
        assertEquals(ClearAirType.eyebrow.fontFamily, familyOf("YOUR MON ADDRESS"))
        assertEquals(ClearAirType.label.fontFamily, familyOf("only you see this name", substring = true))
    }

    /** The family of the text that holds [text], as its layout sets it. */
    private fun familyOf(text: String, substring: Boolean = false): FontFamily? {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, substring = substring, useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().layoutInput.style.fontFamily
    }
}
