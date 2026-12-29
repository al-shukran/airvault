package app.lensly.fuzz

import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import com.code_intelligence.jazzer.junit.FuzzTest
import kotlin.test.assertIs
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource
import org.web3j.utils.Numeric

/**
 * The calldata decoder, over static, dynamic, array and tuple parameters. It returns its refusal as a value, so any exception fails the run.
 * The first byte of the input picks the signature and the rest is the calldata.
 */
class AbiDecoderFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun abiDecodeNeverThrows(bytes: ByteArray) {
        run(bytes)
    }

    @Test
    fun everySeedDecodes() {
        seeds().forEachIndexed { index, seed -> assertIs<CallDecode.Ok>(run(seed), "seed $index") }
    }

    companion object {
        private val SIGNATURES = listOf(
            listOf(WhitelistParam("to", "address"), WhitelistParam("amount", "uint256", tokenRef = true)),
            listOf(WhitelistParam("data", "bytes"), WhitelistParam("note", "string")),
            listOf(
                WhitelistParam("values", "uint256[]"),
                WhitelistParam("flags", "bool[2]"),
                WhitelistParam("order", "(address,int8,bytes32)"),
            ),
            listOf(WhitelistParam("calls", "(address,bytes)[]")),
        )

        private fun run(input: ByteArray): CallDecode? {
            if (input.isEmpty()) return null
            val signature = SIGNATURES[(input[0].toInt() and 0xFF) % SIGNATURES.size]
            return AbiDecoder.decode(input.copyOfRange(1, input.size), signature)
        }

        private fun word(hex: String) = hex.padStart(64, '0')

        private fun seed(signature: Int, vararg words: String): ByteArray =
            byteArrayOf(signature.toByte()) + Numeric.hexStringToByteArray("01020304" + words.joinToString(""))

        @JvmStatic
        fun seeds(): List<ByteArray> {
            val address = word("11".repeat(20))
            val two = word("2")
            return listOf(
                seed(0, address, word("1")),
                seed(1, word("40"), word("80"), two, "dead".padEnd(64, '0'), two, "6869".padEnd(64, '0')),
                seed(2, word("c0"), word("1"), word("0"), address, word("5"), "ab".repeat(32), word("1"), word("7")),
                seed(3, word("20"), word("1"), word("20"), address, word("40"), word("0")),
            )
        }
    }
}
