package app.lumio.send.cancel

import app.lumio.btc.BtcSendInput
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.send.solana.SolanaSend
import app.lumio.ui.send.FeeStop
import app.lumio.ui.send.fieldsFor
import app.lumio.ui.send.stopRate
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** The fee a cancel starts with: the network's Fast fee, raised to the least a replacement must pay (Decision 2026-12-07, #2805). */
class ReplacementFeeTest {
    private fun gwei(text: String): BigInteger = java.math.BigDecimal(text).movePointRight(9).toBigIntegerExact()

    private fun attempt(cap: BigInteger, tip: BigInteger, legacy: Boolean = false, index: Int = 0): SendAttempt = SendAttempt(
        index = index,
        kind = AttemptKind.SEND,
        txid = "0x" + "1".repeat(64),
        plannedFee = cap * BigInteger.valueOf(21_000),
        sentAtMs = 0L,
        status = AttemptStatus.PENDING,
        chain = "EVM:1",
        slot = AttemptSlot.Evm(41),
        feeDetail = AttemptFeeDetail.Evm(tip, BigInteger.valueOf(21_000), legacy),
        maxFeePerGas = cap,
        sendId = "send",
    )

    @Test
    fun theMinimumIsTenPercentAboveRoundedUpAndAtLeastOneWeiMore() {
        assertEquals(gwei("2.64"), ReplacementFee.evmMinimum(gwei("2.4")))
        assertEquals(BigInteger.ONE, ReplacementFee.evmMinimum(BigInteger.ZERO))
        assertEquals(BigInteger.valueOf(2), ReplacementFee.evmMinimum(BigInteger.ONE))
        assertEquals(BigInteger.valueOf(11), ReplacementFee.evmMinimum(BigInteger.TEN))
        assertEquals(BigInteger.valueOf(13), ReplacementFee.evmMinimum(BigInteger.valueOf(11)))
    }

    @Test
    fun aFastFeeAboveTheMinimumIsKept() {
        val fee = ReplacementFee.evmCancelFee(EvmFee(gwei("14"), gwei("2")), listOf(attempt(gwei("2.4"), gwei("1"))))
        assertEquals(EvmFee(gwei("14"), gwei("2")), fee)
    }

    @Test
    fun aFastFeeBelowTheMinimumIsRaisedFieldByField() {
        val fee = ReplacementFee.evmCancelFee(EvmFee(gwei("2.5"), gwei("1")), listOf(attempt(gwei("2.4"), gwei("1"))))
        assertEquals(EvmFee(gwei("2.64"), gwei("1.1")), fee)
    }

    @Test
    fun aSendWithNoPriorityFeeNeedsAtLeastOneWei() {
        val fee = ReplacementFee.evmCancelFee(EvmFee(gwei("1"), BigInteger.ZERO), listOf(attempt(gwei("1"), BigInteger.ZERO)))
        assertEquals(BigInteger.ONE, fee.maxPriorityFeePerGas)
        assertEquals(gwei("1.1"), fee.maxFeePerGas)
    }

    @Test
    fun aLegacySendIsMeasuredByItsOneGasPrice() {
        val fee = ReplacementFee.evmCancelFee(EvmFee(gwei("2"), gwei("2")), listOf(attempt(gwei("3"), gwei("3"), legacy = true)))
        assertEquals(EvmFee(gwei("3.3"), gwei("3.3")), fee)
    }

    @Test
    fun everyPendingAttemptIsMetAndTheHighestFeeDecides() {
        val attempts = listOf(attempt(gwei("2.4"), gwei("1")), attempt(gwei("5"), gwei("2"), index = 1))
        assertEquals(EvmFee(gwei("5.5"), gwei("2.2")), ReplacementFee.evmMinimum(attempts))
        assertEquals(EvmFee(gwei("5.5"), gwei("2.2")), ReplacementFee.evmCancelFee(EvmFee(gwei("3"), gwei("1")), attempts))
    }

