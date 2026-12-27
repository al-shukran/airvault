package app.lumio.pair

import app.lensly.app.export.BrotliDecompressor
import app.lensly.app.export.DemoPairingGolden
import app.lensly.app.export.PairingCodec
import app.lensly.core.ur.UrScanner
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test

/**
 * [BrotliDecoder] on seeded random input: random bytes, and the compressed bodies of the golden pairings with bits or a run changed, cut,
 * lengthened or joined. Each gives bytes within the bound or an IllegalArgumentException, never another exception. A failure names its seed.
 * The pairings that Lensly's encoder writes are read back in PairReadBackPropertyTest.
 */
class BrotliDecoderPropertyTest {

    /** The compressed bodies of the golden pairings, and a stream of 1 MiB of zero bytes, which inflates far past most bounds. */
    private val streams: List<ByteArray> by lazy {
        val pairings = listOf(DemoPairingGolden.FRAMES_BROTLI) + resourceLines("pair-brotli/seeds.txt").map { resourceLines("pair-brotli/seed-$it.txt") }
        pairings.mapNotNull(::compressedBody) + "5bffff8f7f02201e0b0472ef1f00".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    @Test(timeout = TIMEOUT_MS)
    fun aStreamIsReadWholeAtItsSizeAndRefusedOneByteUnderIt() {
        assertTrue(streams.size > 2, "${streams.size} streams")
        streams.forEachIndexed { index, stream ->
            val whole = BrotliDecoder.decompress(stream, LARGEST)
            assertContentEquals(whole, BrotliDecoder.decompress(stream, whole.size), "stream $index")
            assertFailsWith<IllegalArgumentException>("stream $index") { BrotliDecoder.decompress(stream, whole.size - 1) }
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun everyInputGivesBytesWithinTheBoundOrIsRefused() {
        var read = 0
        repeat(INPUTS) { seed ->
            val random = Random(seed)
            val input = changed(random)
            val bound = listOf(0, 1, 4_095, 4_096, 4_097, PairingCodec.MAX_BODY_BYTES, random.nextInt(64 * 1024)).random(random)

            val result = runCatching { BrotliDecoder.decompress(input, bound) }

            result.onSuccess {
                assertTrue(it.size <= bound, "seed $seed: ${it.size} bytes over the bound of $bound")
                read++
            }.onFailure { assertIs<IllegalArgumentException>(it, "seed $seed: $it") }
        }
        assertTrue(read in 1 until INPUTS, "read $read of $INPUTS")
    }

    private fun changed(random: Random): ByteArray {
        val stream = streams.random(random)
        return when (random.nextInt(6)) {
            0 -> random.nextBytes(random.nextInt(512))
            1 -> stream.copyOf().also { bytes ->
                repeat(1 + random.nextInt(4)) {
                    val at = random.nextInt(bytes.size)
                    bytes[at] = (bytes[at].toInt() xor (1 shl random.nextInt(8))).toByte()
                }
            }
            2 -> stream.copyOf(random.nextInt(stream.size))
            3 -> stream + random.nextBytes(1 + random.nextInt(64))
            4 -> stream.copyOf().also { random.nextBytes(it, random.nextInt(it.size)) }
            else -> {
                val other = streams.random(random)
                stream.copyOf(random.nextInt(stream.size)) + other.copyOfRange(random.nextInt(other.size), other.size)
            }
        }
    }

    /** The compressed body in [frames], as the pairing's reader hands it to the decoder, or null when the body is stored as it is. */
    private fun compressedBody(frames: List<String>): ByteArray? {
        val scanner = UrScanner()
        frames.forEach { scanner.receive(it) }
        var body: ByteArray? = null
        val seen = BrotliDecompressor { bytes, max -> BrotliDecoder.decompress(bytes, max).also { body = bytes } }
        PairingCodec.fromUr(checkNotNull(scanner.result()), seen)
        return body
    }

    private fun resourceLines(path: String): List<String> =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(path)) { path }.bufferedReader().readLines().filter { it.isNotBlank() }

    private companion object {
        const val INPUTS = 5_000
        const val LARGEST = 2 * 1024 * 1024
        const val TIMEOUT_MS = 120_000L
    }
}
