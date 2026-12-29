package app.lensly.fuzz

import app.airvault.chains.evm.signer.TypedDataParser
import com.code_intelligence.jazzer.junit.FuzzTest
import kotlin.test.assertIs
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource

/**
 * The EIP-712 typed data parser, and the two hashes the signature covers for a document it accepts. The parser returns its refusal as a
 * value and the hashes are defined for every accepted document, so any exception fails the run.
 */
class TypedDataFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun typedDataParseAndHashNeverThrow(bytes: ByteArray) {
        run(bytes)
    }

    @Test
    fun everySeedIsAccepted() {
        seeds().forEachIndexed { index, seed -> assertIs<TypedDataParser.Result.Ok>(run(seed), "seed $index") }
    }

    companion object {
        private fun run(document: ByteArray): TypedDataParser.Result {
            val result = TypedDataParser.parse(document)
            if (result is TypedDataParser.Result.Ok) {
                result.data.domainSeparator()
                result.data.messageHash()
            }
            return result
        }

        private const val DOMAIN = """"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"}]"""
        private const val FLAT = """{"types":{$DOMAIN,"Mail":[{"name":"contents","type":"string"}]},"primaryType":"Mail",""" +
            """"domain":{"name":"Lensly","chainId":1},"message":{"contents":"hello"}}"""
        private const val NESTED = """{"types":{$DOMAIN,"Person":[{"name":"wallet","type":"address"},{"name":"tags","type":"bytes32[]"}],""" +
            """"Mail":[{"name":"to","type":"Person[]"},{"name":"amount","type":"uint256"},{"name":"data","type":"bytes"},""" +
            """{"name":"urgent","type":"bool"}]},"primaryType":"Mail","domain":{"name":"Lensly","chainId":1},""" +
            """"message":{"to":[{"wallet":"0x1111111111111111111111111111111111111111","tags":[]}],""" +
            """"amount":"1000","data":"0xdead","urgent":true}}"""

        @JvmStatic
        fun seeds(): List<ByteArray> = listOf(FLAT, NESTED).map { it.toByteArray() }
    }
}
