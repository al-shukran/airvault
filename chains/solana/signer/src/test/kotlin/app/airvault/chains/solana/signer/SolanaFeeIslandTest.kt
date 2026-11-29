package app.airvault.chains.solana.signer

import app.airvault.core.islands.Islands
import kotlin.test.assertEquals
import org.junit.Test

/** The Solana fees are computed by the island (islands/src/solana_fee.rs). A u64 above Long.MAX_VALUE travels as a negative Long. */
class SolanaFeeIslandTest {
    @Test
    fun aFeePastLongMaxValueReadsAsTheSameUnsignedValue() {
        // 1,000,000 units at 2^63 micro-lamports each is exactly 2^63 lamports, which a Long reads as negative.
        assertEquals(9_223_372_036_854_775_808uL, Islands.solanaPriorityFee(1_000_000L, Long.MIN_VALUE).toULong())
        // One signature at 5,000 lamports adds 5,000 to that.
        assertEquals(9_223_372_036_854_780_808uL, Islands.solanaMaxFee(1L, 5_000L, 1_000_000L, Long.MIN_VALUE).toULong())
    }

    @Test
    fun aFeePastULongMaxValueIsCappedAtULongMaxValue() {
        // -1 is the u64 with every bit set. 1,400,000 units at that price is far past the largest u64, so the fee is capped.
        assertEquals(ULong.MAX_VALUE, Islands.solanaPriorityFee(1_400_000L, -1L).toULong())
        assertEquals(ULong.MAX_VALUE, Islands.solanaMaxFee(1L, 5_000L, 1_400_000L, -1L).toULong())
    }

    @Test
    fun theBaseFeeIsTheSignaturesTimesTheLamportsAndDoesNotWrap() {
        assertEquals(15_000uL, Islands.solanaBaseFee(3L, 5_000L).toULong())
        // Two signatures at Long.MAX_VALUE lamports is 2^64 - 2, just under the largest u64.
        assertEquals(18_446_744_073_709_551_614uL, Islands.solanaBaseFee(2L, Long.MAX_VALUE).toULong())
        // Three is past the largest u64, so the fee is capped.
        assertEquals(ULong.MAX_VALUE, Islands.solanaBaseFee(3L, Long.MAX_VALUE).toULong())
    }
}
