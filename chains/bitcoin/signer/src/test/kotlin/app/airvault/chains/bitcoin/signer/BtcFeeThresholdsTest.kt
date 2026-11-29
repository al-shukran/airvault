package app.airvault.chains.bitcoin.signer

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class BtcFeeThresholdsTest {
    private val limits = BtcFeeThresholds(highFeeRateSatPerVb = 200, feeSharePercent = 10)

    @Test
    fun aFeeRateOnTheLimitIsNotAWarningAndOneSatAboveIsOne() {
        // 141 vbytes at 200 sat/vB is 28,200 sat exactly.
        assertEquals(emptyList(), limits.warnings(feeSats = 28_200, paidSats = 0, estimatedVsize = 141))
        assertEquals(
            listOf(BtcWarning.HighFeeRate(2_001, 200)),
            limits.warnings(feeSats = 28_201, paidSats = 0, estimatedVsize = 141),
        )
    }

    @Test
    fun aFeeShareOnTheLimitIsNotAWarningAndOneSatAboveIsOne() {
        // 10 per cent of 50,000 sat paid is 5,000 sat exactly.
        assertEquals(emptyList(), limits.warnings(feeSats = 5_000, paidSats = 50_000, estimatedVsize = 1_000))
        assertEquals(
            listOf(BtcWarning.HighFeeShare(101, 10)),
            limits.warnings(feeSats = 5_001, paidSats = 50_000, estimatedVsize = 1_000),
        )
    }

    @Test
    fun aRequestThatSendsNothingToOthersHasNoShareToCheck() {
        assertEquals(emptyList(), limits.warnings(feeSats = 1_000, paidSats = 0, estimatedVsize = 1_000))
    }

    @Test
    fun bothLimitsCanBeExceededAtOnce() {
        val warnings = limits.warnings(feeSats = 100_000, paidSats = 100_000, estimatedVsize = 100)
        assertEquals(2, warnings.size)
        assertTrue(warnings[0] is BtcWarning.HighFeeRate)
        assertTrue(warnings[1] is BtcWarning.HighFeeShare)
    }

    @Test
    fun aZeroFeeIsNeverAWarning() {
        assertEquals(emptyList(), limits.warnings(feeSats = 0, paidSats = 1, estimatedVsize = 1))
    }

    @Test
    fun aRateLimitIsCheckedWithAnyPositiveSize() {
        assertEquals(
            listOf(BtcWarning.HighFeeRate(10_000, 200)),
            limits.warnings(feeSats = 1_000, paidSats = 0, estimatedVsize = 1),
        )
    }

    @Test
    fun aRateLimitIsSkippedForAZeroSize() {
        assertEquals(emptyList(), limits.warnings(feeSats = 1_000, paidSats = 0, estimatedVsize = 0))
    }

    @Test
    fun theDefaultsAreTwoHundredSatPerVbAndATenthOfTheAmount() {
        assertEquals(BtcFeeThresholds(200, 10), BtcFeeThresholds.DEFAULT)
    }

    @Test
    fun aRateLimitOutsideOneToTenThousandIsRefused() {
        assertNull(BtcFeeThresholds.of(0, 10))
        assertNull(BtcFeeThresholds.of(10_001, 10))
        assertEquals(BtcFeeThresholds(1, 10), BtcFeeThresholds.of(1, 10))
        assertEquals(BtcFeeThresholds(10_000, 10), BtcFeeThresholds.of(10_000, 10))
    }

    @Test
    fun aShareLimitOutsideOneToOneHundredPerCentIsRefused() {
        assertNull(BtcFeeThresholds.of(200, 0))
        assertNull(BtcFeeThresholds.of(200, 101))
        assertEquals(BtcFeeThresholds(200, 1), BtcFeeThresholds.of(200, 1))
        assertEquals(BtcFeeThresholds(200, 100), BtcFeeThresholds.of(200, 100))
    }

    @Test
    fun aRateLimitTimesAHugeSizeDoesNotWrapIntoAFalseWarning() {
        // 10,000 sat/vB times 922,337,203,685,478 vbytes is past Long.MAX_VALUE, so a Long product wraps below zero. A fee of 0 is
        // not above the limit, so the review has no warning (issue #1807).
        val limits = BtcFeeThresholds(highFeeRateSatPerVb = 10_000, feeSharePercent = 10)
        assertEquals(emptyList(), limits.warnings(feeSats = 0, paidSats = 0, estimatedVsize = 922_337_203_685_478))
    }

    @Test
    fun aFeeTimesOneHundredPastLongMaxDoesNotHideAShareWarning() {
        // 92,233,720,368,547,759 sat times 100 is past Long.MAX_VALUE, so a Long product wraps below zero. That fee is far above
        // 1 per cent of the 1 sat paid, so the review warns about the share (issue #1807). That fee is above the 21 million BTC the
        // signer allows, and its share in tenths of a per cent is past Long.MAX_VALUE, so the island saturates the value shown.
        val limits = BtcFeeThresholds(highFeeRateSatPerVb = 200, feeSharePercent = 1)
        assertEquals(
            listOf(BtcWarning.HighFeeShare(Long.MAX_VALUE, 1)),
            limits.warnings(feeSats = 92_233_720_368_547_759, paidSats = 1, estimatedVsize = 0),
        )
    }
}
