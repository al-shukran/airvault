package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lumio.btcMayShow
import app.lumio.pair.PairFixtures
import app.lumio.spendsRowText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** Coin selection, fees, change and the owner's inputs, with no network. The vsize stub is 100 vbytes per input and 30 more with change. */
class BtcSendPlanTest {
    private val testnet4 = BtcNetwork.TESTNET4
    private val account = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val other = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)

    private fun coin(sats: Long, index: Int, salt: Int): BtcCoin =
        BtcCoin(BtcFixtures.funding(account, 0, index, sats, salt), 0, 0, index)

    private val stubVsize: (List<BtcCoin>, Boolean) -> Long = { coins, withChange -> 100L * coins.size + if (withChange) 30L else 0L }

    private fun markedCoin(sats: Long, index: Int, salt: Int): BtcCoin =
        BtcCoin(BtcFixtures.funding(account, 0, index, sats, salt), 0, 0, index, riskMarked = true)

    /** The coins of [states] with the state each is given, as the indexer's answers give them. */
    private fun spendableOf(states: Map<BtcCoin, OrdState>, nextChangeIndex: Int = 0): BtcSpendable =
        BtcSpendable(states.keys.toList(), nextChangeIndex, states = states.mapKeys { (coin, _) -> coin.previous.txid.toString() to coin.vout })

    @Test
    fun largestCoinsAreSpentFirstAndTheChangeIsPaidOut() {
        val coins = listOf(coin(10_000, 0, 1), coin(50_000, 1, 2), coin(20_000, 2, 3))
        val pick = chooseCoins(coins, amountSats = 30_000, feeRateSatPerVb = 1.0, vsizeOf = stubVsize, stateOf = ::unrecordedState)
        assertEquals(listOf(50_000L), pick.coins.map { it.valueSats })
        assertEquals(130L, pick.feeSats)
        assertEquals(19_870L, pick.changeSats)
    }

    @Test
    fun moreCoinsAreAddedUntilTheAmountAndTheFeeAreCovered() {
        val pick = chooseCoins(listOf(coin(20_000, 0, 1), coin(15_000, 1, 2)), 30_000, 1.0, stubVsize, ::unrecordedState)
        assertEquals(2, pick.coins.size)
        // Two inputs with change: 230 vbytes at 1 sat/vB.
        assertEquals(230L, pick.feeSats)
        assertEquals(4_770L, pick.changeSats)
    }

    @Test
    fun aRemainderBelowDustGoesToTheFeeAndMakesNoChange() {
        val pick = chooseCoins(listOf(coin(30_200, 0, 1)), 30_000, 1.0, stubVsize, ::unrecordedState)
        // With change the fee is 130, which leaves 70 sat, below dust. Without change the 200 left over is the fee.
        assertEquals(0L, pick.changeSats)
        assertEquals(200L, pick.feeSats)
    }

    @Test
    fun aBalanceThatDoesNotCoverTheFeeIsRefusedAndNoCoinsIsRefused() {
        assertFailsWith<IllegalArgumentException> { chooseCoins(listOf(coin(30_050, 0, 1)), 30_000, 1.0, stubVsize, ::unrecordedState) }
        assertFailsWith<IllegalArgumentException> { chooseCoins(listOf(coin(10_000, 0, 1)), 30_000, 1.0, stubVsize, ::unrecordedState) }
        assertFailsWith<IllegalArgumentException> { chooseCoins(emptyList(), 30_000, 1.0, stubVsize, ::unrecordedState) }
    }

    @Test
    fun anAmountMoreThanTheCoinsHoldIsNamedInTheFieldAndRefusedByThePlan() {
        val coins = listOf(coin(10_000, 0, 1), coin(20_000, 1, 2))
        assertEquals("More than your available 0.0003 BTC", BtcSendInput.amountError("0.00030001", 30_000L))
        assertNull(BtcSendInput.amountError("0.0003", 30_000L))
        assertNull(BtcSendInput.amountError("0.00030001", null))
        val refused = assertFailsWith<IllegalArgumentException> { chooseCoins(coins, 30_001, 1.0, stubVsize, ::unrecordedState) }
        assertEquals("More than your available 0.0003 BTC", refused.message)
    }

    @Test
    fun unmarkedCoinsAreSpentBeforeAMarkedCoinWhenTheyCoverTheAmount() {
        val marked = BtcCoin(BtcFixtures.funding(account, 0, 0, 50_000L, salt = 4), 0, 0, 0, riskMarked = true)
        val pick = chooseCoins(listOf(marked, coin(20_000, 1, 2), coin(15_000, 2, 3)), 30_000, 1.0, stubVsize, ::unrecordedState)
        assertEquals(listOf(20_000L, 15_000L), pick.coins.map { it.valueSats })
        assertFalse(pick.coins.any { it.riskMarked })
    }

    @Test
    fun aMarkedCoinIsSpentOnlyWhenTheUnmarkedCoinsDoNotCoverTheAmountAndTheFee() {
        val marked = BtcCoin(BtcFixtures.funding(account, 0, 0, 50_000L, salt = 4), 0, 0, 0, riskMarked = true)
        val pick = chooseCoins(listOf(marked, coin(10_000, 1, 2)), 30_000, 1.0, stubVsize, ::unrecordedState)
        assertEquals(listOf(10_000L, 50_000L), pick.coins.map { it.valueSats })
        assertEquals(listOf(false, true), pick.coins.map { it.riskMarked })
    }

    @Test
    fun plainCoinsAreSpentFirstThenUncheckedOnesThenMarkedOnes() {
        val marked = BtcCoin(BtcFixtures.funding(account, 0, 0, 50_000L, salt = 4), 0, 0, 0, riskMarked = true)
        val unchecked = coin(40_000, 1, 5)
        val plain = coin(20_000, 2, 6)
        fun key(c: BtcCoin) = c.previous.txid.toString() to c.vout
        val states = mapOf(key(marked) to OrdState.MARKED, key(unchecked) to OrdState.UNCHECKED, key(plain) to OrdState.PLAIN)
        val spendable = BtcSpendable(listOf(marked, unchecked, plain), nextChangeIndex = 0, states = states)

        assertEquals(listOf(20_000L), BtcSend.plan(watch, spendable, other, 10_000, 1.0).coins.map { it.valueSats })
        assertEquals(listOf(20_000L, 40_000L), BtcSend.plan(watch, spendable, other, 50_000, 1.0).coins.map { it.valueSats })
        assertEquals(listOf(20_000L, 40_000L, 50_000L), BtcSend.plan(watch, spendable, other, 70_000, 1.0).coins.map { it.valueSats })
        // The owner's own choice is taken in the same order.
        val chosen = BtcSend.plan(watch, spendable, other, 70_000, 1.0, chosen = listOf(marked, unchecked, plain))
        assertEquals(listOf(20_000L, 40_000L, 50_000L), chosen.coins.map { it.valueSats })
    }

    @Test
    fun theFeeIsTheRateTimesTheVsizeRoundedUp() {
        assertEquals(212L, feeFor(141, 1.5))
        assertEquals(141L, feeFor(141, 1.0))
    }

    @Test
    fun aSendWithChangePaysTheFeeOfItsOwnVsizeAndPaysTheChangeToTheNextUnusedAddress() {
        val spendable = BtcSpendable(listOf(coin(100_000, 0, 1)), nextChangeIndex = 3)
        val plan = BtcSend.plan(watch, spendable, other, amountSats = 30_000, feeRateSatPerVb = 2.0)
        assertEquals(3, plan.changeIndex)
        assertEquals(feeFor(plan.vsize, 2.0), plan.feeSats)
        assertEquals(100_000L - 30_000L - plan.feeSats, plan.changeSats)
        assertEquals(2, plan.tx.txOut.size)
    }

    @Test
    fun aRemainderTooSmallForChangeGoesToTheFeeAndNoChangeOutputIsBuilt() {
        val spendable = BtcSpendable(listOf(coin(30_200, 0, 1)), nextChangeIndex = 0)
        val plan = BtcSend.plan(watch, spendable, other, amountSats = 30_000, feeRateSatPerVb = 1.0)
        assertNull(plan.changeIndex)
        assertEquals(0L, plan.changeSats)
        assertEquals(200L, plan.feeSats)
        assertEquals(1, plan.tx.txOut.size)
    }

    @Test
    fun aPlanRefusesARecipientOfAnotherNetworkAndAnAmountBelowDust() {
        val spendable = BtcSpendable(listOf(coin(100_000, 0, 1)), nextChangeIndex = 0)
        val mainnet = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT).receiveAddress(0)
        assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, spendable, mainnet, 30_000, 2.0) }
        assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, spendable, other, 100, 2.0) }
    }

    @Test
    fun amountsAreBitcoinWithAtMostEightDecimalsAndAtLeastTheDustLimit() {
        assertEquals(100_000L, BtcSendInput.amountSats("0.001"))
        assertEquals(546L, BtcSendInput.amountSats(" 0.00000546 "))
        assertFailsWith<IllegalArgumentException> { BtcSendInput.amountSats("0.000000001") }
        assertFailsWith<IllegalArgumentException> { BtcSendInput.amountSats("0.000005") }
        assertFailsWith<IllegalArgumentException> { BtcSendInput.amountSats("-1") }
        assertFailsWith<IllegalArgumentException> { BtcSendInput.amountSats("1e3") }
        assertFailsWith<IllegalArgumentException> { BtcSendInput.amountSats("21000001") }
    }

    @Test
    fun feeRatesAreFromOneToAThousandSatPerVbyte() {
        assertEquals(2.0, BtcSendInput.feeRate("2"))
        assertEquals(1.5, BtcSendInput.feeRate(" 1.5 "))
        assertEquals(MIN_FEE_RATE, BtcSendInput.feeRate("1"))
        assertEquals(MAX_FEE_RATE, BtcSendInput.feeRate("1000"))
        assertFailsWith<IllegalArgumentException> { BtcSendInput.feeRate("0.5") }
        assertFailsWith<IllegalArgumentException> { BtcSendInput.feeRate("1001") }
        assertFailsWith<IllegalArgumentException> { BtcSendInput.feeRate("") }
    }

    @Test
    fun theFeeRateCopyAndTheFormCheckReadTheSameRange() {
        assertEquals("1 to 1,000", feeRateRangeWords(MIN_FEE_RATE))
        assertEquals("19 to 1,000", feeRateRangeWords(18.5))
        val refused = assertFailsWith<IllegalArgumentException> { BtcSendInput.feeRate("1001") }
        assertEquals("The fee rate must be from 1 to 1,000 sat/vB.", refused.message)
    }

    @Test
    fun uncheckedCoinsAreAddedBeforeMarkedOnes() {
        val plain = coin(20_000, 0, 1)
        val unchecked = coin(40_000, 1, 2)
        val smallUnchecked = coin(30_000, 2, 3)
        val marked = markedCoin(50_000, 3, 4)
        val spendable = spendableOf(
            mapOf(marked to OrdState.MARKED, smallUnchecked to OrdState.UNCHECKED, unchecked to OrdState.UNCHECKED, plain to OrdState.PLAIN),
        )

        val plainOnly = BtcSend.plan(watch, spendable, other, 10_000, 1.0)
        assertEquals(listOf(20_000L), plainOnly.coins.map { it.valueSats })
        assertEquals(HeldCoins.NONE, plainOnly.heldSpent)

        val oneUnchecked = BtcSend.plan(watch, spendable, other, 50_000, 1.0)
        assertEquals(listOf(20_000L, 40_000L), oneUnchecked.coins.map { it.valueSats })
        assertEquals(HeldCoins(marked = 0, unchecked = 1, sats = 40_000), oneUnchecked.heldSpent)

        val bothUnchecked = BtcSend.plan(watch, spendable, other, 80_000, 1.0)
        assertEquals(listOf(20_000L, 40_000L, 30_000L), bothUnchecked.coins.map { it.valueSats })
        assertEquals(HeldCoins(marked = 0, unchecked = 2, sats = 70_000), bothUnchecked.heldSpent)

        val withMarked = BtcSend.plan(watch, spendable, other, 100_000, 1.0)
        assertEquals(listOf(20_000L, 40_000L, 30_000L, 50_000L), withMarked.coins.map { it.valueSats })
        assertEquals(HeldCoins(marked = 1, unchecked = 2, sats = 120_000), withMarked.heldSpent)
    }

    @Test
    fun useMaxCountsOnlyPlainCoins() {
        val plain = listOf(coin(100_000, 0, 1), coin(50_000, 1, 2), coin(20_000, 2, 3))
        val spendable = spendableOf(
            plain.associateWith { OrdState.PLAIN } + mapOf(markedCoin(60_000, 3, 4) to OrdState.MARKED, coin(30_000, 4, 5) to OrdState.UNCHECKED),
        )
        val max = assertNotNull(BtcSend.maxAmountSats(watch, spendable, other, feeRateSatPerVb = 2.0))
        val plan = BtcSend.plan(watch, spendable, other, max, feeRateSatPerVb = 2.0)
        assertNull(plan.changeIndex)
        assertEquals(170_000L, max + plan.feeSats, "Use Max pays the three plain coins less the fee, and no held coin")
        assertEquals(plain.map { it.valueSats }, plan.coins.map { it.valueSats })
        assertEquals(HeldCoins.NONE, plan.heldSpent)
        assertTrue(btcMayShow(plan, tickedFor = null), "a Use Max send needs no tick")
        assertEquals(max, BtcSendInput.amountSats(BtcSend.formatAmount(max)))
    }

    @Test
    fun useMaxCountsOnlyThePlainCoinsTheOwnerTickedSoReviewAcceptsIt() {
        // Review plans on the ticked coins, so Use Max counts only those: before, it counted every plain coin and Review refused the amount.
        val big = coin(100_000, 0, 1)
        val small = coin(50_000, 1, 2)
        val held = markedCoin(60_000, 2, 3)
        val spendable = spendableOf(mapOf(big to OrdState.PLAIN, small to OrdState.PLAIN, held to OrdState.MARKED))
        for (chosen in listOf(listOf(small), listOf(small, held))) {
            val max = assertNotNull(BtcSend.maxAmountSats(watch, spendable, other, feeRateSatPerVb = 2.0, chosen = chosen))
            val plan = BtcSend.plan(watch, spendable, other, max, 2.0, chosen)
            assertEquals(chosen, plan.coins, "Review plans the filled amount on the ticked coins")
            val onlySmall = BtcSend.maxAmountSats(watch, spendableOf(mapOf(small to OrdState.PLAIN)), other, feeRateSatPerVb = 2.0)
            assertEquals(onlySmall, max, "Use Max pays the ticked plain coin less its fee, and no held coin")
        }
        assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, spendable, other, BtcSend.maxAmountSats(watch, spendable, other, 2.0, chosen = listOf(small))!! + 1, 2.0, listOf(small)) }
        assertNull(BtcSend.maxAmountSats(watch, spendable, other, feeRateSatPerVb = 2.0, chosen = listOf(held)), "no ticked coin is plain")
        val tiny = coin(300, 3, 4)
        val withTiny = spendableOf(mapOf(big to OrdState.PLAIN, tiny to OrdState.PLAIN))
        val refused = assertFailsWith<IllegalArgumentException> { BtcSend.maxAmountSats(watch, withTiny, other, 2.0, chosen = listOf(tiny)) }
        assertEquals(SHORT_CHOICE_WORDS, refused.message, "the fee takes all of the ticked coin")
    }

    @Test
    fun useMaxWithOnlyHeldCoinsFillsNothing() {
        val spendable = spendableOf(mapOf(markedCoin(60_000, 0, 1) to OrdState.MARKED, coin(30_000, 1, 2) to OrdState.UNCHECKED))
        assertNull(BtcSend.maxAmountSats(watch, spendable, other, feeRateSatPerVb = 2.0))

        // A typed amount still plans with the held coins, and the review holds it until the tick.
        val typed = BtcSend.plan(watch, spendable, other, 40_000, 2.0)
        assertEquals(HeldCoins(marked = 1, unchecked = 1, sats = 90_000), typed.heldSpent)
        assertFalse(btcMayShow(typed, tickedFor = null))
        assertTrue(btcMayShow(typed, tickedFor = typed))
    }

    @Test
    fun useMaxIsRefusedWhenTheFeeTakesAllButDust() {
        val spendable = spendableOf(mapOf(coin(300, 0, 1) to OrdState.PLAIN))
        assertFailsWith<IllegalArgumentException> { BtcSend.maxAmountSats(watch, spendable, other, feeRateSatPerVb = 2.0) }
    }

    @Test
    fun theAmountFieldShowsBitcoinWithoutTrailingZeros() {
        assertEquals("0.001", BtcSend.formatAmount(100_000))
        assertEquals("1", BtcSend.formatAmount(100_000_000))
    }

    @Test
    fun aRecipientMustBeAnAddressOfTheNetworkTheAccountIsOn() {
        val mainnet = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT).receiveAddress(0)
        assertEquals(other, BtcSendInput.recipient(" $other ", testnet4))
        assertFailsWith<IllegalArgumentException> { BtcSendInput.recipient(mainnet, testnet4) }
        assertFailsWith<IllegalArgumentException> { BtcSendInput.recipient(other, BtcNetwork.MAINNET) }
        assertFailsWith<IllegalArgumentException> { BtcSendInput.recipient("not an address", testnet4) }
    }

    @Test
    fun theStartingFeeRateIsTheThreeBlockEstimateRoundedUp() {
        assertTrue(BtcSend.feeSuggestion(mapOf(1 to 87.5, 3 to 2.3, 6 to 1.0)).fromEstimate)
        assertEquals(3.0, BtcSend.feeSuggestion(mapOf(1 to 87.5, 3 to 2.3, 6 to 1.0)).satPerVb)
    }

    @Test
    fun withoutTheThreeBlockTargetTheNextLongerWithinAnHourIsUsed() {
        assertEquals(12.0, BtcSend.feeSuggestion(mapOf(1 to 87.5, 6 to 12.0)).satPerVb)
        assertEquals(5.0, BtcSend.feeSuggestion(mapOf(2 to 4.2)).satPerVb, "only a shorter target: its rate, rounded up")
        assertTrue(BtcSend.feeSuggestion(mapOf(2 to 4.2)).fromEstimate)
    }

    @Test
    fun aServerWithNoEstimateWithinAnHourGivesTheFallbackAndSaysSo() {
        // blockstream.info's testnet4 answers only with targets of 144 blocks and longer.
        val testnet4 = BtcSend.feeSuggestion(mapOf(144 to 0.495, 504 to 590770.2, 1008 to 0.495))
        assertEquals(FALLBACK_FEE_RATE_SAT_PER_VB, testnet4.satPerVb)
        assertFalse(testnet4.fromEstimate)
        assertEquals(FALLBACK_FEE_RATE_SAT_PER_VB, BtcSend.feeSuggestion(null).satPerVb)
        assertFalse(BtcSend.feeSuggestion(emptyMap()).fromEstimate)
    }

    @Test
    fun anEstimateBelowOneIsRoundedUpToTheMinimumRate() {
        assertEquals(1.0, BtcSend.feeSuggestion(mapOf(3 to 0.4)).satPerVb)
    }

    @Test
    fun anEstimateAboveTheMaximumStartsAtTheMaximumTheFieldAccepts() {
        val suggestion = BtcSend.feeSuggestion(mapOf(3 to 1500.2))

        assertEquals(1000.0, suggestion.satPerVb)
        assertTrue(suggestion.fromEstimate)
        assertEquals(suggestion.satPerVb, BtcSendInput.feeRate(BtcSend.formatFeeRate(suggestion.satPerVb)), "the fee field takes its own start")
    }

    @Test
    fun anOwnerRateIsNeverReplacedBySuggestion() {
        assertEquals("7", BtcSend.fieldAfterSuggestion(current = "7", edited = true, suggestion = 3.0))
        assertEquals("", BtcSend.fieldAfterSuggestion(current = "", edited = true, suggestion = 3.0))
        assertEquals("3", BtcSend.fieldAfterSuggestion(current = "", edited = false, suggestion = 3.0))
        assertEquals("2", BtcSend.fieldAfterSuggestion(current = "2", edited = false, suggestion = 2.0))
    }

    @Test
    fun aCoinChoiceThatPicksTheAutomaticCoinsPlansTheSameSend() {
        val coins = listOf(coin(50_000, 0, 1), coin(20_000, 1, 2), coin(15_000, 2, 3))
        val spendable = BtcSpendable(coins, nextChangeIndex = 4)
        val automatic = BtcSend.plan(watch, spendable, other, amountSats = 30_000, feeRateSatPerVb = 1.0)
        val ticked = BtcSend.plan(watch, spendable, other, 30_000, 1.0, chosen = listOf(coins[0]))
        assertEquals(automatic.tx, ticked.tx)
        assertEquals(automatic.feeSats, ticked.feeSats)
        assertEquals(automatic.changeSats, ticked.changeSats)
        assertEquals(automatic.changeIndex, ticked.changeIndex)
    }

    @Test
    fun tickingACoinChangesTheCountTheFeeAndTheChangeOfThePlanThatReviewShows() {
        val coins = listOf(coin(50_000, 0, 1), coin(20_000, 1, 2))
        val spendable = BtcSpendable(coins, nextChangeIndex = 4)
        val one = BtcSend.plan(watch, spendable, other, 30_000, 1.0, listOf(coins[0]))
        val two = BtcSend.plan(watch, spendable, other, 30_000, 1.0, listOf(coins[0], coins[1]))
        assertEquals(1, one.coins.size)
        assertEquals(2, two.coins.size)
        assertEquals(2, two.tx.txIn.size, "the Review plan spends as many inputs as the choice ticks")
        assertTrue(two.feeSats > one.feeSats)
        assertEquals(feeFor(two.vsize, 1.0), two.feeSats)
        assertEquals(50_000L + 20_000L - 30_000L - two.feeSats, two.changeSats)
        assertEquals(4, two.changeIndex, "the change still goes to the first unused change address")
    }

    @Test
    fun aCoinChoiceThatCannotPayTheAmountAndTheFeeIsRefusedInWords() {
        val coins = listOf(coin(50_000, 0, 1), coin(10_000, 1, 2))
        val spendable = BtcSpendable(coins, nextChangeIndex = 0)
        val refused = assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, spendable, other, 30_000, 1.0, listOf(coins[1])) }
        assertEquals(SHORT_CHOICE_WORDS, refused.message)
        assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, spendable, other, 30_000, 1.0, emptyList()) }
    }

    @Test
    fun coinsThatSumPastTheCoinSupplyAreNotSpendable() {
        val supply = 2_100_000_000_000_000L
        // Each coin is an amount, and their sum is not. The small coin alone would pay the send.
        val coins = listOf(coin(supply, 0, 1), coin(1_000_000, 1, 2))
        // Decision (2026-12-08, #2276): never an available total of 0; no spendable set holds them, so no page or plan can show one.
        assertFailsWith<IllegalArgumentException> { BtcSpendable(coins, nextChangeIndex = 0) }

        // No false refusal: coins that add up to the supply itself.
        val atSupply = BtcSpendable(listOf(coin(supply - 1_000_000, 0, 1), coin(1_000_000, 1, 2)), nextChangeIndex = 0)
        assertEquals(supply, atSupply.availableSats)
        assertNull(BtcSendInput.amountError("0.0003", atSupply.availableSats))
        assertEquals(30_000L, BtcSend.plan(watch, atSupply, other, 30_000, 1.0).amountSats)
    }

    @Test
    fun theSpendsRowCountsItsInputsInWords() {
        assertEquals("1 Input", spendsRowText(1))
        assertEquals("5 Inputs", spendsRowText(5))
    }

    @Test
    fun aCoinWithNoRecordedStateIsUncheckedNeverPlain() {
        // Issue #1898: a coin with no recorded indexer answer is held like an unchecked one: Use Max leaves it out, and spending it needs the tick.
        val unrecorded = coin(100_000, 0, 1)
        val spendable = BtcSpendable(listOf(unrecorded), nextChangeIndex = 0)
        assertEquals(OrdState.UNCHECKED, unrecordedState(unrecorded))
        assertEquals(OrdState.UNCHECKED, spendable.stateOf(unrecorded))
        assertTrue(spendable.plainCoins.isEmpty())
        assertEquals(HeldCoins(marked = 0, unchecked = 1, sats = 100_000), spendable.heldLeftOut)
        assertNull(BtcSend.maxAmountSats(watch, spendable, other, feeRateSatPerVb = 2.0))
        val plan = BtcSend.plan(watch, spendable, other, 30_000, 2.0)
        assertEquals(HeldCoins(marked = 0, unchecked = 1, sats = 100_000), plan.heldSpent)
        assertFalse(btcMayShow(plan, tickedFor = null))
    }

    @Test
    fun aMarkedCoinWithNoRecordedStateIsMarked() {
        val marked = markedCoin(100_000, 0, 2)
        assertEquals(OrdState.MARKED, unrecordedState(marked))
        assertEquals(OrdState.MARKED, BtcSpendable(listOf(marked), nextChangeIndex = 0).stateOf(marked))
    }
}
