package app.airvault.core.model

import java.math.BigDecimal
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * [decimalText] is the amount text islands/lean/Amounts.lean proves. These tests pin that moving to it changed no text a review shows: it
 * writes exactly what the BigDecimal form it replaced wrote, for every number of places a review uses and amounts of every size and sign.
 */
class DecimalTextTest {
    private fun bigDecimalText(units: BigInteger, decimals: Int): String =
        BigDecimal(units).movePointLeft(decimals).setScale(decimals).toPlainString()

    @Test
    fun theTextIsTheOneTheBigDecimalFormWrote() {
        val random = Random(656)
        repeat(20_000) {
            val units = BigInteger(random.nextInt(1, 260), java.util.Random(random.nextLong())).let { if (random.nextBoolean()) it.negate() else it }
            val decimals = random.nextInt(0, 40)
            assertEquals(bigDecimalText(units, decimals), decimalText(units, decimals), "$units at $decimals places")
        }
    }

    @Test
    fun edgeAmountsKeepTheirText() {
        assertEquals("1.50000000", decimalText(BigInteger.valueOf(150_000_000), 8))
        assertEquals("0.00000001", decimalText(BigInteger.ONE, 8))
        assertEquals("0.00000000", decimalText(BigInteger.ZERO, 8))
        assertEquals("-0.05", decimalText(BigInteger.valueOf(-5), 2))
        assertEquals("21000000.00000000", decimalText(BigInteger.valueOf(2_100_000_000_000_000), 8))
        assertEquals("7", decimalText(BigInteger.valueOf(7), 0))
        assertEquals("1.000000 ALGO", DisplayValue.Amount(BigInteger.valueOf(1_000_000), 6, "ALGO").text())
    }

    @Test
    fun negativePlacesAreRefused() {
        assertFailsWith<IllegalArgumentException> { decimalText(BigInteger.ONE, -1) }
    }
}
