package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lumio.btcRows
import app.lumio.chosenRateText
import app.lumio.effectiveRateText
import app.lumio.pair.PairFixtures
import app.lumio.ui.send.SummaryRow
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The review's Effective Rate row (issue #1925): it shows exactly when a remainder too small to pay out as change went to the fee, with the rate the
 * send really pays, rounded up to one decimal, and the reason as its note.
 */
class BtcEffectiveRateTest {
    private val account = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val other = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
    private val coin = BtcCoin(BtcFixtures.funding(account, 0, 0, 100_000, salt = 1), 0, 0, 0)
    private val spendable = plainSpendable(listOf(coin))

    private fun plainSpendable(coins: List<BtcCoin>): BtcSpendable =
        BtcSpendable(coins, nextChangeIndex = 0, states = coins.associate { (it.previous.txid.toString() to it.vout) to OrdState.PLAIN })

    private fun rowsOf(plan: BtcSendPlan): List<SummaryRow> = btcRows(plan, "Native SegWit", "m/84'/1'/0'")

    private fun effectiveRow(plan: BtcSendPlan): SummaryRow? = rowsOf(plan).singleOrNull { it.label == "Effective Rate" }

    /** The amount that leaves [remainder] sats over the fee of a send without change at [rate]: Use Max's amount less [remainder]. */
    private fun amountLeaving(remainder: Long, rate: Double): Long = BtcSend.maxAmountSats(watch, spendable, other, rate)!! - remainder

    /** The rate of [plan] worked out apart from the code under test: fee over vsize, one decimal, rounded up. */
    private fun expectedRate(plan: BtcSendPlan): String =
        BigDecimal(plan.feeSats).divide(BigDecimal(plan.vsize), 1, RoundingMode.CEILING).toPlainString() + " sat/vB"

    @Test
    fun aRemainderBelowDustShowsTheEffectiveRateAndItsReason() {
        val plan = BtcSend.plan(watch, spendable, other, amountLeaving(330, 12.0), 12.0)

        assertNull(plan.changeIndex, "the 330 sats are not paid out as change")
        assertEquals(330L, plan.droppedChangeSats)
        assertEquals(feeFor(plan.vsize, 12.0) + 330, plan.feeSats)
        val row = effectiveRow(plan)!!
        assertEquals(expectedRate(plan), row.value)
        assertEquals("You chose 12.0 sat/vB. Change of 330 sats was too small to send back, so it was added to the fee.", row.note)
        assertEquals(listOf("Amount", "Fee", "Effective Rate", "Spends"), rowsOf(plan).take(4).map { it.label }, "the row comes after Fee")
    }

    @Test
    fun aSendThatKeepsItsChangeShowsNoEffectiveRate() {
        val plan = BtcSend.plan(watch, spendable, other, 30_000, 12.0)

        assertTrue(plan.changeSats >= DUST_SATS)
        assertEquals(0L, plan.droppedChangeSats)
        assertNull(effectiveRow(plan))
    }

    @Test
    fun aSendWithNoRemainderShowsNoEffectiveRate() {
        val plan = BtcSend.plan(watch, spendable, other, amountLeaving(0, 12.0), 12.0)

        assertNull(plan.changeIndex)
        assertEquals(feeFor(plan.vsize, 12.0), plan.feeSats)
        assertEquals(0L, plan.droppedChangeSats)
        assertNull(effectiveRow(plan))
    }

    @Test
    fun useMaxShowsNoEffectiveRate() {
        val two = plainSpendable(listOf(coin, BtcCoin(BtcFixtures.funding(account, 0, 1, 37_123, salt = 2), 0, 0, 1)))
        for (rate in listOf(1.0, 2.5, 12.0, 47.3)) {
            val max = BtcSend.maxAmountSats(watch, two, other, rate)!!
            val plan = BtcSend.plan(watch, two, other, max, rate)

            assertEquals(feeFor(plan.vsize, rate), plan.feeSats, "Use Max at $rate pays the rate times the size")
            assertEquals(0L, plan.droppedChangeSats)
            assertNull(effectiveRow(plan), "no row for Use Max at $rate")
        }
    }

    @Test
    fun theShownRateIsRoundedUp() {
        // A remainder of 1 sat on a 200 vB transaction at 12 sat/vB: the real rate is 12.005.
        assertEquals(121L, effectiveRateTenths(12 * 200 + 1, 200))
        assertEquals("12.1 sat/vB", effectiveRateText(121))
        assertEquals(120L, effectiveRateTenths(12 * 200, 200), "an exact rate is not rounded")
        assertEquals("12.0 sat/vB", effectiveRateText(120))
        // Every remainder that goes to the fee shows a rate never below the real one, and less than a tenth above it.
        for (remainder in 1L..545L) {
            val plan = BtcSend.plan(watch, spendable, other, amountLeaving(remainder, 12.0), 12.0)
            assertNull(plan.changeIndex, "remainder $remainder is not paid out")
            assertEquals(remainder, plan.droppedChangeSats)
            val tenths = plan.effectiveRateTenths
            assertTrue(tenths * plan.vsize >= plan.feeSats * 10, "rate below the real one for remainder $remainder")
            assertTrue((tenths - 1) * plan.vsize < plan.feeSats * 10, "rate more than a tenth above for remainder $remainder")
            assertEquals(expectedRate(plan), effectiveRow(plan)?.value, "row for remainder $remainder")
        }
    }

    /** The note starts with the chosen rate in the row's one-decimal format, and never rounds a rate typed with more decimals (#1925). */
    @Test
    fun theNoteNamesTheChosenRate() {
        val plan = BtcSend.plan(watch, spendable, other, amountLeaving(330, 12.5), 12.5)
        assertEquals("You chose 12.5 sat/vB. Change of 330 sats was too small to send back, so it was added to the fee.", effectiveRow(plan)?.note)
        assertEquals("12.0 sat/vB", chosenRateText(12.0))
        assertEquals("1.0 sat/vB", chosenRateText(1.0))
        assertEquals("1000.0 sat/vB", chosenRateText(1000.0))
        assertEquals("2.5 sat/vB", chosenRateText(2.5))
        assertEquals("12.35 sat/vB", chosenRateText(12.35), "a rate typed with two decimals is shown as typed")
    }

    @Test
    fun theRowFollowsAnEditedRate() {
        val amount = amountLeaving(330, 12.0)
        val first = BtcSend.plan(watch, spendable, other, amount, 12.0)
        val higher = BtcSend.plan(watch, spendable, other, amount, 13.0)
        val lower = BtcSend.plan(watch, spendable, other, amount, 2.0)

        assertEquals("You chose 12.0 sat/vB. Change of 330 sats was too small to send back, so it was added to the fee.", effectiveRow(first)?.note)
        val left = 100_000 - amount - feeFor(higher.vsize, 13.0)
        assertTrue(left in 1 until 330)
        assertEquals(left, higher.droppedChangeSats)
        assertEquals("You chose 13.0 sat/vB. Change of $left sats was too small to send back, so it was added to the fee.", effectiveRow(higher)?.note)
        assertEquals(expectedRate(higher), effectiveRow(higher)?.value)
        assertTrue(lower.changeSats >= DUST_SATS, "at 2 sat/vB the change is kept")
        assertNull(effectiveRow(lower))
    }
}
