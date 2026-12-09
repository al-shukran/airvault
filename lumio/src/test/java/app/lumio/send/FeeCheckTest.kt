package app.lumio.send

import app.lumio.send.FeeCheck.Finding
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fee check of the send review (#1895): a fee needs the tick exactly when it is above a tenth of the native balance, or, on a native send, above the
 * amount sent. Each limit is tested at its value and one base unit above it.
 */
class FeeCheckTest {
    private val eth = BigInteger.TEN.pow(18)
    private val tenth = BigInteger.TEN.pow(17)
    private val cent = BigInteger.TEN.pow(16)
    private val evmLead = "The fee can be up to 0.1 ETH."

    @Test
    fun aFeeOfExactlyATenthOfTheBalanceNeedsNoTick() {
        assertNull(FeeCheck.check(tenth, eth, nativeAmount = null))
    }

    @Test
    fun aFeeJustAboveATenthOfTheBalanceNeedsTheTick() {
        val finding = FeeCheck.check(tenth + BigInteger.ONE, eth, nativeAmount = null)

        assertTrue(finding is Finding.AboveTenth)
        assertEquals("The fee can be up to 0.1 ETH. That is 10% of your ETH balance.", FeeCheck.warning(evmLead, finding!!, "5 USDC", "ETH"))
    }

    @Test
    fun thePercentIsRoundedDown() {
        val finding = FeeCheck.check(BigInteger("259000000000000000"), eth, nativeAmount = null) as Finding.AboveTenth

        assertEquals(BigInteger.valueOf(25), finding.percent)
    }

    @Test
    fun aFeeEqualToTheAmountNeedsNoTick() {
        assertNull(FeeCheck.check(cent, BigInteger.TEN * eth, nativeAmount = cent))
    }

    @Test
    fun aFeeAboveTheAmountOfANativeSendNeedsTheTick() {
        val finding = FeeCheck.check(cent + BigInteger.ONE, BigInteger.TEN * eth, nativeAmount = cent)

        assertEquals(Finding.AboveAmount, finding)
        assertEquals(
            "The fee can be up to 0.01 ETH. That is more than the 0.01 ETH you send.",
            FeeCheck.warning("The fee can be up to 0.01 ETH.", finding!!, "0.01 ETH", "ETH"),
        )
    }

    @Test
    fun theAmountTextWinsOnANativeSend() {
        assertEquals(Finding.AboveAmount, FeeCheck.check(tenth + BigInteger.ONE, eth, nativeAmount = cent))
    }

    @Test
    fun aTokenSendIsCheckedAgainstTheBalanceOnly() {
        // The fee is above the token amount in number, but a token send has no native amount.
        assertNull(FeeCheck.check(cent, eth, nativeAmount = null))
    }

    @Test
    fun theAlgorandRuleHasTheSameLimits() {
        val balance = BigInteger.valueOf(10_000_000L)
        val tenthAlgo = BigInteger.valueOf(1_000_000L)
        assertNull(FeeCheck.check(tenthAlgo, balance, nativeAmount = null))
        val above = FeeCheck.check(tenthAlgo + BigInteger.ONE, balance, nativeAmount = null)!!
        assertEquals("The fee is 1.000001 ALGO. That is 10% of your ALGO balance.", FeeCheck.warning("The fee is 1.000001 ALGO.", above, "5 ALGO", "ALGO"))
        assertEquals(BigInteger.valueOf(25), (FeeCheck.check(BigInteger.valueOf(2_590_000L), balance, null) as Finding.AboveTenth).percent)
        val amount = BigInteger.valueOf(1_000L)
        assertNull(FeeCheck.check(amount, balance, nativeAmount = amount))
        val aboveAmount = FeeCheck.check(amount + BigInteger.ONE, balance, nativeAmount = amount)!!
        assertEquals(
            "The fee is 0.001001 ALGO. That is more than the 0.001 ALGO you send.",
            FeeCheck.warning("The fee is 0.001001 ALGO.", aboveAmount, "0.001 ALGO", "ALGO"),
        )
        assertEquals(Finding.AboveAmount, FeeCheck.check(tenthAlgo + BigInteger.ONE, balance, nativeAmount = amount))
        assertNull(FeeCheck.check(amount, balance, nativeAmount = null))
    }

    @Test
    fun aFeeOnAZeroBalanceNeedsTheTickWithoutAPercent() {
        val finding = FeeCheck.check(BigInteger.ONE, BigInteger.ZERO, nativeAmount = null) as Finding.AboveTenth

        assertNull(finding.percent)
        assertEquals("The fee is 1 ALGO. That is more than your ALGO balance.", FeeCheck.warning("The fee is 1 ALGO.", finding, "", "ALGO"))
    }
}
