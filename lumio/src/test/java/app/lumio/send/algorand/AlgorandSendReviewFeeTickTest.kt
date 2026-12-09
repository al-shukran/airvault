package app.lumio.send.algorand

import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.provider.algorand.AlgorandFormat
import app.lumio.send.FeeCheck
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The Algorand send review needs the tick "I checked the fee." when the Network Fee is above a tenth of the ALGO balance, or, on an ALGO payment, above
 * the amount (#1895). An asset transfer is checked against the balance only, and a new plan clears the tick.
 */
class AlgorandSendReviewFeeTickTest {
    private val signer = ByteArray(32) { 7 }
    private val recipient = ByteArray(32) { 0x42 }
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = java.util.Base64.getDecoder().decode("SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="),
        lastRound = 61_000_000L,
        feePerByte = 0L,
        minFee = 1_000L,
    )
    private val balance = BigInteger.valueOf(2_000_000L)

    private fun payment(amount: Long, feePerByte: Long = 0L): AlgorandSendPlan = AlgorandSend.plan(
        ALGORAND_TESTNET, AlgorandFunds(balance, params.copy(feePerByte = feePerByte)), 0x1234_5678L, 0, signer, recipient, BigInteger.valueOf(amount),
    )

    @Test
    fun aFeeEqualToTheAmountNeedsNoTick() {
        val plan = payment(1_000L)

        assertEquals(BigInteger.valueOf(1_000L), plan.fee)
        assertNull(algorandFeeConfirm(plan, balance, null) {})
    }

    @Test
    fun aFeeAboveTheAmountOfAPaymentNeedsTheTick() {
        val confirm = algorandFeeConfirm(payment(999L), balance, null) {}!!

        assertEquals("The fee is 0.001 ALGO. That is more than the 0.000999 ALGO you send.", confirm.text)
        assertEquals(FeeCheck.TICK, confirm.tick)
        assertFalse(confirm.ticked)
    }

    @Test
    fun aFeeAboveATenthOfTheBalanceNeedsTheTick() {
        val plan = payment(1_000_000L, feePerByte = 1_000L)
        val percent = plan.fee * BigInteger.valueOf(100) / balance
        assertTrue(plan.fee * BigInteger.TEN > balance)

        val confirm = algorandFeeConfirm(plan, balance, null) {}!!

        assertEquals("The fee is ${AlgorandFormat.amount(plan.fee)}. That is $percent% of your ALGO balance.", confirm.text)
        assertNull(algorandFeeConfirm(plan, plan.fee * BigInteger.TEN, null) {}, "exactly a tenth needs no tick")
        assertTrue(algorandFeeConfirm(plan, plan.fee * BigInteger.TEN - BigInteger.ONE, null) {} != null, "one microAlgo less than that does")
    }

    @Test
    fun anAssetTransferIsCheckedAgainstTheBalanceOnly() {
        val funds = AlgorandFunds(balance, params)
        val plan = AsaSend.plan(
            ALGORAND_TESTNET, funds, 0x1234_5678L, 0, signer, recipient, 31566704UL, BigInteger.ONE, BigInteger.ONE, recipientOptedIn = true,
        )

        assertNull(algorandFeeConfirm(plan, balance, null) {}, "a fee of 1,000 microAlgos is above 1 unit of the asset, but units differ")
        assertTrue(algorandFeeConfirm(plan, BigInteger.valueOf(9_999L), null) {} != null)
    }

    @Test
    fun aNewPlanClearsTheTick() {
        val ticked = payment(999L)
        assertTrue(algorandFeeConfirm(ticked, balance, ticked) {}!!.ticked)

        assertFalse(algorandFeeConfirm(payment(999L), balance, ticked) {}!!.ticked)
    }
}
