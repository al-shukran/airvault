package app.lumio.pair

import app.lensly.app.export.PairingCodec
import app.lensly.core.ur.framesOf
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.UREncoder
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Test

/**
 * A code that is not part of the pairing being read gives [ScanStep.NotPart] once a part is in, so the page can say so (#3695). Before the first part
 * such text changes nothing, a repeated frame of the pairing is still taken, and a new scan takes the other code.
 */
class PairScanNotPartTest {
    private val pairing = framesOf(UR(PairingCodec.UR_TYPE, PairingCodec.encode(PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"))), brotli = null)), maxFragment = 20)
        .take(3).toList()
    private val other = framesOf(UR(PairingCodec.UR_TYPE, ByteArray(200) { 7 }), maxFragment = 52).take(2).toList()
    private val single = UREncoder.encode(UR(PairingCodec.UR_TYPE, byteArrayOf(0x01)))

    @Test
    fun aFrameOfAnotherAnimatedCodeAfterPartOneIsNotPart() {
        val scan = PairScan()
        assertIs<ScanStep.Reading>(scan.onText(pairing[0]))
        assertEquals(ScanStep.NotPart, scan.onText(other[0]))
    }

    @Test
    fun aSinglePartCodeOrOtherTextAfterPartOneIsNotPart() {
        val scan = PairScan()
        assertIs<ScanStep.Reading>(scan.onText(pairing[0]))
        assertEquals(ScanStep.NotPart, scan.onText(single))
        assertEquals(ScanStep.NotPart, scan.onText("https://example.com"))
    }

    @Test
    fun beforePartOneNothingChanges() {
        assertEquals(ScanStep.Ignored, PairScan().onText("https://example.com"))
        assertIs<ScanStep.Refused>(PairScan().onText(single))
        assertIs<ScanStep.Reading>(PairScan().onText(other[0]))
    }

    @Test
    fun aRepeatedFrameOfThePairingIsTaken() {
        val scan = PairScan()
        assertIs<ScanStep.Reading>(scan.onText(pairing[0]))
        assertIs<ScanStep.Reading>(scan.onText(pairing[0]))
        assertIs<ScanStep.Reading>(scan.onText(pairing[1]))
        assertIs<ScanStep.Reading>(scan.onText(pairing[1]))
    }

    @Test
    fun theReadGoesOnAfterNotPartAndANewScanTakesTheOtherCode() {
        val scan = PairScan()
        scan.onText(pairing[0])
        assertEquals(ScanStep.NotPart, scan.onText(other[0]))
        assertIs<ScanStep.Reading>(scan.onText(pairing[1]))
        assertIs<ScanStep.Reading>(PairScan().onText(other[0]))
    }
}
