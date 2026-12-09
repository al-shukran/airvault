package app.lumio.send.cancel

import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.ui.send.FeeStop
import app.lumio.ui.send.fieldsFor
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
}
