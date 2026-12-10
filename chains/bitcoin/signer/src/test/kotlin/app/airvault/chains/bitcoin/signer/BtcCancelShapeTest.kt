package app.airvault.chains.bitcoin.signer

import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.ScriptWitness
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxHash
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.DataEntry
import fr.acinq.bitcoin.psbt.Psbt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * What [BtcCancelShape.read] reads of the cancel a send carries (#2806): only an unsigned transaction in its canonical form that spends the send's
 * coins in the send's order. The rules on its output and fee need the account's keys, so the app's BitcoinPresignedCancelTest covers them.
 */
class BtcCancelShapeTest {
    private val script = ByteVector(byteArrayOf(0x00, 0x14) + ByteArray(20) { 7 })

    private fun coin(salt: Int) = OutPoint(TxHash(ByteVector32(ByteArray(32) { salt.toByte() })), 0L)

    private fun tx(coins: List<OutPoint>, sats: Long, signed: Boolean = false) = Transaction(
        version = 2,
        txIn = coins.map { TxIn(it, if (signed) ByteVector(byteArrayOf(0x01, 0x01)) else ByteVector.empty, 0xFFFFFFFDL) },
        txOut = listOf(TxOut(Satoshi(sats), script)),
        lockTime = 0L,
    )

    private val send = Psbt(tx(listOf(coin(1), coin(2)), 1_000L))

    private fun carrying(bytes: ByteArray) = send.copy(global = send.global.copy(unknown = send.global.unknown + DataEntry(BtcCancelShape.KEY, ByteVector(bytes))))

    @Test
    fun theCancelReadsAsTheSendsPsbtWithTheCancelsTransaction() {
        val cancel = tx(listOf(coin(1), coin(2)), 900L)

        val read = assertNotNull(BtcCancelShape.read(carrying(Transaction.write(cancel))))

        assertEquals(cancel, read.psbt.global.tx)
        assertEquals(send.inputs, read.psbt.inputs)
        assertTrue(read.psbt.global.unknown.none { it.key == BtcCancelShape.KEY })
    }

    @Test
    fun aSendWithoutACancelCarriesNone() {
        assertFalse(BtcCancelShape.carries(send))
        assertNull(BtcCancelShape.read(send))
    }

    @Test
    fun aCancelThatSpendsTheCoinsInAnotherOrderDoesNotRead() {
        assertNull(BtcCancelShape.read(carrying(Transaction.write(tx(listOf(coin(2), coin(1)), 900L)))))
    }

    @Test
    fun aCancelWithAnInputScriptDoesNotRead() {
        assertNull(BtcCancelShape.read(carrying(Transaction.write(tx(listOf(coin(1), coin(2)), 900L, signed = true)))))
    }

    /** A witness on an input is a signed input too, so the cancel does not read (#3233 review: the witness half of the unsigned rule). */
    @Test
    fun aCancelWithAnInputWitnessDoesNotRead() {
        val cancel = tx(listOf(coin(1), coin(2)), 900L)
        val witnessed = cancel.copy(txIn = cancel.txIn.mapIndexed { i, txIn -> if (i == 1) txIn.copy(witness = ScriptWitness(listOf(ByteVector(byteArrayOf(1))))) else txIn })

        assertNull(BtcCancelShape.read(carrying(Transaction.write(witnessed))))
    }

    @Test
    fun aCancelWithBytesAfterItsTransactionDoesNotRead() {
        val read = carrying(Transaction.write(tx(listOf(coin(1), coin(2)), 900L)) + byteArrayOf(0))

        assertTrue(BtcCancelShape.carries(read))
        assertNull(BtcCancelShape.read(read))
    }
}
