package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.lensly.core.registry.RegistryLoader
import app.lumio.evm.EvmChain
import app.lumio.market.BrowserVisit
import app.lumio.market.sign.transaction.SiteTransaction
import app.lumio.market.sign.transaction.SiteTransactionResult
import app.lumio.market.sign.transaction.SiteTransactions
import app.lumio.market.sign.transaction.TransactionRefusal
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.tokenIcon
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.RefusedSheet
import app.lumio.ui.market.SiteTransactionSheet
import java.io.File
import java.math.BigInteger
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val AAVE = "app.aave.com"
private const val UNISWAP = "app.uniswap.org"

/** The sheets of a site's transaction at 100% and 200% font: a call, a send, a call that is not read, and the three refusals. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteTransactionScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun call() = compose.callFrame("site_tx_call")

    @Test fun callLarge() = compose.callFrame("site_tx_call_large", large = true)

    @Test fun send() = compose.sendFrame("site_tx_send")

    @Test fun sendLarge() = compose.sendFrame("site_tx_send_large", large = true)

    @Test fun unread() = compose.unreadFrame("site_tx_unread")

    @Test fun unreadLarge() = compose.unreadFrame("site_tx_unread_large", large = true)

    @Test fun rawHash() = compose.refusedFrame("site_tx_refused_hash", AAVE, TransactionRefusal.RawHash)

    @Test fun rawHashLarge() = compose.refusedFrame("site_tx_refused_hash_large", AAVE, TransactionRefusal.RawHash, large = true)

    @Test fun newContract() = compose.refusedFrame("site_tx_refused_contract", UNISWAP, TransactionRefusal.NewContract)

    @Test fun newContractLarge() = compose.refusedFrame("site_tx_refused_contract_large", UNISWAP, TransactionRefusal.NewContract, large = true)

    @Test fun unreadable() = compose.refusedFrame("site_tx_refused_unreadable", AAVE, TransactionRefusal.Unreadable)

    @Test fun unreadableLarge() = compose.refusedFrame("site_tx_refused_unreadable_large", AAVE, TransactionRefusal.Unreadable, large = true)
}

/** The frames of [SiteTransactionScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteTransactionLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun call() = compose.callFrame("site_tx_call_light")

    @Test fun callLarge() = compose.callFrame("site_tx_call_large_light", large = true)

    @Test fun send() = compose.sendFrame("site_tx_send_light")

    @Test fun sendLarge() = compose.sendFrame("site_tx_send_large_light", large = true)

    @Test fun unread() = compose.unreadFrame("site_tx_unread_light")

    @Test fun unreadLarge() = compose.unreadFrame("site_tx_unread_large_light", large = true)

    @Test fun rawHash() = compose.refusedFrame("site_tx_refused_hash_light", AAVE, TransactionRefusal.RawHash)

    @Test fun rawHashLarge() = compose.refusedFrame("site_tx_refused_hash_large_light", AAVE, TransactionRefusal.RawHash, large = true)

    @Test fun newContract() = compose.refusedFrame("site_tx_refused_contract_light", UNISWAP, TransactionRefusal.NewContract)

    @Test fun newContractLarge() = compose.refusedFrame("site_tx_refused_contract_large_light", UNISWAP, TransactionRefusal.NewContract, large = true)

    @Test fun unreadable() = compose.refusedFrame("site_tx_refused_unreadable_light", AAVE, TransactionRefusal.Unreadable)

    @Test fun unreadableLarge() = compose.refusedFrame("site_tx_refused_unreadable_large_light", AAVE, TransactionRefusal.Unreadable, large = true)
}

private const val FROM = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"
private const val USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
private const val RECIPIENT = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
private const val ROUTER = "0x66a9893cC07D91D95644AEDD05D03f95e1dBA8Af"

private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)

/** The catalogs in the APK with no approved call, so the frames do not change with the signed list. */
private val registry by lazy {
    RegistryLoader.load { path -> if (path == RegistryLoader.WHITELIST_PATH) null else File("../shared/src/main/assets/$path").takeIf { it.isFile }?.readText() }
}

/** The transaction as the reader reads it, with a fee cap of 1 gwei, so the fee is [gas] gwei. */
private fun read(to: String, value: BigInteger, data: String, gas: Long): SiteTransaction {
    val gwei = BigInteger.TEN.pow(9)
    val tx = UnsignedTx(
        type = TxType.EIP1559, chainId = BigInteger.ONE, nonce = BigInteger.valueOf(7), maxPriorityFeePerGas = gwei, maxFeePerGas = gwei,
        gasPrice = null, gasLimit = BigInteger.valueOf(gas), to = to, value = value, data = data,
    )
    return (SiteTransactions.read(registry, ethereum, FROM, "app.aave.com", 0, 1L, tx, 7L, BigInteger.TEN.pow(18)) as SiteTransactionResult.Ready).transaction
}

private fun word(value: String) = value.lowercase().removePrefix("0x").padStart(64, '0')

private fun ComposeContentTestRule.sheetFrame(name: String, host: String, large: Boolean, sheet: @Composable () -> Unit) =
    lumioSnapshot(name = name, frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp), fontScale = if (large) 2f else 1f) {
        BrowserScreen(
            visit = BrowserVisit("https://$host/") { it == AAVE || it == UNISWAP },
            network = "Ethereum",
            networkIcon = AssetIconSpec.Chain(null),
            onClose = {},
            onLock = {},
            onOpenLink = {},
            account = "Demo 0",
            sheet = { sheet() },
        ) { Box(it) }
    }

private fun ComposeContentTestRule.callFrame(name: String, large: Boolean = false) {
    // transfer(recipient, 100 USDC)
    val transaction = read(USDC, BigInteger.ZERO, "0xa9059cbb" + word(RECIPIENT) + word("5f5e100"), gas = 210_000)
    val icon = tokenIcon(registry.token(1L, USDC), registry.network(1L), "USDC")
    sheetFrame(name, AAVE, large) { SiteTransactionSheet(AAVE, "Demo 0", ACCOUNT_ADDRESS, transaction, null, icon, {}, {}) }
}

private fun ComposeContentTestRule.sendFrame(name: String, large: Boolean = false) {
    val transaction = read(RECIPIENT, BigInteger.TEN.pow(17), "0x", gas = 40_000)
    sheetFrame(name, AAVE, large) { SiteTransactionSheet(AAVE, "Demo 0", ACCOUNT_ADDRESS, transaction, null, null, {}, {}) }
}

private fun ComposeContentTestRule.unreadFrame(name: String, large: Boolean = false) {
    // 228 bytes that no list names.
    val transaction = read(ROUTER, BigInteger.ZERO, "0x3593564c" + "00".repeat(224), gas = 480_000)
    sheetFrame(name, UNISWAP, large) { SiteTransactionSheet(UNISWAP, "Demo 0", ACCOUNT_ADDRESS, transaction, null, null, {}, {}) }
}

private fun ComposeContentTestRule.refusedFrame(name: String, host: String, refusal: TransactionRefusal, large: Boolean = false) =
    sheetFrame(name, host, large) { RefusedSheet(true, host, refusal.reason(host), refusal.note, onBack = {}) }
