package app.airvault.chains.evm.signer

import app.lensly.core.evm.MessageSigner
import app.lensly.core.evm.Secp256k1
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertContentEquals
import org.web3j.crypto.Hash
import org.web3j.utils.Numeric

/**
 * FS-656-P2 for EVM personal messages: the signature is made from the bytes of [EvmMessageField.Message] and nothing else. Each fixture of
 * [EvmPersonalMessageSignedBytesFromReviewTest] is signed through the field, and its signature is pinned to the bytes the signer produced
 * before the field existed, so the field changes no signed byte.
 */
class EvmMessageFieldTest {
    @Test
    fun everyFixtureIsSignedToItsGoldenSignature() {
        for ((name, message, golden) in goldens()) {
            val signature = MessageSigner.signatureOf(EvmMessageField.Message(message)) { digest -> Secp256k1.sign(digest, KEY) }
            assertContentEquals(Numeric.hexStringToByteArray(golden), signature, "$name: signature differs from the golden")
        }
    }

    @Test
    fun theSignedBytesAreTheBytesOfTheField() {
        val message = "hello".toByteArray(StandardCharsets.UTF_8)
        assertContentEquals(message, messageBytesOf(EvmMessageField.Message(message)))
    }

    /** The name, the message bytes and the signature (r, s, v) that the signer produced for them with [KEY] before the field existed. */
    private fun goldens(): List<Triple<String, ByteArray, String>> = listOf(
        Triple("an ASCII text message", "hello".toByteArray(StandardCharsets.UTF_8), "f63c93dc642a4839770b35abf9cb304ac2f1b5463d9a9abd87546feaa0af992e659cf087c433e45c45f6135cb819ab1922c6359dbb1b8c8d7a54141de2cd4beb1b"),
        Triple("a text message that names no chain", "hello".toByteArray(StandardCharsets.UTF_8), "f63c93dc642a4839770b35abf9cb304ac2f1b5463d9a9abd87546feaa0af992e659cf087c433e45c45f6135cb819ab1922c6359dbb1b8c8d7a54141de2cd4beb1b"),
        Triple("bytes that are not UTF-8", byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x00), "aa6aa737da0f8c688bbd8cfe7db771522d15307cab61d5883bf377676f7f41a14eb98900c3db457432a61663b609fbfc2fd67f770be2ced571d4a4a670acefa51b"),
        Triple("an empty message", ByteArray(0), "ff65394fc6cc70eee8e5ee1160dfa355a0484ad2988b65d01aee4bf58288958f082ce5e2c2d9d49130a2b1e8d01850cc00b0f17637f029570420e5a4a8d724fd1c"),
        Triple("a 32-byte printable message", "a".repeat(32).toByteArray(StandardCharsets.UTF_8), "c5fbdc2eccda5561aee6f80271f35a85baf3704280d4589d75d030e0c42ac23e547fef220f674ea9c833951367ab99b1a667871b01d1fe41bb4197fea4da83071b"),
        Triple("a 32-byte hash", Hash.sha3("any safe transaction".toByteArray(StandardCharsets.UTF_8)), "230db08c66d2fe5a16e51803e8bdcfeabb998b529086db1e0ada2fc9779720be789351cad1165b9827238513402d9837e8a71f7b422d9cc2058bf18b7bea132d1c"),
        Triple("multi-byte UTF-8 text", "café".toByteArray(StandardCharsets.UTF_8), "24d395fe1e9d69d8edc9030ff1173e0ad029c267e79475cc4ad7df3c02e9b8a677854e31ea5fe62afba373b7c714cc008d24d69877811a0a0ff9386808fc10711b"),
        Triple("text with a line break and a tab", "Sign in\nto Example\tnow".toByteArray(StandardCharsets.UTF_8), "d8c4b2536e93d6e99632dc82f2698c273cf5f014fc23878d8f126321d1e5a6cf15ae84d1dd47c026310bd57a25b8701df45f373238809f19f28db1a832d5e8071b"),
        Triple("a 300-byte message", "x".repeat(300).toByteArray(StandardCharsets.UTF_8), "da3107ea6c17e72658b4c2cc8041d30a819a0a84638d5cfe2e96c40978e7f8d43f1ff0aab1eedb837ed4bbecd862f2f5c1f092cce0609cdfd7c3b5f205c6546a1c"),
    )

    private companion object {
        /** The EIP-155 specification's example key, which has never held funds. */
        val KEY: ByteArray = Numeric.hexStringToByteArray("0x" + "46".repeat(32))
    }
}
