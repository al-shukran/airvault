package app.lumio.market.sign.message

import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaOffchainMessage
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.wallet.SolanaWallet
import app.lensly.core.ur.SolSignRequestEncoder
import app.lensly.core.ur.SolSignature
import app.lensly.app.export.partsOf
import app.lensly.core.wallet.Ed25519Signer
import com.sparrowwallet.hummingbird.UR
import java.util.Base64
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Reads a Solana message request of the site [host]: [message] as sent, for the account at [accountIndex] of [accountKeys], the public keys of the
 * wallet's Solana accounts. Only an off-chain message that Lensly's own check takes for that account is passed on. Every released Lensly reads no
 * other form.
 */
fun readSolanaMessage(
    host: String,
    message: ByteArray,
    accountKeys: List<ByteArray>,
    accountIndex: Int,
    fingerprint: Long,
    mayAddSignatureKeys: Boolean = false,
): SignReading {
    val signing = SolanaSignBytes(accountKeys[accountIndex], accountIndex, fingerprint, message.copyOf(), host, mayAddSignatureKeys)
    val parsed = when (val result = SolanaOffchainMessage.parse(message)) {
        is SolanaOffchainMessage.Result.Ok -> result.message
        // Bytes in the off-chain format that cannot be read are not a plain message.
        is SolanaOffchainMessage.Result.Rejected -> return SignReading.Refused(
            if (result.reason == SolanaOffchainMessage.NOT_OFF_CHAIN) SignRefusal.solanaMessage(host) else SignRefusal.unreadable(host),
        )
    }
    // A well-formed off-chain message is refused only for its list of signers.
    if (SolanaRequestCheck.check(signing.request(ByteArray(16)), accountKeys) !is SolanaRequestCheck.Result.Ok) {
        return SignReading.Refused(SignRefusal.solanaSigners(host))
    }
    return SignReading.Ready(signing, offchainSheet(host, parsed.text))
}

/** An off-chain [message] for the Solana account at [accountIndex] with the public key [key]. */
class SolanaSignBytes internal constructor(
    private val key: ByteArray,
    private val accountIndex: Int,
    private val fingerprint: Long,
    private val message: ByteArray,
    private val origin: String,
    private val mayAddSignatureKeys: Boolean = false,
) : SignBytes {
    internal fun request(requestId: ByteArray) = SolSignRequest(
        requestId = requestId,
        signData = message,
        derivationPath = SolanaWallet.pathOf(accountIndex),
        sourceFingerprint = fingerprint.toInt(),
        address = key,
        origin = origin,
        signType = SolSignType.MESSAGE,
        cluster = null,
    )

    override fun parts(requestId: ByteArray): List<String> = partsOf(SolSignRequestEncoder.encode(request(requestId)))

    /** What the site gets for [signature]: it and the message it signs, each in base64. */
    fun result(signature: ByteArray): JsonElement = buildJsonObject {
        put("signedMessage", Base64.getEncoder().encodeToString(message))
        put("signature", Base64.getEncoder().encodeToString(signature))
    }

    override fun signature(requestId: ByteArray, reply: UR): ByteArray {
        val answer = (SolSignature.decode(reply, allowUnknownKeys = mayAddSignatureKeys) as? SolSignature.Result.Ok)?.signature ?: throw IllegalArgumentException(NOT_A_SIGNATURE)
        // The signature is checked against the account's own key, so a valid signature is by the connected account.
        requireAccepted(answer.requestId.contentEquals(requestId), verifies = Ed25519Signer.verify(key, message, answer.signature), paired = true)
        return answer.signature
    }
}
