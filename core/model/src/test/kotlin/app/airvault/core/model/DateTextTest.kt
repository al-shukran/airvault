package app.airvault.core.model

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [dateText] at the edges of its two forms, which islands/lean/DateText.lean proves prefix-disjoint. The JDK formatter is trusted there;
 * these fixtures check what it writes at each edge, and that the last second it can write is the bound the code and the proof use.
 */
class DateTextTest {
    private fun text(seconds: Long): String = dateText(BigInteger.valueOf(seconds))

    @Test
    fun theDateIsShownToTheSecond() {
        assertEquals("1 Jan 1970, 00:00:00 UTC", text(0))
        assertEquals("1 Jan 1970, 00:00:01 UTC", text(1))
        assertEquals("17 Mar 2030, 17:46:39 UTC", text(1_899_999_999))
        assertEquals("17 Mar 2030, 17:46:40 UTC", text(1_900_000_000))
    }

    /** The bound of DateText.lean is the JDK's last writable second, LocalDateTime.MAX in UTC. */
    @Test
    fun theLastSecondTheFormatterWritesIsADate() {
        assertEquals(31_556_889_832_780_799L, LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC))
        assertEquals("31 Dec +999999999, 23:59:59 UTC", text(31_556_889_832_780_799L))
    }

    /** #2083: from the next second up to Instant.MAX the formatter throws, so the row shows the number instead. */
    @Test
    fun theSecondsAfterItAreShownAsTheirNumber() {
        assertEquals("31556889832780800 (not a date)", text(31_556_889_832_780_800L))
        assertEquals("${Instant.MAX.epochSecond} (not a date)", text(Instant.MAX.epochSecond))
        val huge = BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(1_900_000_000L))
        assertEquals("18446744075609551616 (not a date)", dateText(huge))
    }

    @Test
    fun aNegativeValueIsShownAsItsNumber() {
        assertEquals("-1 (not a date)", text(-1))
    }
}
