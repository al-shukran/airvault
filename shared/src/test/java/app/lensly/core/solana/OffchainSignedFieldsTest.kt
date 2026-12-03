package app.lensly.core.solana

import app.airvault.chains.solana.signer.OffchainSigned
import app.airvault.chains.solana.signer.SolanaOffchainField
import app.airvault.chains.solana.signer.SolanaOffchainMessage
import app.airvault.chains.solana.signer.signedFields
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/** The envelope that [OffchainSigned] builds from a message's signed fields is the message's own bytes, and a list short of a field is refused. */
class OffchainSignedFieldsTest {

    @Test
    fun theFieldsOfEveryParsedMessageSpellOutItsInputBytes() {
        for (bytes in parsingInputs()) {
            val message = assertIs<SolanaOffchainMessage.Result.Ok>(SolanaOffchainMessage.parse(bytes)).message
            assertContentEquals(bytes, OffchainSigned(message.signedFields()).bytes, "input ${bytes.toList()}")
        }
    }

    @Test
    fun aListMissingTheTextIsRefused() {
        val message = assertIs<SolanaOffchainMessage.Result.Ok>(SolanaOffchainMessage.parse(offchainEnvelope("hello".toByteArray()))).message
        val withoutText = message.signedFields().filterNot { it is SolanaOffchainField.Text }
        assertFailsWith<IllegalArgumentException> { OffchainSigned(withoutText) }
    }

    /** Envelopes that [SolanaOffchainMessageTest] shows parse: both formats, one and two signers, every printable ASCII byte, the longest envelope. */
    private fun parsingInputs(): List<ByteArray> = buildList {
        add(offchainEnvelope("hello".toByteArray(), domain = ByteArray(32) { 5 }, signers = listOf(ByteArray(32) { 1 }, ByteArray(32) { 2 })))
        add(offchainEnvelope(ByteArray(95) { (it + 0x20).toByte() }))
        add(offchainEnvelope("a".repeat(1147).toByteArray(), signers = listOf(ByteArray(32) { 1 })))
        for (text in listOf("Sign in to Example\nNonce 42\n", "\n", "\r\n", "\t", "Café", "中文", "😀")) {
            add(offchainEnvelope(text.toByteArray(Charsets.UTF_8), format = 1))
        }
    }
}