    @Test
    fun theFeeCapIsNeverBelowThePriorityFee() {
        val fee = ReplacementFee.evmCancelFee(EvmFee(gwei("1"), gwei("1")), listOf(attempt(gwei("1"), gwei("1"))))
        assertEquals(EvmFee(gwei("1.1"), gwei("1.1")), fee)
        val raisedTip = ReplacementFee.evmCancelFee(EvmFee(gwei("1.2"), gwei("1.2")), listOf(attempt(gwei("1.2"), gwei("0.5"))))
        assertEquals(EvmFee(gwei("1.32"), gwei("1.2")), raisedTip)
    }

    @Test
    fun anAttemptWithoutItsFeeTermsShowsNoMinimum() {
        val bare = attempt(gwei("2"), gwei("1")).copy(maxFeePerGas = null)
        assertFailsWith<IllegalArgumentException> { ReplacementFee.evmMinimum(listOf(bare)) }
        assertFailsWith<IllegalArgumentException> { ReplacementFee.evmMinimum(emptyList()) }
    }

    @Test
    fun theFastFeeIsTheFeeSheetsFastStop() {
        val chain = EvmChain(1L, "Ethereum", "ETH", 18, false, null)
        val suggested = PreparedSend(
            chain, 0, "0x9858EfFD232B4033E47d90003D41EC34EcaEda94", "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2", BigInteger.ONE, 7, BigInteger.valueOf(21_000), gwei("12.5"), gwei("1.25"), BigInteger.TEN,
        )
        val sheet = fieldsFor(suggested, FeeStop.Fast)
        val fast = ReplacementFee.evmFast(EvmFee(suggested.maxFeePerGas, suggested.maxPriorityFeePerGas))
        assertEquals(sheet.maxFeeGwei, EvmAdvanced.gwei(fast.maxFeePerGas))
        assertEquals(sheet.maxPriorityGwei, EvmAdvanced.gwei(fast.maxPriorityFeePerGas))
    }

    private fun btc(feeSats: Long, vsize: Long, index: Int = 0): SendAttempt = SendAttempt(
        index = index,
        kind = AttemptKind.SEND,
        txid = index.toString().repeat(64),
        plannedFee = BigInteger.valueOf(feeSats),
        sentAtMs = 0L,
        status = AttemptStatus.PENDING,
        chain = "BTC:mainnet",
        slot = AttemptSlot.Bitcoin(listOf("a".repeat(64) + ":0")),
        feeDetail = AttemptFeeDetail.Bitcoin(vsize),
        sendId = "send",
    )

    @Test
    fun aBitcoinFastRateAboveTheMinimumIsKept() {
        // Send 627 sat at 209 vB (3 sat/vB); cancel 178 vB at the Fast 22 sat/vB pays 3,916 sat.
        val rate = checkNotNull(ReplacementFee.bitcoinCancelRate(22.0, listOf(btc(627, 209)), 178))
        assertEquals(22.0, rate)
        assertEquals(3_916L, (rate * 178).toLong())
    }

    @Test
    fun aBitcoinFastRateBelowTheMinimumIsRaisedToTheLeastWholeRate() {
        val attempts = listOf(btc(627, 209))
        assertEquals(627L + 178L, ReplacementFee.bitcoinMinimumFee(attempts, 178))
        // 805 sat over 178 vB is 4.52 sat/vB, so 5 sat/vB (890 sat) is the least whole rate that pays it, and it is above the send's 3 sat/vB.
        assertEquals(5.0, ReplacementFee.bitcoinCancelRate(3.0, attempts, 178))
    }

    @Test
    fun theBitcoinMinimumIsAcceptedExactlyAndOneSatBelowIsNot() {
        // Send 600 sat at 200 vB; a cancel of 100 vB needs 600 + 100 = 700 sat, exactly 7 sat/vB.
        val attempts = listOf(btc(600, 200))
        assertEquals(700L, ReplacementFee.bitcoinMinimumFee(attempts, 100))
        assertEquals(7.0, ReplacementFee.bitcoinCancelRate(7.0, attempts, 100), "a rate paying exactly the minimum is kept")
        assertEquals(7.0, ReplacementFee.bitcoinCancelRate(6.99, attempts, 100), "a rate one sat below the minimum is raised")
        assertEquals(7.0, ReplacementFee.bitcoinCancelRate(6.0, attempts, 100))
    }

