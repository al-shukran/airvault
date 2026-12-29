package app.lensly.fuzz

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.solana.signer.SolSignRequest
import app.lensly.core.parse.ScanReply
import com.code_intelligence.jazzer.junit.FuzzTest
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource

/**
 * The sandbox scan and the request parsers, for every request type and for a type no app has. The first byte of the input picks the UR type
 * and the rest is its CBOR, so the fuzzer reaches the parsers without having to guess a valid UR checksum.
 */
class SandboxScanFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun aScanOfAnyRequestTypeEndsInAReplyThatCrossesTheWire(bytes: ByteArray) {
        run(bytes)
    }

    @Test
    fun theSeedsReachAnAppRequest() {
        assertTrue(seeds().any { run(it) is ScanReply.App })
    }

    companion object {
        private val UR_TYPES = listOf(EthSignRequest.UR_TYPE, SolSignRequest.UR_TYPE, AlgoSignRequest.UR_TYPE) +
            BtcPsbt.REQUEST_UR_TYPES + "bytes"

        private fun run(input: ByteArray): ScanReply? {
            if (input.size < 2) return null
            return PipelineFuzz.scan(UR_TYPES[(input[0].toInt() and 0xFF) % UR_TYPES.size], input.copyOfRange(1, input.size))
        }

        @JvmStatic
        fun seeds(): List<ByteArray> = UR_TYPES.indices.flatMap { type ->
            (FuzzSeeds.bytes("eth-sign-request") + FuzzSeeds.bytes("algorand")).map { byteArrayOf(type.toByte()) + it }
        }
    }
}
