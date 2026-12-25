package app.lensly.core.ur

import app.airvault.chains.evm.signer.EthSignRequest
import app.lensly.app.export.partsOf
import com.sparrowwallet.hummingbird.UR
import java.util.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

class EthSignatureDecoderTest {
    private val requestId = ByteArray(16) { (0x40 + it).toByte() }
    private val signature = ByteArray(65) { (it * 5 + 1).toByte() }.also { it[64] = 1 }

    private fun scanned(parts: List<String>): UR {
        val scanner = UrScanner()
        parts.forEach { scanner.receive(it) }
        return assertNotNull(scanner.result())
    }

    /** The eth-signature UR of a payload with the given fields, as a camera would read it. */
    private fun urOf(vararg fields: Pair<Long, Cbor>): UR = UR(EthSignatureEncoder.UR_TYPE, Cbor.encode(Cbor.Dict(fields.map { Cbor.Uint(it.first) to it.second })))

    @Test
    fun anEncodedSignatureReadsBackItsRequestIdAndSignature() {
        val parsed = assertIs<EthSignature.Result.Ok>(
            EthSignature.decode(scanned(partsOf(EthSignatureEncoder.encode(requestId, signature)))),
        ).signature

        assertContentEquals(requestId, parsed.requestId)
        assertContentEquals(signature, parsed.signature)
        assertEquals(EthSignatureEncoder.DEFAULT_ORIGIN, parsed.origin)
    }

    @Test
    fun aUrOfAnotherTypeIsRejected() {
        val ur = UR(EthSignRequest.UR_TYPE, Cbor.encode(Cbor.Dict(emptyList())))

        assertIs<EthSignature.Result.Rejected>(EthSignature.decode(ur))
    }

    @Test
    fun aRequestIdOfTheWrongLengthIsRejected() {
        val ur = urOf(1L to Cbor.Tagged(37L, Cbor.Bytes(ByteArray(15))), 2L to Cbor.Bytes(signature))

        assertIs<EthSignature.Result.Rejected>(EthSignature.decode(ur))
    }

    @Test
    fun aMissingRequestIdIsRejected() {
        assertIs<EthSignature.Result.Rejected>(EthSignature.decode(urOf(2L to Cbor.Bytes(signature))))
    }

    @Test
    fun aSignatureOutsideTheLengthRangeIsRejected() {
        for (size in listOf(64, 81)) {
            val ur = urOf(1L to Cbor.Tagged(37L, Cbor.Bytes(requestId)), 2L to Cbor.Bytes(ByteArray(size)))
            assertIs<EthSignature.Result.Rejected>(EthSignature.decode(ur), "signature of $size bytes")
        }
    }

    // The refusal names the rule only: the scanned key never reaches the text the owner reads (#2021).
    @Test
    fun aRepeatedMapKeyIsRefusedWithNoScannedValue() {
        val ur = urOf(1L to Cbor.Tagged(37L, Cbor.Bytes(requestId)), 2L to Cbor.Bytes(signature), 987_654_321L to Cbor.Uint(1), 987_654_321L to Cbor.Uint(1))

        val reason = assertIs<EthSignature.Result.Rejected>(EthSignature.decode(ur)).reason

        assertEquals("duplicate map key", reason)
        assertFalse(reason.contains("987654321"), reason)
    }

    /**
     * A key outside 1 to 4 refuses an answer of a Lensly that did not announce pairing feature 2, and is ignored when the pairing announced it: a
     * future Lensly that adds a key stays readable by an older reader whose pairing announced the feature. The refusal names the rule only (#2021).
     */
    @Test
    fun anUnknownMapKeyIsRefusedUnlessThePairingAnnouncedIt() {
        val id = 1L to Cbor.Tagged(37L, Cbor.Bytes(requestId))
        val send = 2L to Cbor.Bytes(signature)
        for (key in listOf(0L, 5L, 1000L, 987_654_321L)) {
            val ur = urOf(id, send, key to Cbor.Uint(1))
            val reason = assertIs<EthSignature.Result.Rejected>(EthSignature.decode(ur)).reason
            assertEquals("unknown map key", reason)
            assertFalse(reason.contains(key.toString()), reason)

            val parsed = assertIs<EthSignature.Result.Ok>(EthSignature.decode(ur, allowUnknownKeys = true)).signature
            assertContentEquals(requestId, parsed.requestId)
            assertContentEquals(signature, parsed.signature)
            assertNull(parsed.origin)
        }
        // An announced Lensly's unknown key still refuses a repeated key.
        val repeated = urOf(id, send, 1000L to Cbor.Uint(1), 1000L to Cbor.Uint(2))
        assertEquals("duplicate map key", assertIs<EthSignature.Result.Rejected>(EthSignature.decode(repeated, allowUnknownKeys = true)).reason)
    }

