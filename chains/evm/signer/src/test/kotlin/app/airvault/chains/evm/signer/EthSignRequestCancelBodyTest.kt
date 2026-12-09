package app.airvault.chains.evm.signer

import app.airvault.core.signer.ParseOutcome
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.parse.WireException
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import org.web3j.utils.Numeric

/** The cancel of an eth-sign-request (key 8, #2806) on its way through the Parser Sandbox: the parser, the body, and the app reading it back. */
class EthSignRequestCancelBodyTest {
    private val send = Numeric.hexStringToByteArray("02df010701028252089411111111111111111111111111111111111111118080c0")
    private val cancel = Numeric.hexStringToByteArray("02df010701038252089433333333333333333333333333333333333333338080c0")
    private val path = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))

    @Test
    fun aCancelCrossesTheSandboxWithItsRequest() {
        val payload = withCancel(ethRequestCbor(send, DataType.TYPED_TRANSACTION), cancel)

        assertContentEquals(cancel, bodyRequestOf(payload).cancelSignData)
    }

    @Test
    fun aRequestWithoutACancelCrossesWithNone() {
        assertNull(bodyRequestOf(ethRequestCbor(send, DataType.TYPED_TRANSACTION)).cancelSignData)
    }

    /** A malformed key 8 refuses the whole request with the reader fallback sentence: no new refusal text, and nothing is signed. */
    @Test
    fun aMalformedCancelIsRefusedWithTheReaderFallback() {
        val cases = mapOf(
            "empty cancel" to withCancel(ethRequestCbor(send, DataType.TYPED_TRANSACTION), ByteArray(0)),
            "cancel over the cap" to withCancel(ethRequestCbor(send, DataType.TYPED_TRANSACTION), ByteArray(ParserLimits.MAX_CANCEL_SIGN_DATA_BYTES + 1)),
            "cancel of a personal message" to withCancel(ethRequestCbor("hello".toByteArray(), DataType.PERSONAL_MESSAGE, chainId = null), cancel),
        )
        for ((name, payload) in cases) {
            val refused = assertIs<ParseOutcome.Refused>(EvmRequestParser.parse(EthSignRequest.UR_TYPE, payload, ParserLimits()), name)
            assertEquals(READER_FALLBACK, refused.reason, name)
        }
    }

    /** The body reader applies the cancel rules of the eth-sign-request reader, so a body the sandbox should not have written is refused. */
    @Test
    fun theBodyRefusesACancelTheRequestReaderRefuses() {
        val empty = EthSignRequest(null, "hello".toByteArray(), DataType.PERSONAL_MESSAGE, null, path, null, null, null, ByteArray(0))
        val ofAMessage = EthSignRequest(null, "hello".toByteArray(), DataType.PERSONAL_MESSAGE, null, path, null, null, null, cancel)
        for (request in listOf(empty, ofAMessage)) {
            val body = EvmRequestBody.encode(EvmRequestParser.parsedOf(request))
            assertFailsWith<WireException> { EvmRequestBody.decode(body) }
        }
    }

    private fun bodyRequestOf(payload: ByteArray): EthSignRequest {
        val parsed = assertIs<ParseOutcome.Parsed>(EvmRequestParser.parse(EthSignRequest.UR_TYPE, payload, ParserLimits()))
        return EvmRequestBody.decode(parsed.request.body).request
    }

    /** [payload] with key 8 set to [cancel]: the last key, so the map stays in canonical order. */
    private fun withCancel(payload: ByteArray, cancel: ByteArray): ByteArray {
        val fields = assertIs<Cbor.Dict>(Cbor.decode(payload)).entries
        return Cbor.encode(Cbor.Dict(fields + (Cbor.Uint(8L) to Cbor.Bytes(cancel))))
    }
}
