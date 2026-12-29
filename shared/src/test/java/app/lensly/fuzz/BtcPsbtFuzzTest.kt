package app.lensly.fuzz

import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.lensly.core.btc.BtcSignedFixtures
import com.code_intelligence.jazzer.junit.FuzzTest
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.psbt.Psbt
import org.junit.jupiter.params.provider.MethodSource

/**
 * The PSBT parser, on serialized bytes and on the CBOR of its UR. Both declare [IllegalArgumentException] for input that is no PSBT, so any
 * other exception fails the run.
 */
class BtcPsbtFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun psbtParsersRefuseOnlyWithIllegalArgument(bytes: ByteArray) {
        try {
            BtcPsbt.parse(bytes)
        } catch (e: IllegalArgumentException) {
            // The declared refusal.
        }
        try {
            BtcPsbt.fromUr(UR(BtcPsbt.UR_TYPE, bytes))
        } catch (e: IllegalArgumentException) {
            // The declared refusal.
        }
    }

    companion object {
        @JvmStatic
        fun seeds(): List<ByteArray> = BtcSignedFixtures.fixtures().flatMap {
            listOf(Psbt.write(it.psbt).toByteArray(), BtcPsbt.cborOf(it.psbt))
        }
    }
}
