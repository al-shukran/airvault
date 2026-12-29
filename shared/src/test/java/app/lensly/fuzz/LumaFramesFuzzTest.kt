package app.lensly.fuzz

import app.lensly.core.qr.LumaFrames
import com.code_intelligence.jazzer.junit.FuzzTest
import java.nio.ByteBuffer
import kotlin.test.assertContentEquals
import org.junit.jupiter.params.provider.MethodSource

/**
 * The luminance frame copies, on planes of the shapes a camera gives: any size and stride, with the last row ending at its last pixel. The
 * copy holds exactly the pixels of the plane, and a grey frame survives the round trip through ARGB.
 */
class LumaFramesFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun aLumaCopyHoldsThePixelsOfThePlane(bytes: ByteArray) {
        if (bytes.size < HEADER) return
        val width = 1 + (bytes[0].toInt() and 0x3F)
        val height = 1 + (bytes[1].toInt() and 0x3F)
        val pixelStride = 1 + (bytes[2].toInt() and 0x03)
        val rowStride = width * pixelStride + (bytes[3].toInt() and 0x0F)
        val size = rowStride * (height - 1) + (width - 1) * pixelStride + 1
        val plane = ByteArray(size) { bytes[it % bytes.size] }

        val luma = LumaFrames.fromPlane(ByteBuffer.wrap(plane), width, height, rowStride, pixelStride)

        assertContentEquals(ByteArray(width * height) { plane[(it / width) * rowStride + (it % width) * pixelStride] }, luma)
        val argb = IntArray(width * height)
        LumaFrames.toArgb(ByteBuffer.wrap(luma), width, height, width, argb)
        assertContentEquals(luma, LumaFrames.fromArgb(argb, width, height))
    }

    companion object {
        private const val HEADER = 4

        @JvmStatic
        fun seeds(): List<ByteArray> = listOf(
            byteArrayOf(0, 0, 0, 0),
            byteArrayOf(7, 5, 0, 3, 1, 2, -1, -128),
            byteArrayOf(63, 63, 3, 15, 127, 0, -1),
        )
    }
}