    /**
     * The answer of a released Lensly: {1: 37(h'9b1d..'), 2: r || s || v, 3: "Lensly"}, as EvmSignResponse writes it at lensly-v1.3.0. It
     * reads as before, with no cancel (#2806). The Keystone answer, with origin "keystone", reads the same way.
     */
    @Test
    fun aReleasedLenslyAnswerReadsWithNoCancel() {
        val released = Numeric.hexStringToByteArray(
            "a301d825509b1deb4d3b7d4bad9bdd2b0d7b3dcb6d025841" +
                "d4f0a7bcd95bba1fbb1051885054730e3f47064288575aacc102fbbf6a9a14daa066991e360d3e3406c20c00a40973eff37c7d641e5b351ec4a99bfe86f335f713" +
                "03664c656e736c79",
        )
        val parsed = assertIs<EthSignature.Result.Ok>(EthSignature.decode(UR(EthSignatureEncoder.UR_TYPE, released))).signature
        assertContentEquals(Numeric.hexStringToByteArray("d4f0a7bcd95bba1fbb1051885054730e3f47064288575aacc102fbbf6a9a14daa066991e360d3e3406c20c00a40973eff37c7d641e5b351ec4a99bfe86f335f713"), parsed.signature)
        assertEquals("Lensly", parsed.origin)
        assertNull(parsed.cancelSignature)

        val scanner = UrScanner()
        assertTrue(scanner.receive(KeystoneVectors.ur("eth-signature.txt")))
        assertNull(assertIs<EthSignature.Result.Ok>(EthSignature.decode(assertNotNull(scanner.result()))).signature.cancelSignature)
    }

    /** A cancel signature written as key 4 reads back beside the signature of the send. */
    @Test
    fun aCancelSignatureReadsBackBesideTheSendSignature() {
        val cancel = ByteArray(65) { (it * 3 + 2).toByte() }.also { it[64] = 0 }

        val parsed = assertIs<EthSignature.Result.Ok>(
            EthSignature.decode(scanned(partsOf(EthSignatureEncoder.encode(requestId, signature, cancelSignature = cancel)))),
        ).signature

        assertContentEquals(signature, parsed.signature)
        assertContentEquals(cancel, parsed.cancelSignature)
    }

    /** A key 4 that is not r || s || v refuses the whole answer, so a broken cancel is never stored beside a send. */
    @Test
    fun aMalformedCancelSignatureRefusesTheAnswer() {
        val id = 1L to Cbor.Tagged(37L, Cbor.Bytes(requestId))
        val send = 2L to Cbor.Bytes(signature)
        val cases = mapOf(
            "cancel of 64 bytes" to Cbor.Bytes(ByteArray(64)),
            "cancel of 81 bytes" to Cbor.Bytes(ByteArray(81)),
            "cancel as text" to Cbor.Text("00"),
            "cancel as an integer" to Cbor.Uint(4),
        )
        for ((name, cancel) in cases) {
            val rejected = assertIs<EthSignature.Result.Rejected>(EthSignature.decode(urOf(id, send, 4L to cancel)), name)
            assertTrue(rejected.reason.startsWith("cancelSignature"), "$name: ${rejected.reason}")
        }
        // Both ends of the length range read.
        for (size in listOf(65, 80)) {
            assertEquals(size, assertIs<EthSignature.Result.Ok>(EthSignature.decode(urOf(id, send, 4L to Cbor.Bytes(ByteArray(size))))).signature.cancelSignature?.size)
        }
    }

    @Test
    fun randomPayloadsAreRejectedOrReadWithoutThrowing() {
        val random = Random(7)
        repeat(500) {
            val bytes = ByteArray(random.nextInt(96)) { random.nextInt().toByte() }
            val result = EthSignature.decode(UR(EthSignatureEncoder.UR_TYPE, bytes))
            assertTrue(result is EthSignature.Result.Ok || result is EthSignature.Result.Rejected)
        }
    }
}
