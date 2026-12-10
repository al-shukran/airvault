package app.lumio.ui.transactions

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.price.Price
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.ALGO_ASSET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.transactions.TxDetail
import app.lumio.transactions.explorerUrl
import app.lumio.transactions.pageUsdOf
import app.lumio.transactions.feeText
import java.math.BigInteger
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The transaction page of Algorand rows (#2802): the Asset ID row, Opted In, and a Not Sent send with no hash, no explorer and no fee. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlgorandTransactionPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val me = "VCMJKWOY" + "Q".repeat(44) + "UYBIJA"
    private val usdc = TxAsset(contract = "31566704", symbol = "USDC", name = "USDC", decimals = 6)
    private val txid = "T".repeat(52)

    private fun tx(direction: TxDirection, amount: String, asset: TxAsset, status: TxStatus = TxStatus.CONFIRMED, fee: Long? = 1000L, party: String? = "IJBE" + "A".repeat(54)) =
        LumioTx(
            id = "algo", network = ALGORAND_MAINNET, account = me, hash = txid, timestampMs = 0L, asset = asset, amount = BigInteger(amount), direction = direction,
            fee = fee?.let { BigInteger.valueOf(it) }, counterparty = party, status = status, confirmations = 1L, blockNumber = if (status == TxStatus.FAILED) null else 5L,
            inputData = null, memo = null,
        )

    private fun render(tx: LumioTx) {
        val detail = TxDetail(tx = tx, usd = null, comment = null, chain = "Algorand", feeText = feeText(tx, null), explorerUrl = explorerUrl(tx, null), flags = emptyList())
        compose.setContent {
            ClearAirTheme {
                TransactionDetailScreen(
                    detail = detail, accountNames = emptyMap(), book = emptyList(), backLabel = "Activity", showBalance = true,
                    onAddress = {}, onExplorer = {}, onBack = {}, onLock = {}, zone = ZoneOffset.UTC,
                )
            }
        }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test
    fun anAlgorandFeeIsInAlgoAndTheExplorerIsLora() {
        val sent = tx(TxDirection.OUT, "1", ALGO_ASSET)
        assertEquals("0.001 ALGO", feeText(sent, null))
        assertEquals("https://lora.algokit.io/mainnet/transaction/$txid", explorerUrl(sent, null))
        assertEquals("https://lora.algokit.io/testnet/transaction/$txid", explorerUrl(sent.copy(network = ALGORAND_TESTNET), null))
    }

    @Test
    fun anAssetTransferNamesItsAssetIdAndNoTokenContract() {
        render(tx(TxDirection.OUT, "1000000", usdc))
        compose.onNodeWithText("Asset ID").assertExists()
        compose.onNodeWithText("31566704").assertExists()
        assertEquals(0, count("Token Contract"))
    }

    @Test
    fun anOptInIsOptedInToItsAssetWithNoOtherParty() {
        render(tx(TxDirection.SELF, "0", usdc, party = null))
        assertEquals(2, count("Opted In to USDC"))
        assertEquals(0, count("Not in Address Book"))
    }

    @Test
    fun aNotSentSendSaysWhatHappenedAndHasNoHashNoExplorerAndNoFee() {
        val notSent = tx(TxDirection.OUT, "250000000", ALGO_ASSET, status = TxStatus.FAILED, fee = null)
        assertNull(explorerUrl(notSent, null))
        render(notSent)
        assertEquals(2, count("Not Sent 250 ALGO"))
        compose.onNodeWithText(NOT_SENT_TEXT).assertExists()
        compose.onNodeWithText("None").assertExists()
        assertEquals(0, count("Hash"))
        assertEquals(0, count("View on Explorer"))
        assertEquals(0, count("Block"))
    }

    @Test
    fun anOptInThatWasNotSentIsTitledAsANotSentRowNotAsAnOptIn() {
        // "Not Sent to USDC" reads as a send to USDC (#3354 review).
        render(tx(TxDirection.SELF, "0", usdc, status = TxStatus.FAILED, fee = null, party = null))
        assertEquals(2, count("Not Sent 0 USDC"))
        assertEquals(0, count("Not Sent to"))
        compose.onNodeWithText(NOT_SENT_TEXT).assertExists()
    }

    @Test
    fun aRekeyNamesWhereControlMoved() {
        render(tx(TxDirection.SELF, "0", ALGO_ASSET, party = null).copy(rekeyTo = "REKY" + "B".repeat(54)))
        // The eyebrow is drawn in capitals.
        assertEquals(1, count("CONTROL MOVED TO"))
        assertEquals(0, count("REMAINING BALANCE SENT TO"))
    }

    @Test
    fun aKeyRegistrationPageIsTitledOtherTransactionWithNoAmount() {
        render(tx(TxDirection.OUT, "0", ALGO_ASSET, party = null).copy(txType = "keyreg"))
        assertEquals(2, count("Other Transaction"))
        assertEquals(0, count("Other Transaction 0"))
    }

    @Test
    fun anOptInOrANotSentSendHasNoDollarValueAndASendHasOne() {
        // The page of a priced asset's opt-in drew "$0.00" in its hero; the t-optin frame draws none (#3348 review, same class).
        val price = Price(usd = 1.0, change24hPct = null, asOfMs = 0L, stale = false)
        assertNull(pageUsdOf(tx(TxDirection.SELF, "0", usdc, party = null), price))
        assertNull(pageUsdOf(tx(TxDirection.OUT, "250000000", ALGO_ASSET, status = TxStatus.FAILED, fee = null), price))
        assertEquals(2.5, pageUsdOf(tx(TxDirection.OUT, "2500000", usdc), price)!!, 1e-9)
    }

    @Test
    fun aReceiveHasNoFeeRow() {
        render(tx(TxDirection.IN, "5", ALGO_ASSET, fee = null))
        assertEquals(0, count("Fee"))
    }
}
