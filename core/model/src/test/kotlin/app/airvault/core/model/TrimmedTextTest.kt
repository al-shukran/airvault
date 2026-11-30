package app.airvault.core.model

import java.math.BigDecimal
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * [trimmedText] is the trimmed amount text islands/lean/Amounts.lean proves. These tests pin that moving the three forms it replaced to it
 * changed no text: it writes exactly what each old form wrote, for every number of places and amounts of every size, sign and count of
 * trailing zeros.
 */
class TrimmedTextTest {
    /** The form [trimmedAmount] wrote, and the Solana amount text wrote, before they moved to [trimmedText]. */
    private fun bigDecimalTrimmed(units: BigInteger, decimals: Int): String =
        BigDecimal(units).movePointLeft(decimals).stripTrailingZeros().toPlainString()

    /** The form `Amounts.format` wrote before it moved to [trimmedText]. */
    private fun amountsFormat(wei: BigInteger, decimals: Int): String {
        require(wei.signum() >= 0) { "amount must not be negative" }
        require(decimals >= 0) { "decimals must not be negative" }
        val (whole, fraction) = wei.divideAndRemainder(BigInteger.TEN.pow(decimals))
        if (fraction.signum() == 0) return whole.toString()
        val digits = fraction.toString().padStart(decimals, '0').trimEnd('0')
        return "$whole.$digits"
    }

    /** An amount of up to 260 bits of either sign, often ending in zeros, as the amounts a review shows. */
    private fun randomAmount(random: Random): BigInteger {
        val digits = BigInteger(random.nextInt(1, 260), java.util.Random(random.nextLong()))
        val units = digits.multiply(BigInteger.TEN.pow(random.nextInt(0, 40)))
        return if (random.nextBoolean()) units.negate() else units
    }

    @Test
    fun theTextIsTheOneTheBigDecimalFormWrote() {
        val random = Random(656)
        repeat(20_000) {
            val units = randomAmount(random)
            val decimals = random.nextInt(0, 40)
            assertEquals(bigDecimalTrimmed(units, decimals), trimmedText(units, decimals), "$units at $decimals places")
        }
    }

    @Test
    fun theTextIsTheOneAmountsFormatWrote() {
        val random = Random(656)
        repeat(20_000) {
            val wei = randomAmount(random).abs()
            val decimals = random.nextInt(0, 40)
            assertEquals(amountsFormat(wei, decimals), trimmedText(wei, decimals), "$wei at $decimals places")
        }
    }

    @Test
    fun theTextIsTheOneTheSolanaFormWrote() {
        val random = Random(656)
        repeat(20_000) {
            // A u64 count, often ending in zeros, as a lamport or token amount is.
            val shift = random.nextInt(0, 19)
            val lamports = BigInteger(64, java.util.Random(random.nextLong())).divide(BigInteger.TEN.pow(shift))
                .multiply(BigInteger.TEN.pow(shift)).toString().toULong()
            val decimals = random.nextInt(0, 40)
            assertEquals(
                BigDecimal(lamports.toString()).movePointLeft(decimals).stripTrailingZeros().toPlainString(),
                trimmedText(BigInteger(lamports.toString()), decimals),
                "$lamports at $decimals places",
            )
        }
    }

    @Test
    fun edgeAmountsKeepTheirText() {
        assertEquals("0.4", trimmedText(BigInteger.valueOf(400_000), 6))
        assertEquals("1", trimmedText(BigInteger.valueOf(1_000_000), 6))
        assertEquals("1.5", trimmedText(BigInteger.valueOf(1_500_000), 6))
        assertEquals("1.00005", trimmedText(BigInteger.valueOf(1_000_050), 6))
        assertEquals("0", trimmedText(BigInteger.ZERO, 6))
        assertEquals("0.000000000000000001", trimmedText(BigInteger.ONE, 18))
        assertEquals("-0.4", trimmedText(BigInteger.valueOf(-400_000), 6))
        assertEquals("-0.05", trimmedText(BigInteger.valueOf(-5), 2))
        assertEquals("1500", trimmedText(BigInteger.valueOf(1_500), 0))
        assertEquals("21000000", trimmedText(BigInteger.valueOf(2_100_000_000_000_000), 8))
        assertEquals("1", trimmedText(BigInteger.valueOf(1_000_000_000), 9))
    }

    @Test
    fun negativePlacesAreRefused() {
        assertFailsWith<IllegalArgumentException> { trimmedText(BigInteger.ONE, -1) }
    }
}
