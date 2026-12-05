package app.airvault.core.islands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The room of Lumio's wallet record for the names of a pairing, through the shipped island (FS-661 P1.2d, islands/src/pairing.rs
 * `names_fit`): the record holds 8192 bytes, of which 19 are fixed, and each name takes its bytes and one length byte. The Kani proof
 * of `names_fit` takes at most 4 names, which never fill the record, so the last byte is tested here with fixed numbers.
 */
class PairingNamesFitTest {
    @Test
    fun aRecordFilledToItsLastByteFitsAndOneByteMoreDoesNot() {
        // 19 fixed bytes, a wallet name and a base of 96 bytes each, then 82 names of 96 bytes and one of 26, each after its length byte.
        assertEquals(8192, 19 + 96 + 96 + 82 * (1 + 96) + (1 + 26))
        val full = IntArray(82) { 96 }

        assertTrue(Islands.pairingNamesFit(96, 96, full + 26))
        assertFalse(Islands.pairingNamesFit(96, 96, full + 27))
    }

    @Test
    fun aNameWithNoTextStillTakesItsLengthByte() {
        // Under a wallet name of one byte and no stored base, 8192 - 19 - 1 = 8172 names with no text fill the record.
        assertTrue(Islands.pairingNamesFit(1, 0, IntArray(8172)))
        assertFalse(Islands.pairingNamesFit(1, 0, IntArray(8173)))
    }
}
