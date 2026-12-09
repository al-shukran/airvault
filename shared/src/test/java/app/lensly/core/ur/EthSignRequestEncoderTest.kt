package app.lensly.core.ur

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.lensly.app.export.partsOf
import com.sparrowwallet.hummingbird.UR
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

class EthSignRequestEncoderTest {
    private val requestId = ByteArray(16) { (0x10 + it).toByte() }
    private val payload = byteArrayOf(0x02) + ByteArray(120) { (it * 7).toByte() }

    private fun requestOf(
        signData: ByteArray = payload,
        path: List<PathStep> = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(3, false)),
        cancel: ByteArray? = null,
    ) = EthSignRequest(
        requestId = requestId,
        signData = signData,
        dataType = DataType.TYPED_TRANSACTION,
        chainId = 11155111L,
        derivationPath = path,
        sourceFingerprint = 0x73c5da0a,
        address = ByteArray(20) { (0xA0 + it).toByte() },
        origin = "Lumio",
        cancelSignData = cancel,
    )

    /** The UR that a camera reads from [parts]. */
    private fun scanned(parts: List<String>): UR {
        val scanner = UrScanner()
        parts.forEach { scanner.receive(it) }
        return assertNotNull(scanner.result())
    }

    @Test
    fun aRequestReadsBackToItsFields() {
        val request = requestOf()

        val parsed = assertIs<EthSignRequest.Result.Ok>(
            EthSignRequest.decode(scanned(partsOf(EthSignRequestEncoder.encode(request)))),
        ).request

        assertContentEquals(requestId, parsed.requestId)
        assertContentEquals(payload, parsed.signData)
        assertEquals(DataType.TYPED_TRANSACTION, parsed.dataType)
        assertEquals(11155111L, parsed.chainId)
        assertEquals(request.derivationPath, parsed.derivationPath)
        assertEquals(0x73c5da0a, parsed.sourceFingerprint)
        assertContentEquals(request.address, parsed.address)
        assertEquals("Lumio", parsed.origin)
    }

    @Test
    fun aLargeRequestIsAnAnimatedCodeThatReadsBack() {
        val large = byteArrayOf(0x02) + ByteArray(900) { (it * 13).toByte() }

        val parts = partsOf(EthSignRequestEncoder.encode(requestOf(signData = large), maxFragment = 100))

        assertTrue(parts.size > 1)
        assertContentEquals(large, assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(scanned(parts))).request.signData)
    }

    @Test
    fun aRequestThatLenslyWouldRefuseIsNotEncoded() {
        assertFailsWith<IllegalArgumentException> { EthSignRequestEncoder.encode(requestOf(path = emptyList())) }
        assertFailsWith<IllegalArgumentException> { EthSignRequestEncoder.encode(requestOf(signData = ByteArray(0))) }
        assertFailsWith<IllegalArgumentException> { EthSignRequestEncoder.encode(requestOf(cancel = ByteArray(0))) }
        assertFailsWith<IllegalArgumentException> {
            EthSignRequestEncoder.encode(requestOf(cancel = ByteArray(EthSignRequest.MAX_CANCEL_SIGN_DATA_BYTES + 1)))
        }
    }

    /**
     * A request without a cancel is written byte for byte as Lumio 1.1.0 writes it, keys 1 to 7 only, so Lensly 1.3.0 (which refuses key 8)
     * still reads it. The pinned bytes are the canonical CBOR of the request, written out by hand.
     */
    @Test
    fun aRequestWithoutACancelKeepsTheReleasedBytes() {
        val payload = scanned(partsOf(EthSignRequestEncoder.encode(compactRequest(cancel = null)))).cborBytes

        assertEquals(RELEASED_REQUEST_HEX, Numeric.toHexStringNoPrefix(payload))
        assertNull(assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(payload)).request.cancelSignData)
    }

    /** A cancel is key 8, after the released keys: the map grows by one entry and the bytes before it do not change (#2806). */
    @Test
    fun aCancelIsKeyEightAfterTheReleasedKeysAndReadsBack() {
        val cancel = Numeric.hexStringToByteArray("02c90180808080808080c0")

        val payload = scanned(partsOf(EthSignRequestEncoder.encode(compactRequest(cancel = cancel)))).cborBytes

        val expected = "a8" + RELEASED_REQUEST_HEX.substring(2) + "08" + "4b" + "02c90180808080808080c0"
        assertEquals(expected, Numeric.toHexStringNoPrefix(payload))
        assertContentEquals(cancel, assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(payload)).request.cancelSignData)
    }

    /** A small request on m/44'/60'/0'/0/0, as Lumio builds a send. */
    private fun compactRequest(cancel: ByteArray?) = EthSignRequest(
        requestId = requestId,
        signData = Numeric.hexStringToByteArray("02c3010203"),
        dataType = DataType.TYPED_TRANSACTION,
        chainId = 1L,
        derivationPath = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false)),
        sourceFingerprint = 0x73c5da0a,
        address = ByteArray(20) { (0xA0 + it).toByte() },
        origin = "Lumio",
        cancelSignData = cancel,
    )

    private companion object {
        /** {1: 37(h'10..1f'), 2: h'02c3010203', 3: 4, 4: 1, 5: 304({1: [44, true, 60, true, 0, true, 0, false, 0, false], 2: 0x73c5da0a}), 6: h'a0..b3', 7: "Lumio"} */
        const val RELEASED_REQUEST_HEX =
            "a701d82550101112131415161718191a1b1c1d1e1f024502c30102030304040105d90130a2018a182cf518" +
                "3cf500f500f400f4021a73c5da0a0654a0a1a2a3a4a5a6a7a8a9aaabacadaeafb0b1b2b307654c756d696f"
    }
}
