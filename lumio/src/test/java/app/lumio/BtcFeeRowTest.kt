package app.lumio

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lumio.btc.BtcSend
import app.lumio.btc.BtcSendPlan
import app.lumio.btc.BtcSpendable
import app.lumio.btc.btcText
import app.lumio.btc.outpointOf
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.pair.PairFixtures
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The Network Fee row of a Bitcoin send's Amount page and the sheet it opens (#3042): the sheet also opens when the typed send cannot be planned, so the
 * coins of a pending send can be picked when the confirmed coins do not cover the send, and unpicked when the replacing send cannot be planned.
 */
class BtcFeeRowTest {
    private val account = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val other = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
    private val pendingTxid = "b".repeat(64)
    private val held = BtcCoin(BtcFixtures.funding(account, 0, 0, 40_000, 1), 0, 0, 0)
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

    // Every coin of the account is held by one pending send: no confirmed coin is left.
    private val allHeld = BtcSpendable(emptyList(), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(held)))

    /** The row as the Amount page plans it: the plan of the typed send, or that it could not be planned. */
    private fun rowOf(outcome: Result<BtcSendPlan>, field: String) = btcFeeRow(outcome.getOrNull(), outcome.isFailure, field)

    @Test
    fun theSheetOpensWhenOnlyThePendingSendsCoinsCoverTheSend() {
        val newCoins = runCatching { BtcSend.plan(watch, allHeld, other, 20_000, 3.0) }
        assertTrue(newCoins.isFailure, "no confirmed coin pays the send")
        val row = rowOf(newCoins, "3")
        assertEquals("Not covered", row.text)
        assertEquals(3.0, row.sheetRate)
        // Once the pending send's coins are picked in the sheet, the send is planned and the row shows its fee.
        val replacing = BtcSend.plan(watch, allHeld, other, 20_000, 3.0, replacing = attempt)
        val picked = btcFeeRow(replacing, uncovered = false, field = "3")
        assertEquals(btcText(replacing.feeSats), picked.text)
        assertEquals(replacing.feeRateSatPerVb, picked.sheetRate)
    }

    @Test
    fun theSheetOpensWhenTheReplacingSendCannotBePlannedAtItsRate() {
        // The held coin cannot pay 39,000 sat and a fee at 200 sat/vB, and no other coin is left: New Coins must stay reachable.
        val failed = runCatching { BtcSend.plan(watch, allHeld, other, 39_000, 200.0, replacing = attempt) }
        assertTrue(failed.isFailure, "the replacing send cannot be planned")
        val row = rowOf(failed, "200")
        assertEquals("Not covered", row.text)
        assertEquals(200.0, row.sheetRate)
    }

    @Test
    fun nothingPlannedYetKeepsTheSheetClosed() {
        val row = btcFeeRow(null, uncovered = false, field = "3")
        assertEquals("Reading the network", row.text)
        assertNull(row.sheetRate)
    }
}
