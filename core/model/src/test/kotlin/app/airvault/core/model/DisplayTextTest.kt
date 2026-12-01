package app.airvault.core.model

import java.math.BigInteger
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [unsignedText], [unsignedBig] and [boolText] are the display functions that unsigned and boolean review text goes through. These tests
 * pin that they write exactly what `toString()` wrote before, for the edge values and for 20,000 seeded values of each width.
 */
class DisplayTextTest {
    private val longs: List<ULong> = listOf(0UL, 1UL, Long.MAX_VALUE.toULong(), 1UL shl 63, ULong.MAX_VALUE) +
        Random(656).let { random -> List(20_000) { random.nextLong().toULong() } }

    private val ints: List<UInt> = listOf(0U, 1U, Int.MAX_VALUE.toUInt(), 1U shl 31, UInt.MAX_VALUE) +
        Random(656).let { random -> List(20_000) { random.nextInt().toUInt() } }

    @Test
    fun unsignedLongTextIsTheToStringText() {
        for (value in longs) assertEquals("$value", value.toString(), unsignedText(value))
    }

    @Test
    fun unsignedIntTextIsTheToStringText() {
        for (value in ints) assertEquals("$value", value.toString(), unsignedText(value))
    }

    @Test
    fun unsignedBigIsTheToStringTextAsAnInteger() {
        for (value in longs) assertEquals("$value", BigInteger(value.toString()), unsignedBig(value))
    }

    @Test
    fun boolTextIsTrueOrFalse() {
        assertEquals("true", boolText(true))
        assertEquals("false", boolText(false))
    }
}
