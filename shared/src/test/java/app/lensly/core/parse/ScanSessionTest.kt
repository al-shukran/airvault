package app.lensly.core.parse

import app.lensly.core.ur.framesOf
import com.sparrowwallet.hummingbird.Bytewords
import com.sparrowwallet.hummingbird.UR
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
}
