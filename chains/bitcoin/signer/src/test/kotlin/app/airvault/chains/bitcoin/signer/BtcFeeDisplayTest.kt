package app.airvault.chains.bitcoin.signer

import kotlin.test.assertEquals
import org.junit.Test

/** The fee rate and the fee share a review shows are rounded up to a tenth, so the text never shows less than the real value (#658). */
class BtcFeeDisplayTest {
    private val limits = BtcFeeThresholds(highFeeRateSatPerVb = 200, feeSharePercent = 10)

    @Test
    fun aFeeShareOfTenPointZeroFourPerCentShowsAsTenPointOne() {
        // 10,040 sat of 100,000 sat paid is 10.04 per cent. That is above the 10 per cent limit, so the warning says 10.1, not 10.0.
        val warning = limits.warnings(feeSats = 10_040, paidSats = 100_000, estimatedVsize = 1_000).single()
        assertEquals("The fee is 10.1% of the amount sent to others, above your limit of 10%.", warningText(warning))
    }

    @Test
    fun aFeeRateOfTwoHundredPointZeroZeroSevenSatPerVbShowsAsTwoHundredPointOne() {
        // 28,201 sat over 141 vbytes is 200.007 sat/vB. That is above the 200 sat/vB limit, so the warning says 200.1, not 200.0.
        val warning = limits.warnings(feeSats = 28_201, paidSats = 0, estimatedVsize = 141).single()
        assertEquals("The fee rate is 200.1 sat/vB, above your limit of 200 sat/vB.", warningText(warning))
    }
}
