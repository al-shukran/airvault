package app.lensly.core.solana

import app.airvault.chains.solana.signer.SolanaMessage
import kotlin.test.assertContentEquals
import kotlin.test.assertIs
import org.junit.Test

/**
 * The fixtures the encoder must write back: the twelve well-formed vectors, and the two nonce setups that only vectors.txt carries. The
 * rows of app spl.txt repeat the well-formed vectors, so they add nothing and are left out.
 */
internal val encoderFixtures: List<String> =
    SolanaVectors.WELL_FORMED + listOf("spl-send-nonce-create-ata", "spl-send-nonce-existing-ata")

class SolanaMessageEncoderRoundTripTest {
    /**
     * Decodes each fixture, encodes the decoded message with the production encoder, and expects the original bytes. A change to the framing
     * (the version prefix, the header order, compact-u16 lengths, or the lookups) changes at least one fixture.
     */
    @Test
    fun everyFixtureIsWrittenBackByteForByte() {
        for (name in encoderFixtures) {
            val bytes = SolanaVectors[name]
            val message = assertIs<SolanaMessage.Result.Ok>(SolanaMessage.decode(bytes), name).message
            assertContentEquals(bytes, SolanaMessageEncoder.encode(message), "$name: re-encoded bytes differ")
        }
    }
}
