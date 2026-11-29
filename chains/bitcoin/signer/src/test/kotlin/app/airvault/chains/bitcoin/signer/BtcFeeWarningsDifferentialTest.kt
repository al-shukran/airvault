package app.airvault.chains.bitcoin.signer

import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import org.junit.Test

/**
 * Compares [BtcFeeThresholds.warnings] with exact arithmetic on seeded random inputs over the whole range of every input, so the
 * overflow cases that no hand-written example lists are covered too. The decision is proved in islands/src/fee.rs. This test
 * checks the native call and the mapping of its bits back to [BtcWarning] against the rules.
 */
class BtcFeeWarningsDifferentialTest {
    @Test
    fun theWarningsAgreeWithExactArithmeticOnSeededRandomInputs() {
        val random = Random(1807)
        repeat(200_000) {
            val rate = random.nextInt()
            val share = random.nextInt()
            val fee = random.nextLong()
            val paid = random.nextLong()
            val vsize = random.nextLong()
            val rateWarns = vsize > 0 && BigInteger.valueOf(fee) > BigInteger.valueOf(rate.toLong()) * BigInteger.valueOf(vsize)
            val shareWarns = paid > 0 &&
                BigInteger.valueOf(fee) * BigInteger.valueOf(100) > BigInteger.valueOf(share.toLong()) * BigInteger.valueOf(paid)
            val warnings = BtcFeeThresholds(rate, share).warnings(fee, paid, vsize)
            val inputs = "rate=$rate share=$share fee=$fee paid=$paid vsize=$vsize"
            assertEquals(rateWarns, warnings.any { it is BtcWarning.HighFeeRate }, inputs)
            assertEquals(shareWarns, warnings.any { it is BtcWarning.HighFeeShare }, inputs)
        }
    }
}
