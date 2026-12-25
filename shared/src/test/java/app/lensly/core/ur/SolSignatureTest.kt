package app.lensly.core.ur

import com.sparrowwallet.hummingbird.UR
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

class SolSignatureTest {

    private val requestIdHex = "9b1deb4d3b7d4bad9bdd2b0d7b3dcb6d"
    private val requestId = Numeric.hexStringToByteArray(requestIdHex)
    private val signatureHex = "d4f0a7bcd95bba1fbb1051885054730e3f47064288575aacc102fbbf6a9a14daa066991e360d3e3406c20c00a40973eff37c7d641e5b351ec4a99bfe86f335f7"
    private val signature = Numeric.hexStringToByteArray(signatureHex)

    // The Keystone sol-signature sample of SolSignatureEncoderTest: key 1 is the tagged request ID, key 2 the 64-byte signature.
    private val keystoneCbor = "a201d825509b1deb4d3b7d4bad9bdd2b0d7b3dcb6d025840$signatureHex"

    private fun ur(cborHex: String): UR = UR(SolSignatureEncoder.UR_TYPE, Numeric.hexStringToByteArray(cborHex))

    private fun rejected(cborHex: String): String = assertIs<SolSignature.Result.Rejected>(SolSignature.decode(ur(cborHex))).reason

    @Test
    fun theKeystoneSampleDecodesToItsRequestIdAndSignature() {
        val decoded = assertIs<SolSignature.Result.Ok>(SolSignature.decode(ur(keystoneCbor))).signature

        assertContentEquals(requestId, decoded.requestId)
        assertContentEquals(signature, decoded.signature)
    }

    @Test
    fun anEncoderFrameDecodesBackThroughTheScanner() {
        val scanner = UrScanner()
        val frame = SolSignatureEncoder.encode(requestId, signature).first()
        assertTrue(scanner.receive(frame))
        val scanned = assertNotNull(scanner.result())

        val decoded = assertIs<SolSignature.Result.Ok>(SolSignature.decode(scanned)).signature

        assertContentEquals(requestId, decoded.requestId)
        assertContentEquals(signature, decoded.signature)
    }

    @Test
    fun aRequestIdWithoutItsTagIsAccepted() {
        val untagged = "a201" + "50" + requestIdHex + "025840" + signatureHex

        val decoded = assertIs<SolSignature.Result.Ok>(SolSignature.decode(ur(untagged))).signature

        assertContentEquals(requestId, decoded.requestId)
    }

    @Test
    fun otherUrTypesAreRejected() {
        val request = UR("sol-sign-request", Numeric.hexStringToByteArray(keystoneCbor))

        assertEquals("This QR code is not a Solana signature.", assertIs<SolSignature.Result.Rejected>(SolSignature.decode(request)).reason)
    }

    // The refusal names the rule only: the scanned key never reaches the text the owner reads (#2021).
    @Test
    fun aRepeatedMapKeyIsRefusedWithNoScannedValue() {
        val key = Cbor.Uint(987_654_321L)
        val bytes = Cbor.encode(
            Cbor.Dict(
                listOf(
                    Cbor.Uint(1) to Cbor.Tagged(37, Cbor.Bytes(requestId)),
                    Cbor.Uint(2) to Cbor.Bytes(signature),
                    key to Cbor.Uint(1),
                    key to Cbor.Uint(1),
                ),
            ),
        )

        val reason = assertIs<SolSignature.Result.Rejected>(SolSignature.decode(UR(SolSignatureEncoder.UR_TYPE, bytes))).reason

        assertEquals("duplicate map key", reason)
        assertFalse(reason.contains("987654321"), reason)
    }

    /**
     * A key outside 1 to 3 refuses an answer of a Lensly that did not announce pairing feature 2, and is ignored when the pairing announced it: a
     * future Lensly that adds a key stays readable by an older reader whose pairing announced the feature. The refusal names the rule only (#2021).
     */
    @Test
    fun anUnknownMapKeyIsRefusedUnlessThePairingAnnouncedIt() {
        val known = listOf(
            Cbor.Uint(1) to Cbor.Tagged(37, Cbor.Bytes(requestId)),
            Cbor.Uint(2) to Cbor.Bytes(signature),
        )
        for (key in listOf(4L, 1000L, 987_654_321L)) {
            val ur = UR(SolSignatureEncoder.UR_TYPE, Cbor.encode(Cbor.Dict(known + (Cbor.Uint(key) to Cbor.Uint(1)))))
            val reason = assertIs<SolSignature.Result.Rejected>(SolSignature.decode(ur)).reason
            assertEquals("unknown map key", reason)
            assertFalse(reason.contains(key.toString()), reason)

            val decoded = assertIs<SolSignature.Result.Ok>(SolSignature.decode(ur, allowUnknownKeys = true)).signature
            assertContentEquals(requestId, decoded.requestId)
            assertContentEquals(signature, decoded.signature)
            assertNull(decoded.cancelSignature)
        }
        // An announced Lensly's unknown key still refuses a repeated key.
        val repeated = UR(SolSignatureEncoder.UR_TYPE, Cbor.encode(Cbor.Dict(known + listOf(Cbor.Uint(1000L) to Cbor.Uint(1), Cbor.Uint(1000L) to Cbor.Uint(2)))))
        assertEquals("duplicate map key", assertIs<SolSignature.Result.Rejected>(SolSignature.decode(repeated, allowUnknownKeys = true)).reason)
    }

    @Test
    fun aMalformedPayloadIsRejected() {
        // Not a map.
        assertTrue(rejected("43010203").contains("not a CBOR map"))
        // The signature is missing.
        assertTrue(rejected("a1" + "01" + "d825" + "50" + requestIdHex).contains("signature"))
        // A 63-byte signature.
        assertTrue(rejected("a201" + "d825" + "50" + requestIdHex + "02" + "583f" + signatureHex.substring(0, 126)).contains("64 bytes"))
        // A 15-byte request ID.
        assertTrue(rejected("a201" + "d825" + "4f" + requestIdHex.substring(0, 30) + "025840" + signatureHex).contains("16 bytes"))
        // The same key twice.
        assertTrue(rejected("a301" + "50" + requestIdHex + "01" + "50" + requestIdHex + "025840" + signatureHex).contains("duplicate"))
    }
}
