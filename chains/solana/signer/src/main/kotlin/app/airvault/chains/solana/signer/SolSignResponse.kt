package app.airvault.chains.solana.signer

import app.lensly.core.ur.Cbor

/**
 * The payload of ur:sol-signature, the answer to a sol-sign-request. Key 1 is the request UUID (tag 37) and key 2 is the 64-byte Ed25519
 * signature. Key 3, written only when the request carried a cancel, is the cancel's 64-byte Ed25519 signature (#2806). Like Keystone's, it
 * carries no origin. The core frames the payload as a UR.
 */
object SolSignResponse {
    const val UR_TYPE = "sol-signature"
    const val SIGNATURE_BYTES = 64
    private const val UUID_TAG = 37L
    private const val REQUEST_ID_BYTES = 16

    /**
     * The CBOR payload that answers request [requestId] with [signature], the 64-byte Ed25519 signature over the sign data. [cancelSignature] is
     * the signature over the cancel's message; without it the payload is byte for byte the one released Lensly versions write.
     */
    fun cbor(requestId: ByteArray, signature: ByteArray, cancelSignature: ByteArray? = null): ByteArray {
        require(requestId.size == REQUEST_ID_BYTES) { "requestId must be 16 bytes" }
        require(signature.size == SIGNATURE_BYTES) { "signature must be 64 bytes" }
        require(cancelSignature == null || cancelSignature.size == SIGNATURE_BYTES) { "cancelSignature must be 64 bytes" }
        val fields = mutableListOf<Pair<Cbor, Cbor>>(
            Cbor.Uint(1L) to Cbor.Tagged(UUID_TAG, Cbor.Bytes(requestId)),
            Cbor.Uint(2L) to Cbor.Bytes(signature),
        )
        if (cancelSignature != null) fields += Cbor.Uint(3L) to Cbor.Bytes(cancelSignature)
        return Cbor.encode(Cbor.Dict(fields))
    }
}
