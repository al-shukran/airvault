package app.airvault.chains.evm.signer

import app.airvault.core.signer.ParseOutcome
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.WireException
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class EvmRequestParserTest {
    private val request = EthSignRequest(
        requestId = null,
        signData = "hello".toByteArray(),
        dataType = DataType.PERSONAL_MESSAGE,
        chainId = null,
        derivationPath = listOf(PathStep(44, true), PathStep(60, true)),
        sourceFingerprint = 0x12345678,
        address = null,
        origin = "sample.example",
    )

    @Test
    fun aParsedRequestReadsBackFromItsBodyWithEveryField() {
        val decoded = EvmRequestBody.decode(EvmRequestBody.encode(ParsedRequest(request, tx = null, call = null)))

        assertEquals(request.signData.toList(), decoded.request.signData.toList())
        assertEquals(DataType.PERSONAL_MESSAGE, decoded.request.dataType)
        assertEquals(request.derivationPath, decoded.request.derivationPath)
        assertEquals(request.sourceFingerprint, decoded.request.sourceFingerprint)
        assertEquals("sample.example", decoded.request.origin)
        assertEquals(null, decoded.tx)
    }

    @Test
    fun aBodyCutShortIsRefusedNotRead() {
        val body = EvmRequestBody.encode(ParsedRequest(request, tx = null, call = null))

        assertFailsWith<WireException> { EvmRequestBody.decode(body.copyOf(body.size - 1)) }
    }

    @Test
    fun aRequestIdOfOtherThanSixteenBytesIsRefusedWhenItIsWritten() {
        val withShortId = EthSignRequest(
            requestId = ByteArray(5),
            signData = request.signData,
            dataType = request.dataType,
            chainId = null,
            derivationPath = request.derivationPath,
            sourceFingerprint = request.sourceFingerprint,
            address = null,
            origin = request.origin,
        )

        assertFailsWith<WireException> { EvmRequestBody.encode(ParsedRequest(withShortId, tx = null, call = null)) }
    }

    @Test
    fun aUrOfAnotherTypeIsRefused() {
        val outcome = EvmRequestParser.parse("crypto-psbt", ByteArray(1), ParserLimits())

        assertEquals("This QR code is not an Ethereum signing request.", assertIs<ParseOutcome.Refused>(outcome).reason)
    }

    @Test
    fun aPayloadOverTheRequestLimitIsRefusedBeforeItIsRead() {
        val payload = ByteArray(EthSignRequest.MAX_PAYLOAD_BYTES + 1)

        val outcome = EvmRequestParser.parse(EthSignRequest.UR_TYPE, payload, ParserLimits())

        assertIs<ParseOutcome.Refused>(outcome)
    }

    // The refusal names the rule only: the scanned signing type never reaches the text the owner reads (#2021).
    @Test
    fun anUnknownSigningTypeIsRefusedThroughTheParserWithNoScannedValue() {
        val outcome = EvmRequestParser.parse(EthSignRequest.UR_TYPE, messageRequest(1L, dataType = 987_654_321L), ParserLimits())

        val reason = assertIs<ParseOutcome.Refused>(outcome).reason
        assertEquals("This request names a signing type Lensly does not read.", reason)
        assertFalse(reason.contains("987654321"), reason)
    }

    @Test
    fun theLargestChainIdARequestCanCarryIsReadNotRefused() {
        for (chainId in listOf(0L, 1L, Long.MAX_VALUE)) {
            val outcome = EvmRequestParser.parse(EthSignRequest.UR_TYPE, messageRequest(chainId), ParserLimits())

            assertIs<ParseOutcome.Parsed>(outcome, "chain id $chainId: $outcome")
        }
    }

    private fun messageRequest(chainId: Long, dataType: Long = DataType.PERSONAL_MESSAGE.wire.toLong()): ByteArray {
        val path = Cbor.Tagged(
            304,
            Cbor.Dict(
                listOf(
                    Cbor.Uint(1) to Cbor.Arr(listOf(Cbor.Uint(44), Cbor.Bool(true), Cbor.Uint(60), Cbor.Bool(true))),
                    Cbor.Uint(2) to Cbor.Uint(0x12345678),
                ),
            ),
        )
        return Cbor.encode(
            Cbor.Dict(
                listOf(
                    Cbor.Uint(2) to Cbor.Bytes("hello".toByteArray()),
                    Cbor.Uint(3) to Cbor.Uint(dataType),
                    Cbor.Uint(4) to Cbor.Uint(chainId),
                    Cbor.Uint(5) to path,
                ),
            ),
        )
    }
}
