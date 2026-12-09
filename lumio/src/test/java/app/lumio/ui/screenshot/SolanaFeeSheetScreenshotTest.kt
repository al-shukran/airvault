package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.ui.send.PendingNonceRow
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SolanaFeeSheet
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Solana Network Fee sheet over the Amount page, as goldens. [solanaFeeSheet] is the sheet with no pending send. The
 * nonce_reused goldens add the Nonce section of the approved frame us-sheet-sol (design/approved/2764-2762-pending-send-and-approvals) at 411 dp at 100 %
 * and 360 dp at 130 %, in the dark theme and the light one. The sheet's head keeps today's title, fee and timing (the #2810 plan); the switch row, the line
 * under it and the spacing follow the frame. Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SolanaFeeSheetScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val recipient = "7tark5iZaRrMfGKtKy1aqpGuRgoxbE6ec7Z5Qa4Jc5xr"
    private val pending = PendingNonceRow("12.5 SOL to Lena Park · sent 14:02")

    @Composable
    private fun sheet(pending: PendingNonceRow?) {
        Box(modifier = Modifier.fillMaxSize()) {
            SendAmountPage(
                symbol = "USDC",
                toTitle = "Lena Park",
                toDetail = "Address book",
                toAddress = recipient,
                fromTitle = "Sol 0",
                fromDetail = "25,000 USDC available",
                asset = null,
                onAsset = null,
                amount = "2300",
                onAmount = {},
                amountError = null,
                leaves = null,
                onUseMax = {},
                networkName = "Solana",
                feeText = "0.000005 SOL and a priority fee",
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
            SolanaFeeSheet(
                visible = true,
                networkFee = "0.000005 SOL",
                timing = "About 1 second on Solana",
                priority = true,
                priorityFee = "0.0000206 SOL",
                onApply = {},
                onClose = {},
                pending = pending,
            )
        }
    }

    @Test
    fun solanaFeeSheet() = compose.lumioSnapshot("solana_fee_sheet") { sheet(pending = null) }

    @Test
    fun solanaFeeSheetNonceReused() = compose.lumioSnapshot("solana_fee_sheet_nonce_reused") { sheet(pending) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun solanaFeeSheetNonceReusedLight() = compose.lumioSnapshot("solana_fee_sheet_nonce_reused_light") { sheet(pending) }

    @Test
    fun solanaFeeSheetNonceReusedNarrowFont13() =
        compose.lumioSnapshot("solana_fee_sheet_nonce_reused_360_font_1_3", frame = NARROW, fontScale = 1.3f) { sheet(pending) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun solanaFeeSheetNonceReusedNarrowFont13Light() =
        compose.lumioSnapshot("solana_fee_sheet_nonce_reused_360_font_1_3_light", frame = NARROW, fontScale = 1.3f) { sheet(pending) }

    private companion object {
        val NARROW = DpSize(360.dp, 740.dp)
    }
}
