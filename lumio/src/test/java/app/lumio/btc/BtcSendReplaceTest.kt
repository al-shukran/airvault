package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.pair.PairFixtures
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** A new send that spends the coins of a pending send, and so replaces it (BIP125), with no network. */
class BtcSendReplaceTest {
    private val testnet4 = BtcNetwork.TESTNET4
    private val account = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val other = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
    private val pendingTxid = "b".repeat(64)

    private fun coin(sats: Long, index: Int, salt: Int): BtcCoin =
        BtcCoin(BtcFixtures.funding(account, 0, index, sats, salt), 0, 0, index)

    /** Two coins that the pending send spends, in its order, and one confirmed coin that no send spends. */
    private val first = coin(40_000, 0, 1)
    private val second = coin(30_000, 1, 2)
    private val free = coin(100_000, 2, 3)
    private val spendable = BtcSpendable(listOf(free), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(second, first)))

    private fun attempt(
        inputs: List<BtcCoin> = listOf(first, second),
        feeSats: Long = 423,
        vsize: Long = 141,
        txid: String = pendingTxid,
        sendId: String? = "pending-send",
        sentAtMs: Long = 0L,
    ) = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = txid,
        plannedFee = BigInteger.valueOf(feeSats),
        sentAtMs = sentAtMs,
        status = AttemptStatus.PENDING,
        chain = "bitcoin:testnet4",
        slot = AttemptSlot.Bitcoin(inputs.map(::outpointOf)),
        feeDetail = AttemptFeeDetail.Bitcoin(vsize),
        sendId = sendId,
    )

    @Test
    fun aPlanReplacingAnAttemptSpendsAllItsOutpointsInItsOrderAndOtherCoinsOnlyWhenNeeded() {
        val replacing = attempt()

        // 20,000 sat needs only one of the pending coins, yet the plan spends both, and no other coin.
        val small = BtcSend.plan(watch, spendable, other, amountSats = 20_000, feeRateSatPerVb = 2.0, replacing = replacing)
        assertEquals(listOf(first, second).map(::outpointOf), small.tx.txIn.map { "${it.outPoint.txid}:${it.outPoint.index}" })
        assertEquals(listOf(first, second), small.coins)

        // 90,000 sat is more than the pending coins hold, so the confirmed coin is added after them.
        val large = BtcSend.plan(watch, spendable, other, amountSats = 90_000, feeRateSatPerVb = 2.0, replacing = replacing)
        assertEquals(listOf(first, second, free), large.coins)
    }

    @Test
    fun theReplacementRatePaysTheOldFeePlusOneSatPerVbyteAtARateAboveTheOldRate() {
        // The relay rule decides at 3 sat/vB on 141 vB; the rate rule decides when the old send paid 100 sat/vB on a smaller size.
        for (replacing in listOf(attempt(feeSats = 423, vsize = 141), attempt(feeSats = 10_000, vsize = 100))) {
            val oldFee = replacing.plannedFee.toLong()
            val oldVsize = (replacing.feeDetail as AttemptFeeDetail.Bitcoin).vsize
            val rate = BtcSend.replacementRate(watch, spendable, other, 20_000, replacing)
            val plan = BtcSend.plan(watch, spendable, other, 20_000, rate, replacing = replacing)

            assertEquals(rate, Math.rint(rate), "a whole rate")
            assertTrue(plan.feeSats >= oldFee + plan.vsize, "fee ${plan.feeSats} at least $oldFee + ${plan.vsize}")
            assertTrue(plan.feeSats * oldVsize > oldFee * plan.vsize, "rate ${plan.feeSats}/${plan.vsize} above $oldFee/$oldVsize")
            val lower = BtcSend.plan(watch, spendable, other, 20_000, rate - 1, replacing = replacing)
            assertTrue(lower.feeSats < BtcSend.replacementMinFee(replacing, lower.vsize), "one sat/vB less does not meet the minimum")
        }
    }

    @Test
    fun coinsOfAnUnconfirmedTransactionWithNoMatchingAttemptAreNotOffered() {
        assertTrue(BtcSend.canReplace(spendable, attempt()))
        assertFalse(BtcSend.canReplace(spendable, attempt(txid = "c".repeat(64))), "no attempt is the unconfirmed transaction")
        assertFalse(BtcSend.canReplace(spendable, attempt(inputs = listOf(first))), "the attempt spends other coins than the transaction")
        assertFalse(BtcSend.canReplace(spendable, attempt(inputs = listOf(first, free))), "the attempt spends a coin that is not pending")
        assertFalse(BtcSend.canReplace(spendable, attempt().copy(feeDetail = null)), "an attempt with no vsize has no rate to beat")
        assertFalse(BtcSend.canReplace(BtcSpendable(listOf(free), nextChangeIndex = 0), attempt()), "no coin is pending")
    }

    @Test
    fun theSheetOffersThePendingSendThatHoldsTheCoinsAndKeepsItsSendId() {
        val pending = attempt(sentAtMs = 2_000L)
        val other = attempt(txid = "c".repeat(64), sendId = "other-send", sentAtMs = 3_000L)
        assertEquals(pending, BtcSend.replaceableAttempt(spendable, listOf(other, pending)))
        assertEquals(null, BtcSend.replaceableAttempt(spendable, listOf(attempt(sendId = null))), "no send ID to store the replacement under")
        assertEquals(null, BtcSend.replaceableAttempt(spendable, listOf(other)), "no attempt is the unconfirmed transaction")
        assertEquals(null, BtcSend.replaceableAttempt(BtcSpendable(listOf(free), nextChangeIndex = 0), listOf(pending)), "no coin is pending")
    }

    @Test
    fun aPlanReplacingAnAttemptNamesIt() {
        val replacing = attempt()
        assertEquals(replacing, BtcSend.plan(watch, spendable, other, 20_000, 2.0, replacing = replacing).replacing)
        assertEquals(null, BtcSend.plan(watch, spendable, other, 20_000, 2.0).replacing)
    }

    @Test
    fun aSendThatReplacesAPendingSendCountsThatSendsCoinsAsAvailable() {
        val replacing = attempt()
        // 150,000 sat is more than the 100,000 sat confirmed coin, and the replacing plan pays it with the pending send's 70,000 sat.
        BtcSend.plan(watch, spendable, other, amountSats = 150_000, feeRateSatPerVb = 2.0, replacing = replacing)
        assertEquals(170_000L, spendable.availableSats(replacing))
        assertEquals(null, BtcSendInput.amountError("0.0015", spendable.availableSats(replacing)), "no false refusal for a send the plan pays")
        assertEquals(100_000L, spendable.availableSats(null))
        assertEquals("More than your available 0.001 BTC", BtcSendInput.amountError("0.0015", spendable.availableSats(null)), "new coins only")
    }

    @Test
    fun useMaxWhileReplacingFillsTheMostThePlanPaysAndReviewAcceptsIt() {
        // #3121: the pending send's coins and the plain confirmed coin; Use Max counts them all and plans the amount as Review does.
        val plain = BtcSpendable(
            listOf(free), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(second, first)),
            states = mapOf((free.previous.txid.toString() to free.vout) to OrdState.PLAIN),
        )
        for (replacing in listOf(attempt(feeSats = 423, vsize = 141), attempt(feeSats = 10_000, vsize = 100))) {
            val rate = BtcSend.replacementRate(watch, plain, other, 20_000, replacing)
            val max = BtcSend.maxAmountSats(watch, plain, other, rate, replacing = replacing)!!
            val plan = BtcSend.plan(watch, plain, other, max, rate, replacing = replacing)
            assertEquals(max, plan.amountSats)
            assertEquals(listOf(first, second, free), plan.coins, "Use Max counts the pending send's coins and the plain coin")
            assertEquals(0L, plan.changeSats, "Use Max leaves no change")
            assertTrue(plan.feeSats >= BtcSend.replacementMinFee(replacing, plan.vsize), "fee ${plan.feeSats} below the replacement minimum")
            assertFailsWith<IllegalArgumentException> { BtcSend.plan(watch, plain, other, max + 1, rate, replacing = replacing) }
        }
        // A send of new coins only still counts only the plain coin.
        assertEquals(BtcSend.maxAmountSats(watch, plain, other, 2.0), BtcSend.maxAmountSats(watch, plain, other, 2.0, replacing = null))
    }

    @Test
    fun useMaxWhileReplacingNeverCountsAHeldCoinOutsideThePendingSend() {
        // The confirmed coin has no recorded state, so it is held: Use Max counts only the pending send's coins (issue #1924).
        val replacing = attempt()
        val max = BtcSend.maxAmountSats(watch, spendable, other, 2.0, replacing = replacing)!!
        assertEquals(listOf(first, second), BtcSend.plan(watch, spendable, other, max, 2.0, replacing = replacing).coins)
    }

    @Test
    fun useMaxWhileReplacingRefusesWithTheAutomaticChoiceWordsWhenTheFeeTakesItAll() {
        val tiny = coin(600, 3, 4)
        val held = BtcSpendable(emptyList(), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(tiny)))
        val refused = assertFailsWith<IllegalArgumentException> {
            BtcSend.maxAmountSats(watch, held, other, 2.0, replacing = attempt(inputs = listOf(tiny)))
        }
        assertEquals(AUTO_CHOICE_SHORT_WORDS, refused.message)
    }

    @Test
    fun theRefusalForCoinsHeldByAPendingSendNamesReplaceAndCancel() {
        assertEquals("A send that hasn't confirmed yet is using these coins. Wait for it, or replace or cancel it in Pending Send.", PENDING_SPEND_WORDS)
        val held = BtcSpendable(emptyList(), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(first, second)))
        val refused = runCatching { BtcSend.plan(watch, held, other, 20_000, 2.0) }.exceptionOrNull()
        assertEquals(PENDING_SPEND_WORDS, refused?.message)
    }
}
