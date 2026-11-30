package app.airvault.core.model

import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * [hexText] and [hex32Upper] are the hex text islands/lean/Hex.lean proves. These tests pin that moving the forms they replaced to them
 * changed no text: each writes exactly what the old form wrote, for bytes of every value and length and for every 32-bit number.
 */
class HexTextTest {
    /** The form `DisplayValue.Bytes` wrote before it moved to [hexText]. */
    private fun oldBytesHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** The form the Bitcoin input sequence wrote before it moved to [hex32Upper]. */
    private fun oldSequenceHex(value: Long): String = String.format(Locale.ROOT, "0x%08X", value)

    @Test
    fun theTextIsTheOneTheOldBytesFormWrote() {
        val random = Random(656)
        repeat(20_000) {
            val bytes = random.nextBytes(random.nextInt(0, 80))
            assertEquals(oldBytesHex(bytes), hexText(bytes), "${bytes.size} bytes")
            assertEquals("0x" + oldBytesHex(bytes), DisplayValue.Bytes(bytes).text())
        }
    }

    @Test
    fun theTextIsTheOneTheOldSequenceFormWrote() {
        val random = Random(656)
        repeat(20_000) {
            val value = random.nextLong(0, 1L shl 32)
            assertEquals(oldSequenceHex(value), "0x" + hex32Upper(value), "$value")
        }
    }

    @Test
    fun edgeValuesKeepTheirText() {
        assertEquals("", hexText(ByteArray(0)))
        assertEquals("000f80ff", hexText(byteArrayOf(0, 15, -128, -1)))
        assertEquals("00000000", hex32Upper(0L))
        assertEquals("FFFFFFFD", hex32Upper(0xFFFFFFFDL))
        assertEquals("FFFFFFFF", hex32Upper(0xFFFFFFFFL))
    }

    @Test
    fun numbersOutsideThirtyTwoBitsAreRefused() {
        assertFailsWith<IllegalArgumentException> { hex32Upper(-1L) }
        assertFailsWith<IllegalArgumentException> { hex32Upper(1L shl 32) }
    }
}
