package app.lensly.core.registry

import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Test

/** Two addresses that share their first two and last two groups of 4, so a short address names both. */
private const val LOOK_A = "0x1593d39800000000000000000000000000003ea2"
private const val LOOK_B = "0x1593d39811111111111111111111111111113ea2"

/** A call on Ethereum from [SIGNER], reading names from [registry]. */
private fun callOn(registry: Registry = STEP_REGISTRY): StepCall =
    StepCall(registry, registry.network(1)!!, WETH, SIGNER, BigInteger.ZERO, emptyList())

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

    @Test
    fun twoAccountsThatShareTheEndsOfTheirAddressHaveDifferentNames() {
        val call = callOn()

        assertNotEquals(call.who(LOOK_A), call.who(LOOK_B))
        assertNotEquals(call.recipientName(LOOK_A), call.recipientName(LOOK_B))
        assertNotEquals(call.destination(LOOK_A), call.destination(LOOK_B))
        assertNotEquals(UniversalRouterSteps.spenderName(call, LOOK_A), UniversalRouterSteps.spenderName(call, LOOK_B))
        assertEquals(fullAddress(LOOK_A), call.who(LOOK_A))
    }

    @Test
    fun twoUnregisteredTokensThatShareTheEndsOfTheirAddressHaveDifferentNamesAndAmounts() {
        val call = callOn()

        assertNotEquals(call.symbolOf(LOOK_A), call.symbolOf(LOOK_B))
        assertNotEquals(call.amount(BigInteger.TEN, LOOK_A), call.amount(BigInteger.TEN, LOOK_B))
        assertEquals("10 base units of ${fullAddress(LOOK_A)}", call.amount(BigInteger.TEN, LOOK_A))
    }

    @Test
    fun aSymbolThatAnotherTokenOrTheNativeCoinAlsoHasNamesTheTokenByItsAddress() {
        val network = STEP_REGISTRY.network(1)!!
        val registry = Registry(
            listOf(network),
            listOf(
                TokenEntry(1, USDC, "USDC", "USD Coin", 6),
                TokenEntry(1, LOOK_A, "usdc", "Another coin", 6),
                TokenEntry(1, LOOK_B, "ETH", "Not the native coin", 18),
                TokenEntry(1, USDT, "USDT", "Tether USD", 6),
            ),
        )
        val call = callOn(registry)

        assertEquals(fullAddress(USDC), call.symbolOf(USDC))
        assertEquals(fullAddress(LOOK_A), call.symbolOf(LOOK_A))
        assertEquals(fullAddress(LOOK_B), call.symbolOf(LOOK_B))
        assertEquals("USDT", call.symbolOf(USDT))
        assertEquals("ETH", call.symbolOf(NATIVE_COIN))
        assertEquals("1 ${fullAddress(USDC)}", call.amount(BigInteger.valueOf(1_000_000), USDC))
    }
}
