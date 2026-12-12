package app.lumio.evm

import app.lensly.core.ur.framesOf
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.UREncoder
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Test

/**
 * A code that is not part of the reply being read gives [SignatureStep.NotPart] once a part is in, so the scan page can say so (#3695). Before the first
 * part such text changes nothing, a repeated frame of the reply is still taken, and a new scan takes the other code.
 */
class SignatureScanNotPartTest {
    private val reply = framesOf(UR("crypto-seed", ByteArray(400) { 1 }), maxFragment = 52).take(3).toList()
    private val other = framesOf(UR("crypto-seed", ByteArray(100) { 2 }), maxFragment = 52).take(2).toList()
    private val single = UREncoder.encode(UR("crypto-seed", ByteArray(16) { 3 }))

    @Test
    fun aFrameOfAnotherAnimatedCodeAfterPartOneIsNotPart() {
        val scan = SignatureScan()
        assertIs<SignatureStep.Reading>(scan.onText(reply[0]))
        assertEquals(SignatureStep.NotPart, scan.onText(other[0]))
    }

    @Test
    fun aSinglePartCodeOrOtherTextAfterPartOneIsNotPart() {
        val scan = SignatureScan()
        assertIs<SignatureStep.Reading>(scan.onText(reply[0]))
        assertEquals(SignatureStep.NotPart, scan.onText(single))
        assertEquals(SignatureStep.NotPart, scan.onText("https://example.com"))
    }

    @Test
    fun beforePartOneNothingChanges() {
        assertEquals(SignatureStep.Ignored, SignatureScan().onText("https://example.com"))
        assertIs<SignatureStep.Complete>(SignatureScan().onText(single))
        assertIs<SignatureStep.Reading>(SignatureScan().onText(other[0]))
    }

    @Test
    fun aRepeatedFrameOfTheReplyIsTaken() {
        val scan = SignatureScan()
        assertIs<SignatureStep.Reading>(scan.onText(reply[0]))
        assertIs<SignatureStep.Reading>(scan.onText(reply[0]))
        assertIs<SignatureStep.Reading>(scan.onText(reply[1]))
        assertIs<SignatureStep.Reading>(scan.onText(reply[1]))
    }

    @Test
    fun theReadGoesOnAfterNotPartAndANewScanTakesTheOtherCode() {
        val scan = SignatureScan()
        scan.onText(reply[0])
        assertEquals(SignatureStep.NotPart, scan.onText(other[0]))
        assertIs<SignatureStep.Reading>(scan.onText(reply[1]))
        assertIs<SignatureStep.Reading>(SignatureScan().onText(other[0]))
    }
}
