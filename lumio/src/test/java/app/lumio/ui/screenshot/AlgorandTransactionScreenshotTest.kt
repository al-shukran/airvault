package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.addressKeyOf
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.tx.ALGO_ASSET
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
 * The transaction page of Algorand transactions (#2802), as the approved frames t-sent, t-pending, t-received, t-failed and t-optin (design/approved/2026-12-10-2802-algo)
 * draw it: at 411 dp at 100 % and 360 dp at 130 %, dark and light, with the end of each scrolling page at 360 dp. The close-out card has no frame of its own
 * (approved as a card with the design, not drawn). Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlgorandTransactionScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val me = "VCMJKWOY" + "Q".repeat(44) + "UYBIJA"
    private val lena = "IJBEEQSC".repeat(6) + "IJBDK4WCG4"
    private val txid = "7MK6WLKF" + "B".repeat(36) + "5GYJ5ANQ"
    private val usdc = TxAsset(contract = "31566704", symbol = "USDC", name = "USDC", decimals = 6)
    private val unnamed = TxAsset(contract = "2200000001", symbol = "ASA 2200000001", name = "ASA 2200000001", decimals = 0)

    private fun tx(
        direction: TxDirection,
        amount: String,
        asset: TxAsset,
        timestampMs: Long,
        status: TxStatus = TxStatus.CONFIRMED,
        fee: Long? = 1000L,
        party: String? = lena,
        block: Long? = 47_811_342L,
        closeTo: String? = null,
    ) = LumioTx(
        id = "ALGO:mainnet:$txid", network = ALGORAND_MAINNET, account = me, hash = txid, timestampMs = timestampMs, asset = asset, amount = BigInteger(amount),
        direction = direction, fee = fee?.let { BigInteger.valueOf(it) }, counterparty = party, status = status, confirmations = 1L, blockNumber = block,
        inputData = null, memo = null, closeTo = closeTo,
    )

    private fun detail(tx: LumioTx, usd: Double? = null, fee: String? = tx.fee?.let { "0.001 ALGO" }) = TxDetail(
        tx = tx, usd = usd, comment = null, chain = "Algorand", feeText = fee, explorerUrl = "https://lora.algokit.io/mainnet/transaction/$txid",
        flags = emptyList(),
    )

    /** 7 Dec 2026 in UTC, at [hours]:[minutes]. */
    private fun at(hours: Int, minutes: Int) = 1_796_601_600_000L + (hours * 60L + minutes) * 60_000L

    private val sent = detail(tx(TxDirection.OUT, "18250750000", usdc, at(14, 2)), usd = 18_250.75)
    private val received = detail(tx(TxDirection.IN, "5000000000", unnamed, at(14, 30), fee = null, party = "IJBEEQSC" + "A".repeat(44) + "K4WCG4", block = 47_811_901L))
    private val notSent = detail(tx(TxDirection.OUT, "250000000", ALGO_ASSET, at(9, 12), status = TxStatus.FAILED, fee = null, block = null))
    private val optIn = detail(tx(TxDirection.SELF, "0", usdc, at(12, 2), party = null, block = 47_810_115L))
    private val pending = detail(tx(TxDirection.OUT, "1234567654321", ALGO_ASSET, at(14, 2), status = TxStatus.PENDING, fee = null, block = null), usd = 228_395.02)
        .copy(attempt = PendingAttempt(number = 1, attempts = 1, maxFee = "0.001 ALGO", gwei = null, sendId = "the-send"))
    private val closed = detail(tx(TxDirection.OUT, "250000000", ALGO_ASSET, at(14, 2), closeTo = "IJBEEQSC" + "C".repeat(44) + "K4WCG4"), usd = 46.25)

    @Composable
    private fun page(detail: TxDetail) = TransactionDetailScreen(
        detail = detail,
        accountNames = mapOf(addressKeyOf(me) to "PulsarNova #5"),
        // The pending frame's recipient is not in the address book.
        book = if (detail.attempt != null) emptyList() else listOf(AddressBookEntry(id = "lena", address = lena, name = "Lena Park", label = null)),
        backLabel = "Activity",
        showBalance = true,
        onAddress = {},
        onExplorer = {},
        onBack = {},
        onLock = {},
        zone = ZoneOffset.UTC,
    )

    private fun shot(name: String, detail: TxDetail, narrow: Boolean = false, end: Boolean = false) = compose.lumioSnapshot(
        name = name,
        frame = if (narrow) NARROW else null,
        fontScale = if (narrow) 1.3f else 1f,
        beforeCapture = {
            if (end) {
                repeat(4) { onRoot().performTouchInput { swipeUp() } }
                mainClock.advanceTimeBy(SETTLE_MS)
            }
        },
    ) { page(detail) }

    @Test fun sent() = shot("algorand_transaction_sent", sent)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun sentLight() = shot("algorand_transaction_sent_light", sent)
    @Test fun sentNarrow() = shot("algorand_transaction_sent_360_font_1_3", sent, narrow = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun sentNarrowLight() = shot("algorand_transaction_sent_360_font_1_3_light", sent, narrow = true)
    @Test fun sentNarrowEnd() = shot("algorand_transaction_sent_360_font_1_3_end", sent, narrow = true, end = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun sentNarrowEndLight() = shot("algorand_transaction_sent_360_font_1_3_end_light", sent, narrow = true, end = true)

    @Test fun received() = shot("algorand_transaction_received", received)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun receivedLight() = shot("algorand_transaction_received_light", received)
    @Test fun receivedNarrow() = shot("algorand_transaction_received_360_font_1_3", received, narrow = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun receivedNarrowLight() = shot("algorand_transaction_received_360_font_1_3_light", received, narrow = true)
    @Test fun receivedNarrowEnd() = shot("algorand_transaction_received_360_font_1_3_end", received, narrow = true, end = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun receivedNarrowEndLight() = shot("algorand_transaction_received_360_font_1_3_end_light", received, narrow = true, end = true)

    @Test fun notSent() = shot("algorand_transaction_not_sent", notSent)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun notSentLight() = shot("algorand_transaction_not_sent_light", notSent)
    @Test fun notSentNarrow() = shot("algorand_transaction_not_sent_360_font_1_3", notSent, narrow = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun notSentNarrowLight() = shot("algorand_transaction_not_sent_360_font_1_3_light", notSent, narrow = true)
    @Test fun notSentNarrowEnd() = shot("algorand_transaction_not_sent_360_font_1_3_end", notSent, narrow = true, end = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun notSentNarrowEndLight() = shot("algorand_transaction_not_sent_360_font_1_3_end_light", notSent, narrow = true, end = true)

    @Test fun optIn() = shot("algorand_transaction_opt_in", optIn)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun optInLight() = shot("algorand_transaction_opt_in_light", optIn)
    @Test fun optInNarrow() = shot("algorand_transaction_opt_in_360_font_1_3", optIn, narrow = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun optInNarrowLight() = shot("algorand_transaction_opt_in_360_font_1_3_light", optIn, narrow = true)

    @Test fun pending() = shot("algorand_transaction_pending", pending)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun pendingLight() = shot("algorand_transaction_pending_light", pending)
    @Test fun pendingNarrow() = shot("algorand_transaction_pending_360_font_1_3", pending, narrow = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun pendingNarrowLight() = shot("algorand_transaction_pending_360_font_1_3_light", pending, narrow = true)
    @Test fun pendingNarrowEnd() = shot("algorand_transaction_pending_360_font_1_3_end", pending, narrow = true, end = true)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun pendingNarrowEndLight() = shot("algorand_transaction_pending_360_font_1_3_end_light", pending, narrow = true, end = true)

    @Test fun closed() = shot("algorand_transaction_closed", closed)
    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS) fun closedLight() = shot("algorand_transaction_closed_light", closed)

    private companion object {
        val NARROW = DpSize(360.dp, 800.dp)
        const val SETTLE_MS = 1_000L
    }
}
