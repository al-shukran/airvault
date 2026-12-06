package app.airvault.chains.bitcoin.signer

import app.airvault.core.model.Curve
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcSigner
import app.lensly.core.btc.ScriptType
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.PublicKey
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxHash
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Psbt
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The compressed generator point and its multiples 2G and 3G, one public key each for the spent scripts and the output. */
private val KEYS = listOf(
    "0279BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798",
    "02C6047F9441ED7D6D3045406E95C07CD85C778E4B8CEF3CA7ABAC09B95C709EE5",
    "02F9308A019258C31049344F85F89D5229B531C845836F99B08601F113BCE036F9",
)

private fun keyAt(number: Int): PublicKey = PublicKey(KEYS[number - 1].chunked(2).map { it.toInt(16).toByte() }.toByteArray())

/** A key access that gives the key of G for every path. A review reads public keys only, to find the change outputs, and signs nothing. */
private object OneKeyForEveryPath : KeyAccess {
    override fun publicKey(curve: Curve, path: Path): app.airvault.core.signer.PublicKey =
        app.airvault.core.signer.PublicKey(curve, keyAt(1).value.toByteArray())

    override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature = error("A review signs nothing")

    override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("A review signs nothing")

    override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray = error("A review signs nothing")
}

/** A funding transaction whose output 0 pays [amount] to a native segwit output of the key numbered [number]. */
private fun funding(number: Int, amount: Long, salt: Int): Transaction = Transaction(
    version = 2,
    txIn = listOf(TxIn(OutPoint(TxHash(ByteVector32(ByteArray(32) { salt.toByte() })), 0L), ByteVector.empty, 0xFFFFFFFFL)),
    txOut = listOf(TxOut(Satoshi(amount), ByteVector(Script.write(Script.pay2wpkh(keyAt(number)))))),
    lockTime = 0L,
)

/** A PSBT that spends output 0 of each funding, in the order given, and pays key 3. Each input carries its previous transaction. */
private fun request(fundings: List<Transaction>): Psbt {
    val tx = Transaction(
        version = 2,
        txIn = fundings.map { TxIn(OutPoint(it.hash, 0L), ByteVector.empty, 0xFFFFFFFDL) },
        txOut = listOf(TxOut(Satoshi(30_000L), ByteVector(Script.write(Script.pay2wpkh(keyAt(3)))))),
        lockTime = 0L,
    )
    return fundings.fold(Psbt(tx)) { psbt, funding -> checkNotNull(psbt.updateNonWitnessInput(funding, 0).right) }
}

class BtcSignerMultiInputTest {
    private val first = funding(1, 100_000L, salt = 1)
    private val second = funding(2, 50_000L, salt = 2)

    private fun signer(): BtcSigner = BtcSigner(BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0, 0L, OneKeyForEveryPath)

    /** The script that the key numbered [number] pays, as a native segwit output. */
    private fun scriptOf(number: Int): ByteVector = ByteVector(Script.write(Script.pay2wpkh(keyAt(number))))

    @Test
    fun eachInputOfAMultiInputRequestCarriesTheScriptItSpends() {
        val review = signer().review(request(listOf(first, second)))

        assertEquals(listOf(scriptOf(1), scriptOf(2)), review.inputs.map { it.spentScript.script })
    }

    @Test
    fun aReviewRefusesSpentScriptsParsedFromAnotherOrderOfInputs() {
        val psbt = request(listOf(first, second))
        val reversed = BtcParsedScripts.of(request(listOf(second, first)))

        assertFailsWith<IllegalArgumentException> { signer().review(psbt, reversed) }
    }
}
