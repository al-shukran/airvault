package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import app.lumio.transactions.PendingAttempt
import app.lumio.transactions.TxDetail
import app.lumio.ui.transactions.TransactionDetailScreen
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Both Pending Send cards open the cancel (#2805): the sent screen's through its route, and the transaction page's with the send's ID, on an EVM chain and on
 * Bitcoin (#2802). A confirmed page has no card.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp-port-420dpi")
class CancelEntryTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theSentScreensCancelRowOpensTheCancel() {
        val machine = SubmitMachine<Unit, String>(Unit, { "0x" + "ab".repeat(32) }, { e, _ -> SubmitFailure(e.message.orEmpty()) }).also { runBlocking { it.submit() } }
        var cancels = 0
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SignedSendSteps(
                        machine = machine,
                        headline = "Your ETH Is on Its Way",
                        amount = "4.85 ETH",
                        recipient = "0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2",
                        address = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2",
                        network = "Ethereum",
                        timing = "Waiting for the network to confirm the transaction.",
                        fromName = "PulsarNova",
                        arrival = null,
                        explorerUrl = { null },
                        onExplorer = {},
                        onSent = {},
                        onStop = {},
                        onDone = {},
                        onReview = {},
                        backLabel = "Back",
                        lastChanceSeconds = 0,
                        offline = null,
                        onLock = {},
                        onCancel = { cancels++ },
                    )
                }
            }
        }
        compose.onNodeWithText("Cancel This Send").performScrollTo().performClick()
        assertEquals(1, cancels)
    }

    @Test
    fun theTransactionPagesCancelRowOpensTheCancelOfItsSend() {
        val opened = mutableListOf<String>()
        val detail = TxDetail(
            tx = LumioTx(
                id = "EVM:1:pending",
                network = NetworkId(Networks.evm(1), testnet = false),
                account = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94",
                hash = "0x" + "9".repeat(64),
                timestampMs = 0L,
                asset = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18),
                amount = BigInteger("4850000000000000000"),
                direction = TxDirection.OUT,
                fee = null,
                counterparty = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2",
                status = TxStatus.PENDING,
                confirmations = 0L,
                inputData = null,
                memo = null,
            ),
            usd = null,
            comment = null,
            chain = "Ethereum",
            feeText = null,
            explorerUrl = null,
            flags = emptyList(),
            attempt = PendingAttempt(number = 1, attempts = 1, maxFee = "0.0000504 ETH", gwei = "2.4", sendId = "the-send"),
        )
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    TransactionDetailScreen(
                        detail = detail,
                        accountNames = emptyMap(),
                        book = emptyList(),
                        backLabel = "Activity",
                        showBalance = true,
                        onAddress = {},
                        onExplorer = {},
                        onBack = {},
                        onLock = {},
                        onCancelSend = { opened += it },
                    )
                }
            }
        }
        compose.onNodeWithText("Cancel This Send").performScrollTo().performClick()
        assertEquals(listOf("the-send"), opened)
    }

    /** A Bitcoin send of 0.0042 BTC whose third attempt pays 0.00001974 BTC (frame p-txdetail). */
    private fun bitcoinDetail(status: TxStatus) = TxDetail(
        tx = LumioTx(
            id = "BTC:pending",
            network = NetworkId(Networks.BTC_MAINNET, testnet = false),
            account = "bc1qk3m0b5hc4lw5uhs4qgp2v6tyl3tq9f9n7k2m",
            hash = "53ab6592" + "0".repeat(48) + "6015ba4c",
            timestampMs = 0L,
            asset = TxAsset(contract = null, symbol = "BTC", name = "Bitcoin", decimals = 8),
            amount = BigInteger("420000"),
            direction = TxDirection.OUT,
            fee = null,
            counterparty = "bc1q5nvh3pwxgxu24erzjqlyf4x067r4yz3umy38l0",
            status = status,
            confirmations = 0L,
            inputData = null,
            memo = null,
        ),
        usd = null,
        comment = null,
        chain = "Bitcoin",
        feeText = null,
        explorerUrl = null,
        flags = emptyList(),
        attempt = PendingAttempt(number = 3, attempts = 3, maxFee = "0.00001974 BTC", gwei = null, sendId = "the-btc-send", account = "bc1qreceive0"),
    )

    private fun showPage(detail: TxDetail, onCancelSend: (String) -> Unit) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                TransactionDetailScreen(
                    detail = detail,
                    accountNames = emptyMap(),
                    book = emptyList(),
                    backLabel = "Activity",
                    showBalance = true,
                    onAddress = {},
                    onExplorer = {},
                    onBack = {},
                    onLock = {},
                    onCancelSend = onCancelSend,
                )
            }
        }
    }

    @Test
    fun aPendingBitcoinTransactionPageShowsItsFeeAndOpensTheCancelOfItsSend() {
        val opened = mutableListOf<String>()
        showPage(bitcoinDetail(TxStatus.PENDING)) { opened += it }

        compose.onNodeWithText("3 attempts · not confirmed yet").assertExists()
        compose.onNodeWithText("Fee").assertExists()
        compose.onAllNodesWithText("Max Fee").assertCountEquals(0)
        compose.onNodeWithText("Attempt 3, if it confirms").assertExists()
        compose.onNodeWithText("Cancel This Send").performScrollTo().performClick()
        assertEquals(listOf("the-btc-send"), opened)
    }

    @Test
    fun aConfirmedBitcoinTransactionPageShowsNoCancel() {
        showPage(bitcoinDetail(TxStatus.CONFIRMED)) {}

        compose.onAllNodesWithText("Pending Send").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
    }
}
