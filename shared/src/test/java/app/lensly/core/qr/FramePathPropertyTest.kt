package app.lensly.core.qr

import java.math.BigInteger
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The frame path of the QR Decode Sandbox on seeded random sizes and bytes. [QrDecodeLimits] takes a frame exactly when every documented
 * limit holds, with no overflow at the ends of Int and Long, and cuts a reply to its limits. [LumaFrames] reads a plane of the smallest size
 * that holds the frame. The sandbox service itself is not run here: see "Parsers of outside input" in scripts/ci/README.md.
 */
class FramePathPropertyTest {

    @Test(timeout = TIMEOUT_MS)
    fun aFrameIsTakenExactlyWhenEveryLimitHolds() {
        val random = Random(SEED)
        var taken = 0
        repeat(SIZES) { index ->
            val width = side(random)
            val height = side(random)
            val rowStride = stride(random, width, height)
            val bytes = rowStride.toLong() * height
            val shared = listOf(bytes, bytes - 1, bytes + 1, 0L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, random.nextLong()).random(random)

            val problem = QrDecodeLimits.frameProblem(width, height, rowStride, shared)

            val inputs = "seed $SEED, case $index: frameProblem($width, $height, $rowStride, $shared) = $problem"
            assertEquals(withinLimits(width, height, rowStride, shared), problem == null, inputs)
            if (problem == null) taken++
        }
        assertTrue(taken in SIZES / 100..SIZES * 99 / 100, "seed $SEED took $taken of $SIZES frames")
    }

    @Test(timeout = TIMEOUT_MS)
    fun aReplyIsCutToItsLimits() {
        val random = Random(SEED)
        val max = QrDecodeLimits.MAX_TEXT_CHARS
        repeat(REPLIES) { index ->
            val texts = List(random.nextInt(10)) { "a".repeat(listOf(0, 1, max - 1, max, max + 1, random.nextInt(2 * max)).random(random)) }

            val accepted = QrDecodeLimits.acceptReply(texts)

            assertEquals(texts.filter { it.length in 1..max }.take(QrDecodeLimits.MAX_TEXTS), accepted, "seed $SEED, case $index")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun aPlaneOfTheSmallestSizeIsCopiedAndItsGreyPixelsReadBack() {
        val random = Random(SEED)
        repeat(PLANES) { index ->
            val width = 1 + random.nextInt(MAX_PLANE_SIDE)
            val height = 1 + random.nextInt(MAX_PLANE_SIDE)
            val pixelStride = 1 + random.nextInt(4)
            val rowBytes = (width - 1) * pixelStride + 1
            val rowStride = rowBytes + random.nextInt(8)
            // The last row of a camera plane ends at its last pixel, without the padding of the rows above it.
            val bytes = random.nextBytes((height - 1) * rowStride + rowBytes)
            val plane = ByteBuffer.wrap(bytes)
            val inputs = "seed $SEED, case $index: $width x $height, row stride $rowStride, pixel stride $pixelStride"

            val luma = LumaFrames.fromPlane(plane, width, height, rowStride, pixelStride)

            assertContentEquals(ByteArray(width * height) { bytes[it / width * rowStride + it % width * pixelStride] }, luma, inputs)
            assertEquals(0, plane.position(), inputs)
            val argb = IntArray(width * height)
            LumaFrames.toArgb(ByteBuffer.wrap(luma), width, height, width, argb)
            assertContentEquals(luma, LumaFrames.fromArgb(argb, width, height), inputs)
            assertFailsWith<IllegalArgumentException>(inputs) { LumaFrames.fromArgb(argb, width + 1, height) }
        }
    }

    private fun withinLimits(width: Int, height: Int, rowStride: Int, shared: Long): Boolean {
        if (width !in 1..QrDecodeLimits.MAX_SIDE_PX || height !in 1..QrDecodeLimits.MAX_SIDE_PX) return false
        val bytes = BigInteger.valueOf(rowStride.toLong()) * BigInteger.valueOf(height.toLong())
        return width.toLong() * height <= QrDecodeLimits.MAX_PIXELS &&
            rowStride >= width &&
            bytes <= BigInteger.valueOf(QrDecodeLimits.MAX_FRAME_BYTES.toLong()) &&
            BigInteger.valueOf(shared) >= bytes
    }

    private fun side(random: Random): Int = when (random.nextInt(4)) {
        0 -> EDGES.random(random)
        1 -> random.nextInt()
        else -> 1 + random.nextInt(QrDecodeLimits.MAX_SIDE_PX)
    }

    /** A row stride at or beside one of the limits it has: the width, and the largest frame in bytes over [height] rows. */
    private fun stride(random: Random, width: Int, height: Int): Int {
        val largest = QrDecodeLimits.MAX_FRAME_BYTES / maxOf(height, 1)
        return when (random.nextInt(4)) {
            0 -> width + random.nextInt(-1, 2)
            1 -> largest + random.nextInt(-1, 2)
            2 -> EDGES.random(random)
            else -> width + random.nextInt(64)
        }
    }

    private companion object {
        const val SEED = 4399
        const val SIZES = 100_000
        const val REPLIES = 2_000
        const val PLANES = 2_000
        const val MAX_PLANE_SIDE = 48
        const val TIMEOUT_MS = 120_000L
        val EDGES = listOf(Int.MIN_VALUE, -1, 0, 1, 2, 720, 1280, 2160, 3840, 4095, QrDecodeLimits.MAX_SIDE_PX, 4097, Int.MAX_VALUE)
    }
}
