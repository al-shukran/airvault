package app.lumio.pair

import app.lensly.app.export.PairingCodec
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.UREncoder
import kotlin.random.Random
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The scan of mutated pairings: seeded random changes to the bytes of a valid pairing and to its UR type. Whatever a change breaks, [PairScan.onText]
 * answers with a step and never throws, since an exception there would escape the camera callback.
 */
class PairScanFuzzTest {
    private val valid = PairingCodec.encode(
        PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"), PairFixtures.ethereumAccount(1, "Demo 1"))),
        brotli = null,
    )

    @Test
    fun noMutatedPairingEscapesTheScan() {
        val random = Random(SEED)
        repeat(CASES) { case ->
            val text = UREncoder.encode(UR(typeOf(random), mutate(valid, random)))
            val step = PairScan().onText(text)
            assertTrue(step is ScanStep.Complete || step is ScanStep.Refused || step == ScanStep.Ignored, "case $case ended with $step")
        }
    }

    /** The pairing type, or a type that is not one, so the scan meets both kinds of code. */
    private fun typeOf(random: Random): String = when (random.nextInt(3)) {
        0 -> PairingCodec.UR_TYPE
        1 -> "crypto-seed"
        else -> "x-" + "a".repeat(random.nextInt(1, MAX_TYPE_LENGTH))
    }

    /** [bytes] with one to [MAX_EDITS] seeded edits: a byte replaced, a bit flipped, the end cut, or a byte added. */
    private fun mutate(bytes: ByteArray, random: Random): ByteArray {
        var out = bytes
        repeat(random.nextInt(1, MAX_EDITS + 1)) {
            val at = random.nextInt(out.size)
            out = when (random.nextInt(4)) {
                0 -> out.copyOf().also { it[at] = random.nextInt(256).toByte() }
                1 -> out.copyOf().also { it[at] = (it[at].toInt() xor (1 shl random.nextInt(8))).toByte() }
                2 -> out.copyOf(at.coerceAtLeast(1))
                else -> out.copyOf(out.size + 1).also { it[out.size] = random.nextInt(256).toByte() }
            }
        }
        return out
    }

    private companion object {
        const val SEED = 1903L
        const val CASES = 600
        const val MAX_EDITS = 4
        const val MAX_TYPE_LENGTH = 200
    }
}
