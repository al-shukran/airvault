package app.lensly.core.registry

import java.math.BigInteger
import kotlin.test.assertEquals
import org.junit.Test

class StepCallTest {
    @Test
    fun aDeadlineInTheClockRangeIsShownAsADate() {
        assertEquals("2027-01-15 08:00:00 UTC", untilText(BigInteger.valueOf(1_800_000_000L)))
    }

    @Test
    fun aDeadlineShowsItsSecondsSoTheShownTimeIsTheSignedOne() {
        assertEquals("2027-01-15 08:00:59 UTC", untilText(BigInteger.valueOf(1_800_000_059L)))
    }

    @Test
    fun aDeadlineBeyondTheClockRangeIsShownAsTheRawNumberNotAsATruncatedDate() {
        // 2^64 + 1,800,000,000: truncating it to a Long would show 2027-01-15 08:00:00 UTC, a date the word does not name.
        val huge = BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(1_800_000_000L))

        assertEquals("$huge (not a date)", untilText(huge))
    }

    @Test
    fun theLastSecondTheFormatterWritesIsShownAsADate() {
        assertEquals("+999999999-12-31 23:59:59 UTC", untilText(BigInteger.valueOf(31_556_889_832_780_799L)))
    }

    @Test
    fun aSecondPastTheFormatterRangeIsShownAsTheRawNumberNotAsAnError() {
        assertEquals("31556889832780800 (not a date)", untilText(BigInteger.valueOf(31_556_889_832_780_800L)))
    }

    @Test
    fun aNegativeAmountKeepsItsLeadingMinusOutsideTheGroups() {
        // Before #2344 the minus took a group of its own: -123456 read as -,123,456.
        assertEquals("-123", groupDigits("-123"))
        assertEquals("-123,456", groupDigits("-123456"))
        assertEquals("-1,234.5", groupDigits("-1234.5"))
    }

    @Test
    fun aNonNegativeAmountGroupsItsWholePartByThreesAsBefore() {
        assertEquals("0", groupDigits("0"))
        assertEquals("123", groupDigits("123"))
        assertEquals("1,234", groupDigits("1234"))
        assertEquals("1,234,567.89", groupDigits("1234567.89"))
    }
}
