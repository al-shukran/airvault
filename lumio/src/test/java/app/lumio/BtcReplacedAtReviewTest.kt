package app.lumio

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lumio.btc.BtcSpendable
import app.lumio.btc.outpointOf
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.pair.PairFixtures
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import org.junit.Test

/** The pending send a Bitcoin send replaces, read again at Review (#2811): never dropped for new coins in silence. */
class BtcReplacedAtReviewTest {
    private val account = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val pendingTxid = "b".repeat(64)
    private val held = BtcCoin(BtcFixtures.funding(account, 0, 0, 40_000, 1), 0, 0, 0)
    private val free = BtcCoin(BtcFixtures.funding(account, 0, 1, 100_000, 2), 0, 0, 1)
    private val pending = BtcSpendable(listOf(free), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(held)))
    private val attempt = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = pendingTxid,
        plannedFee = BigInteger.valueOf(423),
        sentAtMs = 0L,
        status = AttemptStatus.PENDING,
        chain = "bitcoin:testnet4",
        slot = AttemptSlot.Bitcoin(listOf(outpointOf(held))),
        feeDetail = AttemptFeeDetail.Bitcoin(141),
        sendId = "pending-send",
    )

    @Test
    fun aSendOfNewCoinsReplacesNothing() {
        assertEquals(null, replacedAtReview(null, pending, listOf(attempt)))
    }

    @Test
    fun thePickedPendingSendThatStillHoldsItsCoinsIsReplaced() {
        assertSame(attempt, replacedAtReview(pendingTxid, pending, listOf(attempt)))
    }

    @Test
    fun aPickedPendingSendWhoseCoinsAreNoLongerPendingRefusesTheSend() {
        // It confirmed: its coins are spent and no coin is pending any more.
        val confirmed = BtcSpendable(listOf(free), nextChangeIndex = 0)
        val gone = assertFailsWith<PendingSendGone> { replacedAtReview(pendingTxid, confirmed, listOf(attempt)) }
        assertSame(confirmed, gone.pool)
        assertEquals(listOf(attempt), gone.attempts)
        // Another transaction took its place: the coins are pending under another txid that no attempt of the picked send matches.
        val taken = BtcSpendable(listOf(free), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf("c".repeat(64) to listOf(held)))
        assertFailsWith<PendingSendGone> { replacedAtReview(pendingTxid, taken, listOf(attempt)) }
        // The attempts can no longer be read: the picked send is not found.
        assertFailsWith<PendingSendGone> { replacedAtReview(pendingTxid, pending, emptyList()) }
    }
}
