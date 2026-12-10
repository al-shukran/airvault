package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.ui.send.AlgorandLeaseSheet
import app.lumio.ui.send.PendingLeaseRow
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.leaseNote
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Algorand Lease sheet (#2797 T3) over the Amount page whose Network Fee row opens it (Decision 2026-12-10, OPEN-3), with the lease of a pending
 * send chosen, as the approved frame us-sheet-algo (design/approved/2764-2762-pending-send-and-approvals) draws it: at 411 dp at 100 % and 360 dp at
 * 130 %, in the dark theme and the light one. The frame draws the sheet over the review; the build opens it from the Amount page. Recorded with
 * `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlgorandLeaseSheetScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val recipient = "IJBEEQSCK3RTYHWJ6GHBQ5MJ2NV3XUCDLW4PGY7KZFAOS6TERV2Q5XH4AM"
    private val pending = PendingLeaseRow(
        sendId = "send-1",
        line = "250 ALGO to Lena Park · sent 14:02",
        lease = "K7f2 Qm9x …",
        rounds = "47,811,340 – 47,812,340",
        note = leaseNote("47,812,340", 31),
    )

    @Composable
    private fun sheet() {
        Box(modifier = Modifier.fillMaxSize()) {
            SendAmountPage(
                symbol = "USDC",
                toTitle = "Lena Park",
                toDetail = "Address book",
                toAddress = recipient,
                fromTitle = "Algo 0",
                fromDetail = "1,250 USDC available",
                asset = "USDC",
                onAsset = {},
                amount = "47.50",
                onAmount = {},
                amountError = null,
                leaves = null,
                onUseMax = {},
                networkName = "Algorand Mainnet",
                feeText = "Shown on review",
                onFee = {},
                note = "0.2 ALGO stays reserved",
                canReview = true,
                onReview = {},
                onChangeRecipient = {},
                backLabel = "Recipient",
                offline = null,
                onBack = {},
                onLock = {},
            )
            AlgorandLeaseSheet(visible = true, pending = listOf(pending), chosen = pending.sendId, onApply = {}, onClose = {})
        }
    }

    @Test
    fun algorandLeaseSheet() = compose.lumioSnapshot("algorand_lease_sheet") { sheet() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun algorandLeaseSheetLight() = compose.lumioSnapshot("algorand_lease_sheet_light") { sheet() }

    @Test
    fun algorandLeaseSheetNarrowFont13() = compose.lumioSnapshot("algorand_lease_sheet_360_font_1_3", frame = NARROW, fontScale = 1.3f) { sheet() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun algorandLeaseSheetNarrowFont13Light() =
        compose.lumioSnapshot("algorand_lease_sheet_360_font_1_3_light", frame = NARROW, fontScale = 1.3f) { sheet() }

    private companion object {
        val NARROW = DpSize(360.dp, 740.dp)
    }
}
