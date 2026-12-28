package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.evmPendingNonceLine
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.ui.send.NoncesInUse
import app.lumio.ui.send.PendingNonce
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SendFeeSheet
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The EVM Fee and Nonce sheet with a pending send, over the Amount page, as goldens: the list of nonces in use of the approved frame us-sheet-eth
 * (design/approved/2764-2762-pending-send-and-approvals, #2988), with the frame's data: PulsarNova #5, next nonce 42, a pending 1,000 USDC send to Bob at
 * nonce 41, and nonce 41 typed. At 411 dp at 100 % in the dark theme and the light one, and at 360 dp at 130 %. Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EvmFeeSheetNonceInUseScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
    private val bob = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"

    /** The suggested send: pending count 42, confirmed count 41, a fee cap of 14 gwei and a priority fee of 2 gwei, as the frame has them. */
    private val suggested = PreparedSend(
        chain = ethereum,
        index = 5,
        from = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
        to = "0x68749665FF8D2d112Fa859AA293F07A622782F38",
        valueWei = BigInteger.ZERO,
        nonce = 42,
        gasLimit = BigInteger.valueOf(46_000),
        maxFeePerGas = BigInteger.valueOf(14_000_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
        confirmedNonce = 41,
    )

    /** The pending send of the frame, sent at 14:02 UTC with a fee cap of 2.4 gwei. */
    private val pendingSend = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = "0xc11a6d32",
        plannedFee = BigInteger.valueOf(156_000_000_000_000L),
        sentAtMs = 1796652120000L,
        status = AttemptStatus.PENDING,
        chain = "EVM:Ethereum",
        slot = AttemptSlot.Evm(41),
        amount = BigInteger.valueOf(1_000_000_000L),
        asset = TxAsset(contract = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", symbol = "USDC", name = "USD Coin", decimals = 6),
        recipient = bob,
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
    )

    private val inUse = NoncesInUse("PulsarNova #5", "0x9858EfFD232B4033E47d90003D41EC34EcaEda94", listOf(PendingNonce(41, evmPendingNonceLine(pendingSend, AddressNotes(null, AddressBookEntry("bob", bob, "Bob", null)), ZoneOffset.UTC))))

    @Composable
    private fun sheet() {
        Box(modifier = Modifier.fillMaxSize()) {
            SendAmountPage(
                symbol = "USDC",
                toTitle = "Bob",
                toDetail = "Address book",
                toAddress = bob,
                fromTitle = "PulsarNova",
                fromDetail = "1 ETH available",
                asset = null,
                onAsset = null,
                amount = "1000",
                onAmount = {},
                amountError = null,
                leaves = null,
                onUseMax = {},
                networkName = "Ethereum",
                feeText = "Up to 0.000644 ETH",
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
            SendFeeSheet(
                visible = true,
                suggested = suggested,
                current = suggested.withNonce(41),
                timing = "Arrival time depends on the network and the fee.",
                initiallyAdvanced = true,
                inUse = inUse,
                onApply = {},
                onClose = {},
            )
        }
    }

    @Test
    fun ethereumFeeSheetNonceInUse() = compose.lumioSnapshot("ethereum_send_fee_sheet_nonce_in_use") { sheet() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun ethereumFeeSheetNonceInUseLight() = compose.lumioSnapshot("ethereum_send_fee_sheet_nonce_in_use_light") { sheet() }

    @Test
    fun ethereumFeeSheetNonceInUseNarrowFont13() =
        compose.lumioSnapshot("ethereum_send_fee_sheet_nonce_in_use_360_font_1_3", frame = DpSize(360.dp, 740.dp), fontScale = 1.3f) { sheet() }

    private fun PreparedSend.withNonce(nonce: Long): PreparedSend = withFees(nonce, gasLimit, maxFeePerGas, maxPriorityFeePerGas)
}