    @Test
    fun theBitcoinRateMustBeAboveTheSendsRateNotEqualToIt() {
        // Send 1,000 sat at 100 vB (10 sat/vB); a cancel of 200 vB at that same rate pays 2,000 sat, which is not above it, so 2,001 is the least.
        assertEquals(2_001L, ReplacementFee.bitcoinMinimumFee(listOf(btc(1_000, 100)), 200))
        assertEquals(11.0, ReplacementFee.bitcoinCancelRate(10.0, listOf(btc(1_000, 100)), 200))
    }

    @Test
    fun twoAttemptsOfOneSendArePaidAboveTheHigherNotTheirSum() {
        // Any two attempts of one send spend a coin in common, so a pool holds only one of them (PR #3244 review): the cancel beats the higher fee.
        val attempts = listOf(btc(627, 209), btc(1_200, 209, index = 1))
        assertEquals(1_200L + 178L, ReplacementFee.bitcoinMinimumFee(attempts, 178))
        // 1,378 sat over 178 vB is 7.74 sat/vB, so 8.
        assertEquals(8.0, ReplacementFee.bitcoinCancelRate(3.0, attempts, 178))
    }

    @Test
    fun theBitcoinRateRuleIsMetForTheHighestRateAttempt() {
        // A small attempt at 50 sat/vB: the higher fee plus 1 sat/vB (1,000 + 100 = 1,100) is below 50 sat/vB over 100 vB (5,000), so the rate rule decides.
        assertEquals(5_001L, ReplacementFee.bitcoinMinimumFee(listOf(btc(1_000, 200), btc(500, 10, index = 1)), 100))
    }

    @Test
    fun aBitcoinAttemptWithoutItsSizeShowsNoMinimum() {
        assertFailsWith<IllegalArgumentException> { ReplacementFee.bitcoinMinimumFee(listOf(btc(627, 209).copy(feeDetail = null)), 178) }
        assertFailsWith<IllegalArgumentException> { ReplacementFee.bitcoinMinimumFee(emptyList(), 178) }
    }

    @Test
    fun theBitcoinFastRateIsTheFeeSheetsFastStop() {
        // The caller passes the sheet's Fast stop, twice the suggestion; the cancel keeps it when it already pays the minimum.
        val fast = stopRate(11.0, FeeStop.Fast)
        assertEquals(22.0, ReplacementFee.bitcoinCancelRate(fast, listOf(btc(627, 209)), 178))
    }

    @Test
    fun aBitcoinCancelRateIsOneTheFeeFieldAccepts() {
        // Send 99,900 sat at 100 vB (999 sat/vB); a cancel of 100 vB needs 100,000 sat, exactly the field's 1,000 sat/vB.
        assertEquals(1_000.0, ReplacementFee.bitcoinCancelRate(3.0, listOf(btc(99_900, 100)), 100))
        // Send 100,000 sat at 100 vB (1,000 sat/vB): the cancel needs 1,001 sat/vB, which the field refuses, so there is no cancel rate.
        assertNull(ReplacementFee.bitcoinCancelRate(1_000.0, listOf(btc(100_000, 100)), 100))
        assertFailsWith<IllegalArgumentException> { BtcSendInput.feeRate("1001") }
        // A Fast stop above the field's limit (twice a 600 sat/vB suggestion) is lowered to 1,000.
        assertEquals(1_000.0, ReplacementFee.bitcoinCancelRate(stopRate(600.0, FeeStop.Fast), listOf(btc(627, 209)), 178))
    }

    @Test
    fun aSolanaCancelTurnsThePriorityFeeOn() {
        assertEquals(SolanaSend.sendPriorityFee(true), ReplacementFee.solanaCancelPriority())
        assertTrue(ReplacementFee.solanaCancelPriority() > 0L)
    }
}
