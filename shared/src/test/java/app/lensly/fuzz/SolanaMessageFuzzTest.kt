package app.lensly.fuzz

import app.airvault.chains.solana.signer.MalformedSolanaMessageException
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaOffchainMessage
import app.airvault.chains.solana.signer.parseSolanaMessage
import app.lensly.core.solana.SolanaVectors
import com.code_intelligence.jazzer.junit.FuzzTest
import org.junit.jupiter.params.provider.MethodSource

/**
 * The Solana message parsers. The decoder and the off-chain parser return their refusal as a value, and [parseSolanaMessage] declares
 * [MalformedSolanaMessageException], so any other exception fails the run.
 */
class SolanaMessageFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun solanaMessageParsersRefuseOnlyAsDeclared(bytes: ByteArray) {
        SolanaMessage.decode(bytes)
        SolanaOffchainMessage.parse(bytes)
        try {
            parseSolanaMessage(bytes)
        } catch (e: MalformedSolanaMessageException) {
            // The declared refusal.
        }
    }

    companion object {
        @JvmStatic
        fun seeds(): List<ByteArray> = SolanaVectors.WELL_FORMED.map { SolanaVectors[it] }
    }
}
