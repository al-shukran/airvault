package app.lumio.market.provider

import app.airvault.chains.solana.signer.MalformedSolanaMessageException
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageReader

private const val SIGNATURE_BYTES = 64

/**
 * Whether the serialized [transaction] of a site may be sent to Lensly: its message parses as legacy or version 0, the versions that
 * [SolanaProviderScript] declares and Lensly reads, and it has one signature slot for each signer the message names. Call it before any QR code.
 */
fun isSignableSolanaTransaction(transaction: ByteArray): Boolean {
    val reader = SolanaMessageReader(transaction)
    return try {
        val signatures = reader.count("the signatures", minBytesEach = SIGNATURE_BYTES)
        reader.bytes(signatures * SIGNATURE_BYTES, "the signatures")
        val message = SolanaMessage.decode(reader.bytes(reader.remaining, "the message"))
        message is SolanaMessage.Result.Ok && message.message.header.numRequiredSignatures == signatures
    } catch (e: MalformedSolanaMessageException) {
        false
    }
}
