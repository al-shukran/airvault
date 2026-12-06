package app.lumio.ui.screenshot

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.transactions.TxDetail
import app.lumio.ui.transactions.TransactionDetailScreen
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The To card of a transaction whose address-book name is longer than its box (#1801), at night on a 360 dp phone with large text: the name wraps at
 * word boundaries and is never cut with an ellipsis. Recorded with `:lumio:recordRoborazziDebug` (`record-goldens.yml`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransactionDetailToCardScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val frame = DpSize(360.dp, 800.dp)
    private val own = "0x" + "a1".repeat(20)
    private val friend = "0x4b1e9d0c7a3f5e2186b4d9a0c3e7f1250000a07c"
    private val name = "Grandmother Margaret's Savings"

    private fun detail(): TxDetail = TxDetail(
        tx = LumioTx(
            id = "tx-1",
            network = NetworkId(Networks.evm(1), testnet = false),
            account = own,
            hash = "0x" + "32".repeat(32),
            timestampMs = 1_700_000_000_000L,
            asset = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18),
            amount = BigInteger.TEN.pow(17),
            direction = TxDirection.OUT,
            fee = null,
            counterparty = friend,
            status = TxStatus.CONFIRMED,
            confirmations = 120L,
            inputData = null,
            memo = null,
        ),
        usd = 214.29,
        comment = null,
        chain = "Ethereum",
        feeText = "0.0017199 ETH",
        explorerUrl = null,
        flags = emptyList(),
    )

    private fun snap(suffix: String, fontScale: Float) = compose.lumioSnapshot("tx_detail_to_card_$suffix", frame = frame, fontScale = fontScale) {
        TransactionDetailScreen(
            detail = detail(),
            accountNames = mapOf(own to "PulsarNova"),
            book = listOf(AddressBookEntry(id = "entry-1", address = friend, name = name, label = null)),
            backLabel = "Activity",
            showBalance = true,
            onAddress = {},
            onExplorer = {},
            onBack = {},
            onLock = {},
            zone = ZoneOffset.UTC,
        )
    }

    @Test
    fun toCardNameAtLargeText() = snap("font_1_3", fontScale = 1.3f)

    @Test
    fun toCardNameAtLargestText() = snap("font_2", fontScale = 2f)
}
