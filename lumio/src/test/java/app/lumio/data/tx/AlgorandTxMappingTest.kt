package app.lumio.data.tx

import app.lensly.core.algorand.AlgorandAccount
import app.lumio.data.provider.AlgorandIndexerTx
import app.lumio.data.provider.AlgorandMove
import app.lumio.data.provider.AsaInfo
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** The rows of an indexer transaction for one account: direction, amount, fee, asset, and the inner transactions that move its coin. */
class AlgorandTxMappingTest {
    private val me = AlgorandAccount.addressOf(ByteArray(32) { 1 })
    private val friend = AlgorandAccount.addressOf(ByteArray(32) { 2 })
    private val other = AlgorandAccount.addressOf(ByteArray(32) { 3 })
    private val txid = "A".repeat(52)
    private val usdc = algorandAssetOf(31566704UL, AsaInfo(decimals = 6, unitName = "USDC", name = "USDC"))
    private val assets = mapOf(31566704UL to usdc)

    private fun tx(
        type: String = "pay",
        sender: String = me,
        payment: AlgorandMove? = null,
        transfer: AlgorandMove? = null,
        inner: List<AlgorandIndexerTx> = emptyList(),
        rekeyTo: String? = null,
        id: String? = txid,
    ) = AlgorandIndexerTx(
        id = id, type = type, sender = sender, fee = BigInteger.valueOf(1000), roundTime = 1_700_000_000L, confirmedRound = 100L,
        payment = payment, assetTransfer = transfer, rekeyTo = rekeyTo, note = "hello".toByteArray(), inner = inner,
    )

    private fun rows(t: AlgorandIndexerTx) = t.toLumioTxs(me, ALGORAND_MAINNET, currentRound = 104L, observedAtMs = 0L, assets = assets)

    @Test
    fun aPaymentTheAccountSentIsOutWithItsFeeAndConfirmedAtTheIndexersDepth() {
        val row = rows(tx(payment = AlgorandMove(friend, BigInteger.valueOf(250_000_000)))).single()
        assertEquals(TxDirection.OUT, row.direction)
        assertEquals(BigInteger.valueOf(250_000_000), row.amount)
        assertEquals(ALGO_ASSET, row.asset)
        assertEquals(BigInteger.valueOf(1000), row.fee)
        assertEquals(friend, row.counterparty, "an Algorand address keeps its case")
        assertEquals(TxStatus.CONFIRMED, row.status)
        assertEquals(5L, row.confirmations)
        assertEquals(100L, row.blockNumber)
        assertEquals(1_700_000_000_000L, row.timestampMs)
        assertEquals(txIdOf(ALGORAND_MAINNET, txid), row.id)
        assertEquals("hello", row.memo)
        assertNull(row.txType)
    }

    @Test
    fun aPaymentFromAnotherIsInWithNoFee() {
        val row = rows(tx(sender = friend, payment = AlgorandMove(me, BigInteger.TEN))).single()
        assertEquals(TxDirection.IN, row.direction)
        assertEquals(friend, row.counterparty)
        assertNull(row.fee)
    }

    @Test
    fun anAssetTransferIsInTheAssetWithItsDecimals() {
        val row = rows(tx(type = "axfer", sender = friend, transfer = AlgorandMove(me, BigInteger.valueOf(5_000_000), assetId = 31566704UL))).single()
        assertEquals(usdc, row.asset)
        assertEquals("31566704", row.asset.contract)
        assertEquals(6, row.asset.decimals)
    }

    @Test
    fun anOptInIsASelfTransferOfNothingWithItsFee() {
        val row = rows(tx(type = "axfer", transfer = AlgorandMove(me, BigInteger.ZERO, assetId = 31566704UL))).single()
        assertEquals(TxDirection.SELF, row.direction)
        assertEquals(BigInteger.ZERO, row.amount)
        assertEquals(usdc, row.asset)
        assertEquals(BigInteger.valueOf(1000), row.fee)
        assertNull(row.counterparty)
    }

    @Test
    fun aCloseOutCountsWhatItSentOnAndNamesWhereTheRemainingBalanceWent() {
        val row = rows(tx(payment = AlgorandMove(friend, BigInteger.valueOf(100), closeTo = other, closeAmount = BigInteger.valueOf(900)))).single()
        assertEquals(BigInteger.valueOf(1000), row.amount)
        assertEquals(friend, row.counterparty)
        assertEquals(other, row.closeTo)
    }

    @Test
    fun aRekeyNamesTheAddressThatNowControlsTheAccount() {
        val row = rows(tx(payment = AlgorandMove(me, BigInteger.ZERO), rekeyTo = other)).single()
        assertEquals(other, row.rekeyTo)
    }

    @Test
    fun anApplicationCallTheAccountSentIsFeeOnlyWithItsType() {
        val row = rows(tx(type = "appl")).single()
        assertEquals(TxDirection.OUT, row.direction)
        assertEquals(BigInteger.ZERO, row.amount)
        assertEquals(ALGO_ASSET, row.asset)
        assertEquals("appl", row.txType)
        assertEquals(BigInteger.valueOf(1000), row.fee)
    }

    @Test
    fun anInnerPaymentToTheAccountIsARowOfItsOwnAndAnUnrelatedOneIsNone() {
        val call = tx(
            type = "appl",
            sender = friend,
            inner = listOf(
                tx(sender = other, payment = AlgorandMove(friend, BigInteger.ONE), id = null),
                tx(sender = other, payment = AlgorandMove(me, BigInteger.valueOf(42)), id = null),
            ),
        )
        val row = rows(call).single()
        assertEquals(TxDirection.IN, row.direction)
        assertEquals(BigInteger.valueOf(42), row.amount)
        assertEquals("${txIdOf(ALGORAND_MAINNET, txid)}:inner:1", row.id)
        assertEquals(txid, row.hash, "the explorer shows the parent")
        assertNull(row.fee)
    }

    @Test
    fun aTransactionThatNamesTheAccountNowhereGivesNoRow() {
        assertTrue(rows(tx(sender = friend, payment = AlgorandMove(other, BigInteger.ONE))).isEmpty())
    }

    @Test
    fun anAssetWhoseDecimalsWereNotReadFailsRatherThanGuessAScale() {
        assertFailsWith<IllegalStateException> {
            tx(type = "axfer", sender = friend, transfer = AlgorandMove(me, BigInteger.ONE, assetId = 7UL)).toLumioTxs(me, ALGORAND_MAINNET, 104L, 0L, emptyMap())
        }
        assertEquals(setOf(7UL), algorandAssetIds(listOf(tx(type = "axfer", sender = friend, transfer = AlgorandMove(me, BigInteger.ONE, assetId = 7UL))), me))
    }

    @Test
    fun anAssetWithNoUnitNameIsNamedByItsId() {
        assertEquals("ASA 2200000001", algorandAssetOf(2200000001UL, AsaInfo(0, "", "")).symbol)
    }
}