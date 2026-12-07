package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.app.addressKeyOf
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.transactions.PendingAttempt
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
 * The transaction page of a pending Ethereum send at the approved frame's size (411 dp at 100 %), in the dark theme and the light one: the Pending Send card
 * under the hero, the hero's value in dollars, and the Max Fee row with its attempt lines. Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransactionDetailPendingScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val me = "0x10203040" + "5060708090a0b0c0d0e0f010" + "8191122D"
    private val friend = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"
    private val hash = "0x9c689365" + "0".repeat(48) + "dba9957f"

    private fun detail(): TxDetail = TxDetail(
        tx = LumioTx(
            id = "EVM:1:pending",
            network = NetworkId(Networks.evm(1), testnet = false),
            account = me,
            hash = hash,
            timestampMs = 1_796_652_120_000L,
            asset = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18),
            amount = BigInteger("4850000000000000000"),
            direction = TxDirection.OUT,
            fee = null,
            counterparty = friend,
            status = TxStatus.PENDING,
            confirmations = 0L,
            inputData = null,
            memo = null,
        ),
        usd = 20_785.65,
        comment = null,
        chain = "Ethereum",
        feeText = null,
        explorerUrl = "https://etherscan.io/tx/" + hash,
        flags = emptyList(),
        attempt = PendingAttempt(number = 1, attempts = 1, maxFee = "0.0000504 ETH", gwei = "2.4"),
    )

    @Composable
    private fun page() = TransactionDetailScreen(
        detail = detail(),
        accountNames = mapOf(addressKeyOf(me) to "PulsarNova #5"),
        book = emptyList(),
        backLabel = "Activity",
        showBalance = true,
        onAddress = {},
        onExplorer = {},
        onBack = {},
        onLock = {},
        zone = ZoneOffset.UTC,
    )

    @Test
    fun transactionDetailPendingEth() = compose.lumioSnapshot("transaction_detail_pending_eth") { page() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun transactionDetailPendingEthLight() = compose.lumioSnapshot("transaction_detail_pending_eth_light") { page() }
}
