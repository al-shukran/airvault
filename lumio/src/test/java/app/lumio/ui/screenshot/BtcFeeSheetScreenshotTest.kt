package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.BTC_ASSET
import app.lumio.data.tx.SendAttempt
import app.lumio.pendingCoinsLine
import app.lumio.ui.send.PendingCoinsRow
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SendFeeRateSheet
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Bitcoin Network Fee sheet with the Coins section of the approved frame us-sheet-btc (design/approved/2764-2762-pending-send-and-approvals, #2811),
 * over the Amount page, at 411 dp at 100 % and 360 dp at 130 %, in the dark theme and the light one. The frame's data: a pending send of 0.73 BTC to
 * bc1qxy2k… sent at 14:02 at 3 sat/vB (627 sat on 209 vB), its coins picked, and the Fee Rate raised to 18 sat/vB (Fast for a suggestion of 9).
 * The sheet with no pending send is `bitcoin_advanced_sheet` (LumioCoverageScreenshotTest). Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BtcFeeSheetScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val recipient = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"

    private val pending = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = "b".repeat(64),
        plannedFee = BigInteger.valueOf(627L),
        sentAtMs = 1_765_288_920_000L,
        status = AttemptStatus.PENDING,
        chain = "bitcoin:mainnet",
        slot = AttemptSlot.Bitcoin(listOf("a".repeat(64) + ":0", "a".repeat(64) + ":1")),
        amount = BigInteger.valueOf(73_000_000L),
        asset = BTC_ASSET,
        recipient = recipient,
        feeDetail = AttemptFeeDetail.Bitcoin(209L),
        sendId = "pending-send",
    )

    @Composable
    private fun sheet() {
        Box(modifier = Modifier.fillMaxSize()) {
            SendAmountPage(
                symbol = "BTC",
                toTitle = "Not in address book",
                toDetail = "",
                toAddress = recipient,
                fromTitle = "Native SegWit",
                fromDetail = "1.2 BTC available",
                asset = null,
                onAsset = null,
                amount = "0.73",
                onAmount = {},
                amountError = null,
                leaves = null,
                onUseMax = {},
                networkName = "Bitcoin",
                feeText = "0.00003762 BTC",
                onFee = {},
                note = null,
                canReview = true,
                onReview = {},
                onChangeRecipient = {},
                backLabel = "Recipient",
                offline = null,
                onBack = {},
                onLock = {},
            )
            SendFeeRateSheet(
                visible = true,
                suggestedRate = 9.0,
                rate = 18.0,
                networkFee = "0.00003762 BTC",
                timing = "Usually 10–60 minutes for the first confirmation",
                onApply = {},
                onClose = {},
                pending = PendingCoinsRow(pendingCoinsLine(pending, notes = null, zone = ZoneOffset.UTC), minRate = 18.0),
                replace = true,
            )
        }
    }

    @Test
    fun bitcoinFeeSheetPendingCoins() = compose.lumioSnapshot("bitcoin_fee_sheet_pending_coins") { sheet() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun bitcoinFeeSheetPendingCoinsLight() = compose.lumioSnapshot("bitcoin_fee_sheet_pending_coins_light") { sheet() }

    @Test
    fun bitcoinFeeSheetPendingCoinsNarrowFont13() =
        compose.lumioSnapshot("bitcoin_fee_sheet_pending_coins_360_font_1_3", frame = NARROW, fontScale = 1.3f) { sheet() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun bitcoinFeeSheetPendingCoinsNarrowFont13Light() =
        compose.lumioSnapshot("bitcoin_fee_sheet_pending_coins_360_font_1_3_light", frame = NARROW, fontScale = 1.3f) { sheet() }

    private companion object {
        val NARROW = DpSize(360.dp, 740.dp)
    }
}
