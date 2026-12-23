package app.lumio.pair

import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.ur.framesOf
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.UREncoder
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Adversarial and property checks of the pairing scan, beyond [PairScanFuzzTest]: a code cut short, arbitrary text, frames in any order with
 * repeats, frames of two pairings mixed, and a fountain sequence. The scan answers every text with a step and never throws. A pairing completes
 * once, from its own frames, and the pairing it completes with is the one that was sent.
 */
class PairScanAdversarialTest {

    @Test
    fun aSingleCodeCutShortNeverCompletes() {
        val text = UREncoder.encode(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload("Alpha", 2), brotli = null)))
        for (cut in 0 until text.length) {
            val step = PairScan().onText(text.substring(0, cut))
            assertFalse(step is ScanStep.Complete, "a text cut to $cut of ${text.length} characters completed")
        }
        assertIs<ScanStep.Complete>(PairScan().onText(text))
    }

    @Test
    fun arbitraryTextNeverCompletesAndNeverThrows() {
        val random = Random(SEED)
        repeat(CASES) { case ->
            val text = randomText(random)
            val step = try {
                PairScan().onText(text)
            } catch (failure: Throwable) {
                throw AssertionError("case $case threw on a text of ${text.length} characters", failure)
            }
            assertFalse(step is ScanStep.Complete, "case $case completed on random text")
        }
    }

    @Test
    fun framesInAnyOrderWithRepeatsCompleteOnceWithTheSentPairing() {
        val sent = payload("Alpha", 12)
        val parts = PairingCodec.urParts(sent, brotli = null)
        assertTrue(parts.size > 1, "the pairing must be animated for this check")
        val random = Random(SEED)
        repeat(ORDERS) { round ->
            val order = (parts + List(parts.size) { parts[random.nextInt(parts.size)] }).shuffled(random)
            val scan = PairScan()
            val steps = order.map { scan.onText(it) }
            val completes = steps.withIndex().filter { it.value is ScanStep.Complete }
            assertEquals(1, completes.size, "round $round completed ${completes.size} times")
            val lastNewPart = order.indices.last { order.indexOf(order[it]) == it }
            assertEquals(lastNewPart, completes.single().index, "round $round completed before its last part arrived")
            assertSamePairing(sent, (completes.single().value as ScanStep.Complete).pairing, "round $round")
        }
    }

    @Test
    fun framesOfTwoPairingsMixedNeverCompleteAsAMixture() {
        val alpha = payload("Alpha", 12)
        val bravo = payload("Bravo", 9)
        val frames = PairingCodec.urParts(alpha, brotli = null) + PairingCodec.urParts(bravo, brotli = null)
        val random = Random(SEED)
        repeat(MIXES) { round ->
            val scan = PairScan()
            for (text in frames.shuffled(random)) {
                val step = scan.onText(text)
                if (step is ScanStep.Complete) {
                    val expected = when (step.pairing.name) {
                        alpha.name -> alpha
                        bravo.name -> bravo
                        else -> throw AssertionError("round $round completed as \"${step.pairing.name}\"")
                    }
                    assertSamePairing(expected, step.pairing, "round $round")
                }
            }
        }
    }

    @Test
    fun fountainFramesOfAPairingCompleteWithIt() {
        val sent = payload("Alpha", 12)
        val ur = UR(PairingCodec.UR_TYPE, PairingCodec.encode(sent, brotli = null))
        val frames = framesOf(ur, maxFragment = MAX_FRAGMENT).take(FOUNTAIN_FRAMES).toList()
        val scan = PairScan()
        val completes = frames.mapNotNull { (scan.onText(it) as? ScanStep.Complete)?.pairing }
        assertEquals(1, completes.size, "the fountain frames completed ${completes.size} times")
        assertSamePairing(sent, completes.single(), "fountain")
    }

    @Test
    fun randomBytesAreReadWithinTheBoundOrRefusedAsIllegalArgument() {
        val random = Random(SEED)
        repeat(CASES) { case ->
            val bytes = random.nextBytes(random.nextInt(0, 512))
            val bound = random.nextInt(0, 4096)
            try {
                val out = BrotliDecoder.decompress(bytes, bound)
                assertTrue(out.size <= bound, "case $case read ${out.size} bytes past the bound $bound")
            } catch (refused: IllegalArgumentException) {
                // A stream the decoder cannot read, or one that inflates past the bound: both are refusals.
            }
        }
    }

    private fun payload(name: String, accounts: Int): PairingPayload =
        PairFixtures.payloadOf((0 until accounts).map { PairFixtures.ethereumAccount(it, "$name $it") }, name = name, base = name)

    private fun assertSamePairing(sent: PairingPayload, read: PairingPayload, where: String) {
        assertEquals(sent.fingerprint, read.fingerprint, "$where: fingerprint")
        assertEquals(sent.name, read.name, "$where: name")
        assertEquals(sent.autoNameBase, read.autoNameBase, "$where: auto-name base")
        assertEquals(sent.accounts.map { it.name }, read.accounts.map { it.name }, "$where: account names")
    }

    /** Text from a pool of URI, digit, bytewords and unusual characters, sometimes starting like a code. */
    private fun randomText(random: Random): String {
        val pool = "ur:UR:x-airvault-pairing/0123456789-acdefghjkmnpqrstuvwxyz " + UNUSUAL.joinToString("")
        val start = listOf("", "ur:x-airvault-pairing/", "UR:CRYPTO-SEED/1-3/", "ur:x-airvault-pairing/1-2/").random(random)
        return start + String(CharArray(random.nextInt(0, 300)) { pool[random.nextInt(pool.length)] })
    }

    private companion object {
        const val SEED = 1904L
        const val CASES = 300
        const val ORDERS = 40
        const val MIXES = 40
        const val MAX_FRAGMENT = 60
        const val FOUNTAIN_FRAMES = 400

        /** NUL, tab, line feed, the replacement character, a lone high surrogate, an emoji's low half, a CJK ideograph and e-acute. */
        val UNUSUAL: List<Char> = listOf(0, 9, 10, 0xFFFD, 0xD83D, 0xDE00, 0x4E2D, 0xE9).map { Char(it) }
    }
}
