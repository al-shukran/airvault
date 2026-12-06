package app.lumio.evm

import app.lensly.core.ur.framesOf
import com.sparrowwallet.hummingbird.Bytewords
import com.sparrowwallet.hummingbird.UR
import kotlin.test.assertIs
import org.junit.Test

/** A multi-part signature whose joined message fails its checksum ends the scan as refused, instead of leaving the camera reading parts. */
class SignatureScanCorruptMultiPartTest {
    private val frames = framesOf(UR("crypto-seed", ByteArray(100)), maxFragment = 52).take(2).toList()

    /** The second part keeps its header and its bytewords checksum, but one byte of its data changes, so the joined message fails its CRC32. */
    private val corrupt: String = run {
        val body = frames[1].substringAfterLast('/')
        val data = Bytewords.decode(body.lowercase(), Bytewords.Style.MINIMAL)
        data[data.size / 2] = (data[data.size / 2] + 1).toByte()
        frames[1].substringBeforeLast('/') + "/" + Bytewords.encode(data, Bytewords.Style.MINIMAL)
    }

    @Test
    fun aSignatureWhoseChecksumFailsIsRefusedInsteadOfKeptReading() {
        val scan = SignatureScan()
        scan.onText(frames[0])
        assertIs<SignatureStep.Refused>(scan.onText(corrupt))
    }
}
