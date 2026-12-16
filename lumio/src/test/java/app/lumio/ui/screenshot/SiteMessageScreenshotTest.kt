package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.CborRobolectricRunner
import app.lumio.market.BrowserVisit
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.message.SignReading
import app.lumio.market.sign.message.SignRefusal
import app.lumio.market.sign.message.readPersonalSign
import app.lumio.market.sign.message.readTypedData
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.RefusedSheet
import app.lumio.ui.market.SiteSignSheet
import app.lumio.ui.market.markOf
import java.math.BigInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.utils.Numeric

/** The sheets of a site's message and typed data requests at 100% and 200% font, and the refusals, with the values of the approved design. */
@RunWith(CborRobolectricRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteMessageScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun message() = compose.messageFrame("site_message")

    @Test fun messageLarge() = compose.messageFrame("site_message_large", large = true)

    @Test fun hex() = compose.hexFrame("site_message_hex")

    @Test fun hexLarge() = compose.hexFrame("site_message_hex_large", large = true)

    @Test fun typed() = compose.typedFrame("site_typed_data")

    @Test fun typedLarge() = compose.typedFrame("site_typed_data_large", large = true)

    @Test fun solana() = compose.solanaFrame("site_refused_solana_message")

    @Test fun solanaLarge() = compose.solanaFrame("site_refused_solana_message_large", large = true)

    @Test fun network() = compose.networkFrame("site_refused_network")

    @Test fun networkLarge() = compose.networkFrame("site_refused_network_large", large = true)

    @Test fun unreadable() = compose.unreadableFrame("site_refused_unreadable")

    @Test fun unreadableLarge() = compose.unreadableFrame("site_refused_unreadable_large", large = true)
}

/** The frames of [SiteMessageScreenshotTest] on the light page. */
@RunWith(CborRobolectricRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteMessageLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun message() = compose.messageFrame("site_message_light")

    @Test fun messageLarge() = compose.messageFrame("site_message_large_light", large = true)

    @Test fun hex() = compose.hexFrame("site_message_hex_light")

    @Test fun hexLarge() = compose.hexFrame("site_message_hex_large_light", large = true)

    @Test fun typed() = compose.typedFrame("site_typed_data_light")

    @Test fun typedLarge() = compose.typedFrame("site_typed_data_large_light", large = true)

    @Test fun solana() = compose.solanaFrame("site_refused_solana_message_light")

    @Test fun solanaLarge() = compose.solanaFrame("site_refused_solana_message_large_light", large = true)

    @Test fun network() = compose.networkFrame("site_refused_network_light")

    @Test fun networkLarge() = compose.networkFrame("site_refused_network_large_light", large = true)

    @Test fun unreadable() = compose.unreadableFrame("site_refused_unreadable_light")

    @Test fun unreadableLarge() = compose.unreadableFrame("site_refused_unreadable_large_light", large = true)
}

private const val ACCOUNT = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"

private const val SIGN_IN = "app.uniswap.org wants you to sign in with your Ethereum account:\n" + ACCOUNT +
    "\n\nSign in to Uniswap.\n\nURI: https://app.uniswap.org\nVersion: 1\nChain ID: 1\nNonce: 8Hc2kQ7pLm\nIssued At: 2026-12-14T09:12:00Z"

private const val HASH = "0x9c22ff5f21f0b81b113e63f7db6da94fedef11b2119b4088b89664fb9a3cb658"

private const val USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"

private const val WETH = "0xC02aaA39b223FE8D0A0e5C4F27eAD9083C756Cc2"

private val ORDER = """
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

private fun ComposeContentTestRule.messageFrame(name: String, large: Boolean = false) {
    val text = Numeric.toHexString(SIGN_IN.toByteArray())
    sheetFrame(name, "app.uniswap.org", large) { personal("app.uniswap.org", text) }
}

private fun ComposeContentTestRule.hexFrame(name: String, large: Boolean = false) =
    sheetFrame(name, "app.uniswap.org", large) { personal("app.uniswap.org", HASH) }

private fun ComposeContentTestRule.typedFrame(name: String, large: Boolean = false) =
    sheetFrame(name, "swap.cow.fi", large) {
        val request = SiteRequest.TypedData(origin("swap.cow.fi"), 1L, ACCOUNT, JsonArray(listOf(JsonPrimitive(ACCOUNT), JsonPrimitive(ORDER))))
        Sheet("swap.cow.fi", readTypedData(request, "Ethereum", 0, 1L))
    }

private fun ComposeContentTestRule.solanaFrame(name: String, large: Boolean = false) =
    sheetFrame(name, "jup.ag", large, solana = true) { RefusedSheet("jup.ag", SignRefusal.solanaMessage("jup.ag"), onBack = {}) }

private fun ComposeContentTestRule.networkFrame(name: String, large: Boolean = false) =
    sheetFrame(name, "app.uniswap.org", large) {
        RefusedSheet("app.uniswap.org", SignRefusal.otherNetwork("app.uniswap.org", BigInteger.TEN, "Ethereum"), onBack = {})
    }

private fun ComposeContentTestRule.unreadableFrame(name: String, large: Boolean = false) =
    sheetFrame(name, "app.aave.com", large) { RefusedSheet("app.aave.com", SignRefusal.unreadable("app.aave.com"), onBack = {}) }

private fun origin(host: String) = SiteOrigin.of("https://$host")!!

@Composable
private fun personal(host: String, param: String) {
    val request = SiteRequest.PersonalSign(origin(host), 1L, ACCOUNT, JsonArray(listOf(JsonPrimitive(param), JsonPrimitive(ACCOUNT))))
    Sheet(host, readPersonalSign(request, 0, 1L))
}

@Composable
private fun Sheet(host: String, reading: SignReading) =
    SiteSignSheet((reading as SignReading.Ready).sheet, "Demo 0", ACCOUNT_ADDRESS, onShow = {}, onRefuse = {}, mark = markOf(host))

private fun ComposeContentTestRule.sheetFrame(name: String, host: String, large: Boolean, solana: Boolean = false, sheet: @Composable () -> Unit) =
    lumioSnapshot(name = name, frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp), fontScale = if (large) 2f else 1f) {
        BrowserScreen(
            visit = BrowserVisit("https://$host/") { it == host },
            network = if (solana) "Solana" else "Ethereum",
            networkIcon = if (solana) AssetIconSpec.Solana else AssetIconSpec.Chain(null),
            onClose = {},
            onLock = {},
            onOpenLink = {},
            account = "Demo 0",
            sheet = sheet,
        ) { Box(it) }
    }
