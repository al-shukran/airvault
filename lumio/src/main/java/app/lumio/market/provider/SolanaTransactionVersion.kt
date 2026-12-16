package app.lumio.market.provider

import app.airvault.chains.solana.signer.MalformedSolanaMessageException
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageReader

private const val SIGNATURE_BYTES = 64

/**
 * The message of the serialized [transaction] of a site, or null when it may not be sent to Lensly: it must parse as legacy or version 0, the
 * versions that [SolanaProviderScript] declares and Lensly reads, and have one signature slot for each signer the message names. The message is
 * the last bytes of the transaction, unchanged. Call it before any QR code.
 */
fun solanaMessageOf(transaction: ByteArray): ByteArray? {
    val reader = SolanaMessageReader(transaction)
    return try {
        val signatures = reader.count("the signatures", minBytesEach = SIGNATURE_BYTES)
        reader.bytes(signatures * SIGNATURE_BYTES, "the signatures")
        val bytes = reader.bytes(reader.remaining, "the message")
        val message = SolanaMessage.decode(bytes)
        bytes.takeIf { message is SolanaMessage.Result.Ok && message.message.header.numRequiredSignatures == signatures }
    } catch (e: MalformedSolanaMessageException) {
        null
    }
}

/** Whether the serialized [transaction] of a site may be sent to Lensly, as [solanaMessageOf] reads it. */
fun isSignableSolanaTransaction(transaction: ByteArray): Boolean = solanaMessageOf(transaction) != null
