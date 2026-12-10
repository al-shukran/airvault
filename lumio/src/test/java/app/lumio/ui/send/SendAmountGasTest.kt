package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.EvmAmountFee
import app.lumio.EvmFeeSheet
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSend
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendPreparation
import app.lumio.pair.PairFixtures
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Amount step of an EVM send whose gas could not be estimated (#1927): the Network Fee row asks for a gas limit, a note says why, Review stays
 * off, and the fee sheet opens by itself once with Advanced open and the suggested gas limit filled in. Only a valid gas limit applied in the sheet
 * prepares the send. With an estimate, nothing is asked.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class SendAmountGasTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val chain = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")

    /** The reads of a native send of 0.25 MON from a balance of 12.5 MON, at a fee cap of 52 gwei and a priority fee of 2 gwei. */
    private fun sendAt(gasLimit: Long) = PreparedSend(
        chain = chain,
        index = 0,
        from = AccountAddresses.addressAt(HdWallet(PairFixtures.seed).accountXpub(), 0),
        to = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
        valueWei = BigInteger.valueOf(25).multiply(BigInteger.TEN.pow(16)),
        nonce = 7,
        gasLimit = BigInteger.valueOf(gasLimit),
        maxFeePerGas = BigInteger.valueOf(52_000_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L),
        balanceWei = BigInteger.valueOf(125).multiply(BigInteger.TEN.pow(17)),
    )

    private val noEstimate = SendPreparation.NeedsGasLimit(sendAt(EvmSend.SUGGESTED_NATIVE_GAS))

    private val amountNote =
        "Gas could not be estimated, so Lumio will not guess a limit. Set Gas Limit opens with 100,000 gas, a starting point you can change. Unused gas is refunded."

    @Test
    fun withoutAnEstimateTheFeeRowAsksForAGasLimit() {
        val fee = EvmAmountFee()
        fee.onPrepared(noEstimate)
        compose.setContent { ClearAirTheme { AmountStep(fee) } }

        compose.onNodeWithText(SET_GAS_LIMIT).assertExists()
        compose.onNodeWithText(amountNote).assertExists()
        review().assertIsNotEnabled()
        assertNull(fee.edited)
        // The sheet opened by itself, on Advanced, with the suggested gas limit and its note.
        assertTrue(fee.sheetOpen)
        compose.onNodeWithText("Gas Limit").assertExists()
        gasLimitField("100000").assertExists()
        compose.onNodeWithText(NO_ESTIMATE_SHEET_NOTE).assertExists()

        // Once: closed, and read again with no estimate, it stays closed; the row opens it.
        closeSheet()
        fee.onPrepared(noEstimate)
        compose.waitForIdle()
        assertFalse(fee.sheetOpen)
        compose.onNodeWithText(SET_GAS_LIMIT).assertExists()
    }

    @Test
    fun applyingAGasLimitPreparesTheSend() {
        val fee = EvmAmountFee()
        fee.onPrepared(noEstimate)
        compose.setContent { ClearAirTheme { AmountStep(fee) } }

        gasLimitField("100000").performTextReplacement("120000")
        closeSheet()

        assertEquals(BigInteger.valueOf(120_000L), fee.edited?.gasLimit)
        compose.onNodeWithText("Up to 0.00624 MON").assertExists()
        compose.onNodeWithText(SET_GAS_LIMIT).assertDoesNotExist()
        compose.onNodeWithText(amountNote).assertDoesNotExist()
        review().assertIsEnabled()
    }

    @Test
    fun aRefusedGasLimitLeavesTheSendUnprepared() {
        val fee = EvmAmountFee()
        fee.onPrepared(noEstimate)
        compose.setContent { ClearAirTheme { AmountStep(fee) } }

        for (typed in listOf("", "20999", "1.5")) {
            fee.sheetOpen = true
            compose.waitForIdle()
            // The sheet opens again on the suggested gas limit, since nothing was applied.
            gasLimitField("100000").performTextReplacement(typed)
            closeSheet()
            assertNull(typed, fee.edited)
            compose.onNodeWithText(SET_GAS_LIMIT).assertExists()
            review().assertIsNotEnabled()
        }
    }

    @Test
    fun withAnEstimateNothingIsAsked() {
        val fee = EvmAmountFee()
        fee.onPrepared(SendPreparation.Ready(sendAt(31_500)))
        compose.setContent { ClearAirTheme { AmountStep(fee) } }

        assertFalse(fee.sheetOpen)
        compose.onNodeWithText(SET_GAS_LIMIT).assertDoesNotExist()
        compose.onNodeWithText(amountNote).assertDoesNotExist()
        compose.onNodeWithText(NO_ESTIMATE_SHEET_NOTE).assertDoesNotExist()
        compose.onNodeWithText("Up to 0.001638 MON").assertExists()
        review().assertIsEnabled()
    }

    private fun review() = compose.onNodeWithText("Review")

    /** The Gas Limit field, by the value it shows. */
    private fun gasLimitField(value: String) = compose.onNode(hasSetTextAction() and hasText(value))

    /** Closes the sheet as Back does: the sheet applies a valid edit and closes. */
    private fun closeSheet() {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** The Amount step as the EVM send route wires it: the page reads the fee, and the sheet edits it. */
    @Composable
    private fun AmountStep(fee: EvmAmountFee) {
        Box(modifier = Modifier.fillMaxSize()) {
            SendAmountPage(
                symbol = "MON",
                toTitle = "FelixStone",
                toDetail = "Your account",
                toAddress = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
                fromTitle = "PulsarNova",
                fromDetail = "12.5 MON available",
                asset = null,
                onAsset = null,
                amount = "0.25",
                onAmount = {},
                amountError = null,
                leaves = null,
                onUseMax = null,
                networkName = chain.name,
                feeText = fee.feeText,
                onFee = { fee.sheetOpen = true },
                note = null,
                feeAlert = fee.feeAlert,
                canReview = fee.edited != null,
                onReview = {},
                onChangeRecipient = {},
                backLabel = "Recipient",
                offline = null,
                onBack = {},
                onLock = {},
            )
            EvmFeeSheet(fee = fee, timing = "Arrives in about 1 second on Monad Testnet", attempts = emptyList())
        }
    }
}
