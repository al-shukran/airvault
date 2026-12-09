package app.lumio

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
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

    /** The send as the Amount page plans it from the typed fields, and the row it shows for it. */
    private fun planOf(amount: String, rate: String, replacing: SendAttempt? = null) = planTyped(watch, allHeld, other, amount, rate, null, replacing)

    @Test
    fun theSheetOpensWhenOnlyThePendingSendsCoinsCoverTheSend() {
        val newCoins = planOf("0.0002", "3")
        assertTrue(newCoins!!.isFailure, "no confirmed coin pays the send")
        val row = btcFeeRow(newCoins, "3")
        assertEquals("Not covered", row.text)
        assertEquals(3.0, row.sheetRate)
        // Once the pending send's coins are picked in the sheet, the send is planned and the row shows its fee.
        val replacing = planOf("0.0002", "3", attempt)!!.getOrThrow()
        val picked = btcFeeRow(Result.success(replacing), "3")
        assertEquals(btcText(replacing.feeSats), picked.text)
        assertEquals(replacing.feeRateSatPerVb, picked.sheetRate)
    }

    @Test
    fun theSheetOpensWhenTheReplacingSendCannotBePlannedAtItsRate() {
        // The held coin cannot pay 39,000 sat and a fee at 200 sat/vB, and no other coin is left: New Coins must stay reachable.
        val failed = planOf("0.00039", "200", attempt)
        assertTrue(failed!!.isFailure, "the replacing send cannot be planned")
        val row = btcFeeRow(failed, "200")
        assertEquals("Not covered", row.text)
        assertEquals(200.0, row.sheetRate)
    }

    @Test
    fun nothingPlannedYetKeepsTheSheetClosed() {
        // A blank or invalid amount is shown by its own field: nothing is planned, so the row is not "Not covered" and the sheet stays closed.
        for (amount in listOf("", "abc")) {
            val planned = planOf(amount, "3")
            assertNull(planned, "nothing is planned for the amount '$amount'")
            val row = btcFeeRow(planned, "3")
            assertEquals("Reading the network", row.text)
            assertNull(row.sheetRate)
        }
    }
}
