package app.lensly.core.ur

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.solana.signer.SolSignRequest
import app.lensly.fuzz.FuzzSeeds
import com.sparrowwallet.hummingbird.URDecoder
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

/**
 * #1806 and #659: a request parser refuses a payload whose map keys are out of order, and reads the same fields in their canonical
 * order. The Ethereum and Solana payloads are Keystone's test vectors, which are canonical; the Algorand one is the seed of its fuzz target.
 */
class CanonicalRequestTest {

    @Test
    fun ethSignRequestRefusesKeysOutOfOrder() {
        val canonical = URDecoder.decode(KeystoneVectors.ur("eth-sign-request-origin.txt")).cborBytes
        assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(canonical))
        val rejected = assertIs<EthSignRequest.Result.Rejected>(EthSignRequest.decode(reversedEntries(canonical)))
        assertTrue(rejected.reason.contains("strictly increasing"), rejected.reason)
    }

    @Test
    fun solSignRequestRefusesKeysOutOfOrder() {
        val canonical = Numeric.hexStringToByteArray(KEYSTONE_SOL_REQUEST)
        assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(canonical))
        val rejected = assertIs<SolSignRequest.Result.Rejected>(SolSignRequest.decode(reversedEntries(canonical)))
        assertTrue(rejected.reason.contains("strictly increasing"), rejected.reason)
    }

    @Test
    fun algoSignRequestRefusesKeysOutOfOrder() {
        val canonical = FuzzSeeds.bytes("algorand").first()
        assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(canonical))
        val rejected = assertIs<AlgoSignRequest.Result.Rejected>(AlgoSignRequest.decode(reversedEntries(canonical)))
        assertTrue(rejected.reason.contains("strictly increasing"), rejected.reason)
    }

    /** The same top-level fields, written in reverse order. */
    private fun reversedEntries(cbor: ByteArray): ByteArray {
        val root = Cbor.decode(cbor) as Cbor.Dict
        return Cbor.encode(Cbor.Dict(root.entries.reversed()))
    }

    private companion object {
        /** Keystone's sol-sign-request test vector (ur-registry-sol), with its UR decoded to CBOR. */
        const val KEYSTONE_SOL_REQUEST =
            "a501d825509b1deb4d3b7d4bad9bdd2b0d7b3dcb6d02589601000103c8d842a2f17fd7aab608ce2ea535a6e958dffa20caf669b347b911c4171965530f957620b228bae2b94c82ddd4c093983a67365555b737ec7ddc1117e61c72e0000000000000000000000000000000000000000000000000000000000000000010295cc2f1f39f3604718496ea00676d6a72ec66ad09d926e3ece34f565f18d201020200010c0200000000e1f5050000000003d90130a20188182cf51901f5f500f500f5021a123456780568736f6c666c6172650601"
    }
}
