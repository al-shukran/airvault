package app.lensly.fuzz

import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.core.parse.ParserWire
import app.lensly.core.parse.ScanReply
import app.lensly.core.parse.WireException
import com.code_intelligence.jazzer.junit.FuzzTest
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource

/**
 * The decoders of the Parser Sandbox wire. Each documents that a payload its schema or a limit refuses throws [WireException], so any other
 * exception fails the run. The first byte of the input picks the decoder.
 */
class ParserWireFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun theWireDecodersRefuseOnlyWithWireException(bytes: ByteArray) {
        run(bytes)
    }

    @Test
    fun everySeedDecodes() {
        seeds().forEachIndexed { index, seed -> assertTrue(run(seed), "seed $index") }
    }

    companion object {
        private val DECODERS: List<(ByteArray) -> Any> = listOf(
            ParserWire::decodeScanReply,
            ParserWire::decodeScanRequest,
            ParserWire::decodeCallRequest,
            ParserWire::decodeCallReply,
        )

        private fun run(input: ByteArray): Boolean {
            if (input.isEmpty()) return false
            return try {
                DECODERS[(input[0].toInt() and 0xFF) % DECODERS.size](input.copyOfRange(1, input.size))
                true
            } catch (e: WireException) {
                false
            }
        }

        @JvmStatic
        fun seeds(): List<ByteArray> {
            val params = listOf(WhitelistParam("to", "address"), WhitelistParam("amount", "uint256", tokenRef = true))
            return listOf(
                byteArrayOf(0) + ParserWire.encodeScanReply(ScanReply.Refused(UNKNOWN_REQUEST)),
                byteArrayOf(0) + ParserWire.encodeScanReply(ScanReply.Incomplete(0.5)),
                byteArrayOf(1) + ParserWire.encodeScanRequest(1L, 0, listOf("UR:BYTES/AEADAEAD")),
                byteArrayOf(2) + ParserWire.encodeCallRequest(ByteArray(68), params),
                byteArrayOf(3) + ParserWire.encodeCallReply(CallDecode.Refused(AbiDecoder.LENGTH_REFUSAL)),
            )
        }
    }
}
