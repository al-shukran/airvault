package app.lensly.core.parse

import app.lensly.core.ur.framesOf
import com.sparrowwallet.hummingbird.Bytewords
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.URDecoder
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Test

class ScanSessionTest {
    @Test
    fun aCodeWhoseChecksumFailsIsRefusedInsteadOfLeftIncomplete() {
        val frames = framesOf(UR("eth-sign-request", ByteArray(100)), maxFragment = 52).take(2).toList()

        // The second part keeps its header and its bytewords checksum, but one byte of its data changes, so the joined message fails its CRC32.
        val body = frames[1].substringAfterLast('/')
        val data = Bytewords.decode(body.lowercase(), Bytewords.Style.MINIMAL)
        data[data.size / 2] = (data[data.size / 2] + 1).toByte()
        val corrupt = frames[1].substringBeforeLast('/') + "/" + Bytewords.encode(data, Bytewords.Style.MINIMAL)

        assertIs<ScanReply.Refused>(ScanSession(id = 1).read(listOf(frames[0], corrupt)))
    }

    @Test
    fun aScanCutOffBeforeTheLastPartOfACallIsRefusedNotCalledNotPart() {
        // Frames that mix in fragment 0 are left out, so the code never completes. A 64-part code is cut off at its 320th distinct
        // frame, so the 321st, the last of this call, is not taken: the reply is the refusal, not "not part of this request".
        val frames = framesOf(UR("bytes", ByteArray(640) { it.toByte() }), maxFragment = 10)
            .filter { 0 !in URDecoder().apply { receivePart(it) }.lastPartIndexes }
            .take(321)
            .toList()
        assertEquals(ScanReply.Refused(CANNOT_BE_READ), ScanSession(id = 1).read(frames))
    }
}
