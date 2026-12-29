package app.lensly.fuzz

import app.airvault.core.islands.Islands
import com.code_intelligence.jazzer.junit.FuzzTest
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.params.provider.MethodSource

/**
 * The boundary to the Rust island, for the exports that take arrays. Each takes any shape and length and answers with a value, so an
 * exception or a crash of the process fails the run. Where the answers have a small range, or a rule short enough to write here, the
 * answer is checked too.
 */
class IslandsFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun arrayExportsAnswerEveryInput(bytes: ByteArray) {
        val draw = Draw(bytes)

        // Drawn first, so a seed can hold a whole id.
        val text = draw.bytes(UUID_BYTES)
        assertEquals(UUID.matches(text.toString(Charsets.ISO_8859_1)), Islands.isCanonicalUuid(text))

        val cbor = draw.bytes()
        val cborCode = Islands.cborCheck(cbor, draw.byte() % 64, draw.int() and 0xFFFF, draw.byte() % 2 == 0)
        assertTrue(cborCode in Islands.CBOR_OK..Islands.CBOR_BAD_ARGUMENT, "cborCheck answered $cborCode")

        val approved = draw.bytes(DIGEST_BYTES)
        val requested = if (draw.byte() % 2 == 0) approved.copyOf() else draw.bytes(DIGEST_BYTES)
        val expected = if (approved.contentEquals(requested)) Islands.APPROVED else Islands.NOT_APPROVED_REQUEST
        assertEquals(expected, Islands.approvalVerdict(approved, requested))

        val decoded = draw.fields()
        val shown = draw.fields()
        val excluded = draw.fields()
        val uncovered = (decoded.toSet() - shown.toSet() - excluded.toSet()).size
        assertEquals(uncovered, Islands.coverageUncovered(decoded, shown, excluded))
        Islands.stepsVerdict(decoded, shown, excluded, draw.int(), draw.int(), draw.byte() % 2 == 0)

        val reasons = 0..7
        assertTrue(Islands.solanaOffchainSigners(draw.bytes(), draw.bytes()) in reasons)
        assertTrue(Islands.acceptKeyRequest(draw.byte() % 2 == 0, draw.long(), draw.bytes(), draw.bytes()) in reasons)
        assertTrue(Islands.acceptAddressRequest(draw.byte() % 2 == 0, draw.long(), draw.long(), draw.bytes(), draw.bytes()) in reasons)
        assertTrue(Islands.acceptPathRequest(draw.int(), draw.ints(), draw.ints()) in reasons)
        Islands.keyScopeAllows(draw.int(), draw.ints(), draw.longs())
        Islands.routerBatchSum(draw.bytes(), draw.bytes())
        Islands.registryManifestRule(draw.longs(), LongArray(4))
        Islands.registrySharedRule(draw.longs(), LongArray(4))
        Islands.pairingNamesFit(draw.int(), draw.int(), draw.ints())
        Islands.continuesRun(draw.longs(), draw.long(), draw.longs())

        val delay = draw.longs()
        val before = delay.copyOf()
        Islands.failureWaitMs(delay)
        Islands.failureElapsedMs(delay)
        Islands.failureRemainingMs(delay)
        Islands.failureRebootLatch(delay)
        assertContentEquals(before, delay)
    }

    /** Takes values off [bytes] in order, and zeros once they are used up. */
    private class Draw(private val bytes: ByteArray) {
        private var at = 0

        fun byte(): Int = if (at < bytes.size) bytes[at++].toInt() and 0xFF else 0

        fun int(): Int = (0 until 4).fold(0) { value, _ -> (value shl 8) or byte() }

        fun long(): Long = (int().toLong() shl 32) or (int().toLong() and 0xFFFF_FFFFL)

        fun bytes(max: Int = 96): ByteArray = ByteArray(byte() % (max + 1)) { byte().toByte() }

        fun ints(max: Int = 16): IntArray = IntArray(byte() % (max + 1)) { int() }

        fun longs(max: Int = 32): LongArray = LongArray(byte() % (max + 1)) { long() }

        /** Field numbers from a few values, so a review's lists often name the same field. */
        fun fields(): IntArray = IntArray(byte() % (MAX_FIELDS + 1)) { byte() % MAX_FIELDS }
    }

    companion object {
        /** The longest inputs drawn for the answers that are compared with the same rule written here. */
        private const val DIGEST_BYTES = 32
        private const val MAX_FIELDS = 8
        private const val UUID_BYTES = 40
        private val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

        @JvmStatic
        fun seeds(): List<ByteArray> = listOf(
            ByteArray(0),
            ByteArray(512) { it.toByte() },
            ByteArray(512) { -1 },
            ByteArray(512) { 1 },
            byteArrayOf(36) + "123e4567-e89b-12d3-a456-426614174000".toByteArray(),
        )
    }
}
