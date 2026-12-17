package app.lumio.ui.market

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.CborRobolectricRunner
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.message.SignReading
import app.lumio.market.sign.message.SignSheet
import app.lumio.market.sign.message.readPersonalSign
import app.lumio.market.sign.message.readTypedData
import app.lumio.ui.home.AssetIconSpec
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.utils.Numeric

/**
 * #4228: the decorative "!" mark of a sign sheet and of the Network Not in Lumio sheet is not spoken; the sheet's warnings and the site's host are.
 */
@RunWith(CborRobolectricRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class DecorativeMarkSignSheetsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aMessageSheetSpeaksNoExclamationMarkAndKeepsItsWarningsAndHost() {
        val message = Numeric.toHexString(SIGN_IN.toByteArray())
        val request = SiteRequest.PersonalSign(origin(UNISWAP), 1L, ACCOUNT, JsonArray(listOf(JsonPrimitive(message), JsonPrimitive(ACCOUNT))))
        val sheet = (readPersonalSign(request, 0, 1L) as SignReading.Ready).sheet
        showSheet(sheet)
        assertSpeech(sheet, UNISWAP)
    }

    @Test
    fun aTypedDataSheetSpeaksNoExclamationMarkAndKeepsItsWarningsAndHost() {
        val request = SiteRequest.TypedData(origin(COW), 1L, ACCOUNT, JsonArray(listOf(JsonPrimitive(ACCOUNT), JsonPrimitive(ORDER))))
        val sheet = (readTypedData(request, "Ethereum", 0, 1L) as SignReading.Ready).sheet
        showSheet(sheet)
        assertSpeech(sheet, COW)
    }

    @Test
    fun theNetworkNotInLumioSheetSpeaksNoExclamationMarkAndKeepsItsWords() {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    NetworkSheet(visible = true, request = SiteRequest.UnknownNetwork(origin(EXAMPLE), 999L), iconOf = { AssetIconSpec.Bitcoin }, onSwitch = {}, onDecline = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("Network Not in Lumio").assertExists()
        compose.onNodeWithText("From example.org").assertExists()
        compose.onNodeWithText("which Lumio does not have", substring = true).assertExists()
    }

    private fun showSheet(sheet: SignSheet) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SiteSignSheet(sheet, "Demo 0", ACCOUNT, onShow = {}, onRefuse = {})
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertSpeech(sheet: SignSheet, host: String) {
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
        assertTrue(sheet.warnings.isNotEmpty(), "the sheet has no warning to check")
        for (warning in sheet.warnings) {
            assertTrue(compose.onAllNodesWithText(warning, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), warning)
        }
        assertTrue(compose.onAllNodesWithText(host, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), host)
    }

    private fun origin(host: String) = SiteOrigin.of("https://$host")!!

    private companion object {
        const val ACCOUNT = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"
        const val UNISWAP = "app.uniswap.org"
        const val COW = "swap.cow.fi"
        const val EXAMPLE = "example.org"
        const val USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
        const val WETH = "0xC02aaA39b223FE8D0A0e5C4F27eAD9083C756Cc2"
        val SIGN_IN = "app.uniswap.org wants you to sign in with your Ethereum account:\n" + ACCOUNT +
    "\n\nSign in to Uniswap.\n\nURI: https://app.uniswap.org\nVersion: 1\nChain ID: 1\nNonce: 8Hc2kQ7pLm\nIssued At: 2026-12-14T09:12:00Z"
        val ORDER = """
            {"types":{
              "EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},{"name":"chainId","type":"uint256"},
                {"name":"verifyingContract","type":"address"}],
              "Order":[{"name":"sellToken","type":"address"},{"name":"buyToken","type":"address"},{"name":"receiver","type":"address"},
                {"name":"sellAmount","type":"uint256"},{"name":"buyAmount","type":"uint256"},{"name":"validTo","type":"uint32"},
                {"name":"appData","type":"bytes32"},{"name":"feeAmount","type":"uint256"},{"name":"kind","type":"string"},
                {"name":"partiallyFillable","type":"bool"},{"name":"sellTokenBalance","type":"string"},{"name":"buyTokenBalance","type":"string"}]},
            "primaryType":"Order",
            "domain":{"name":"Gnosis Protocol v2","version":"v2","chainId":1,"verifyingContract":"0x9008D19f58AAbD9eD0D60971565AA8510560ab41"},
            "message":{"sellToken":"$USDC","buyToken":"$WETH",
              "receiver":"$ACCOUNT","sellAmount":"100000000","buyAmount":"27100000000000000","validTo":1797244200,
              "appData":"0xb48d38f93eaa084033fc5970bf96e559c33c4cdc07d889ab00b4d63f9590739d","feeAmount":"0","kind":"sell","partiallyFillable":false,
              "sellTokenBalance":"erc20","buyTokenBalance":"erc20"}}
            """.trimIndent()
    }
}
