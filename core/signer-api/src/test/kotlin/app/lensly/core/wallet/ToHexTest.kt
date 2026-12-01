package app.lensly.core.wallet

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [toHex] writes what `hexText` writes, which islands/lean/Hex.lean proves reads back to the bytes. These tests pin that moving it there
 * changed no text: it writes exactly what the old form wrote, for bytes of every value and length.
 */
class ToHexTest {
    /** The form [toHex] wrote before it moved to `hexText`. */
    private fun oldHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Test
    fun theTextIsTheOneTheOldFormWrote() {
        val random = Random(656)
        repeat(20_000) {
            val bytes = random.nextBytes(random.nextInt(0, 80))
            assertEquals(oldHex(bytes), bytes.toHex(), "${bytes.size} bytes")
        }
    }

    @Test
    fun edgeBytesKeepTheirText() {
        assertEquals("", ByteArray(0).toHex())
        assertEquals("000f80ff", byteArrayOf(0, 15, -128, -1).toHex())
    }
}
