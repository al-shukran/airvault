package app.lensly.core.ur

import com.sparrowwallet.hummingbird.UR

/**
 * A parsed ur:eth-signature, the answer that [EthSignatureEncoder] writes: the request it echoes, and r || s || v. A scanned UR
 * comes from a QR code, so [decode] treats its CBOR as untrusted input.
 */
class EthSignature(
    /** The 16-byte request ID that the signature echoes. The caller checks it against the request it sent. */
    val requestId: ByteArray,
    /** r (32 bytes) || s (32 bytes) || v. For a typed transaction v is 0 or 1. */
    val signature: ByteArray,
    /** The origin the signer named, such as "Lensly". Null when it named none. */
    val origin: String?,
    /** Key 4: the cancel's r || s || v when the signer signed one with the request (#2806). Null when it signed none. */
    val cancelSignature: ByteArray? = null,
) {
    /** Outcome of [decode]. Decoding never throws, so every failure comes back as [Rejected]. */
    sealed interface Result {
        class Ok(val signature: EthSignature) : Result

        class Rejected(val reason: String) : Result
    }

    companion object {
        /**
         * Decodes a scanned ur:eth-signature. A UR of any other type is rejected. A map key outside 1 to 4 is refused with "unknown map key",
         * unless [allowUnknownKeys] is true: the pairing announced that its Lensly may add keys to its signature responses (feature 2 of
         * version 9, [app.lensly.app.export.PairingCodec.FEATURE_MAY_ADD_SIGNATURE_KEYS]), so such a key is ignored, as an older reader of that
         * Lensly would. A Lensly that did not announce it never sends a key outside 1 to 4, and one that does is refused.
         */
        fun decode(ur: UR, allowUnknownKeys: Boolean = false): Result {
            if (ur.type != EthSignatureEncoder.UR_TYPE) {
                return Result.Rejected("This QR code is not an Ethereum signature.")
            }
            return try {
                Result.Ok(parse(ur.cborBytes, allowUnknownKeys))
            } catch (e: MalformedPayloadException) {
                Result.Rejected(e.message ?: "malformed payload")
            } catch (e: RuntimeException) {
                // Last-resort guard so that no parser bug escapes a QR scan.
                Result.Rejected("malformed payload")
            }
        }

        private fun parse(cbor: ByteArray, allowUnknownKeys: Boolean): EthSignature {
            val dict = Cbor.decode(cbor) as? Cbor.Dict ?: malformed("payload is not a CBOR map")
            val fields = HashMap<Long, Cbor>()
            for ((key, value) in dict.entries) {
                val number = (key as? Cbor.Uint ?: malformed("map key must be an unsigned integer")).value
                if (fields.put(number, value) != null) malformed("duplicate map key")
            }
            // A repeated key refuses as a duplicate first, as it did before unknown keys were refused; a key outside 1 to 4 is refused next.
            if (!allowUnknownKeys && fields.keys.any { it !in 1L..4L }) malformed("unknown map key")

            val requestId = requestIdOf(fields[1L] ?: malformed("requestId is missing"))
            val signature = signatureOf(fields[2L], "signature")
            val origin = fields[3L]?.let { (it as? Cbor.Text ?: malformed("origin must be text")).value }
            // A cancel signature that is there must have the form of one: a broken key 4 refuses the whole answer (#2806).
            val cancelSignature = fields[4L]?.let { signatureOf(it, "cancelSignature") }
            return EthSignature(requestId, signature, origin, cancelSignature)
        }

        /** r || s || v: a byte string of 65 to 80 bytes. */
        private fun signatureOf(item: Cbor?, name: String): ByteArray {
            val bytes = (item as? Cbor.Bytes ?: malformed("$name must be a byte string")).value
            if (bytes.size !in EthSignatureEncoder.MIN_SIGNATURE_BYTES..EthSignatureEncoder.MAX_SIGNATURE_BYTES) {
                malformed("$name must be r || s || v")
            }
            return bytes
        }

        /** The request ID, with or without its tag 37, which must hold 16 bytes. */
        private fun requestIdOf(item: Cbor): ByteArray {
            val inner = if (item is Cbor.Tagged) {
                if (item.tag != UUID_TAG) malformed("requestId must use tag 37")
                item.value
            } else {
                item
            }
            val bytes = (inner as? Cbor.Bytes ?: malformed("requestId must be a byte string")).value
            if (bytes.size != 16) malformed("requestId must be 16 bytes")
            return bytes
        }
    }
}
