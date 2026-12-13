package app.lumio

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.sparrowwallet.hummingbird.Bytewords
import com.sparrowwallet.hummingbird.UR

/**
 * The sign request that the Show page's animated QR code holds, read from the pixels frame by frame, as Lensly reads it. The test draws pixels only with
 * native graphics (`@GraphicsMode`).
 * The parts are put together here, not with `URDecoder`: the Robolectric Android jar carries an older CBOR library that shadows the one it needs.
 */
internal fun ComposeContentTestRule.shownRequest(): UR {
    val code = hasContentDescription("QR code", substring = true)
    waitUntil(timeoutMillis = 10_000) { onAllNodes(code).fetchSemanticsNodes().isNotEmpty() }
    val fragments = sortedMapOf<Long, ByteArray>()
    repeat(MOST_FRAMES) {
        runCatching { read(onNode(code).captureToImage().asAndroidBitmap()) }.getOrNull()?.lowercase()?.let { text ->
            val path = text.removePrefix("ur:").split('/')
            val body = Bytewords.decode(path.last(), Bytewords.Style.MINIMAL)
            if (path.size == 2) return UR(path[0], body)
            // A part of an animated code: [sequence number, fragment count, message length, checksum, fragment]. Parts 1 to the count are the message.
            var at = 1
            fun head(): Long {
                val info = body[at++].toInt() and 0x1f
                if (info < 24) return info.toLong()
                var value = 0L
                repeat(1 shl (info - 24)) { value = value * 256 + (body[at++].toInt() and 0xff) }
                return value
            }
            val (number, count, length) = listOf(head(), head(), head())
            head()
            val size = head().toInt()
            if (number <= count) fragments[number] = body.copyOfRange(at, at + size)
            if (fragments.size.toLong() == count) return UR(path[0], fragments.values.reduce(ByteArray::plus).copyOf(length.toInt()))
        }
        mainClock.advanceTimeBy(FRAME_MILLIS)
    }
    throw AssertionError("The QR code was not read in $MOST_FRAMES frames.")
}

private fun read(bitmap: Bitmap): String {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
    return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
}

private const val MOST_FRAMES = 60
private const val FRAME_MILLIS = 200L
