package app.airvault.chains.evm.signer

import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.MalformedPayloadException
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.UUID_TAG
import app.lensly.core.ur.keyPathOf
import app.lensly.core.ur.malformed
import com.sparrowwallet.hummingbird.UR

/** What the wallet wants signed, as key 3 of an eth-sign-request. */
enum class DataType(val wire: Int) {
    /** Unsigned legacy or EIP-155 transaction RLP. */
    TRANSACTION(1),

    /** EIP-712 typed data as JSON. Decoded, but the signer refuses it. */
    TYPED_DATA(2),

    /** personal_sign message bytes. */
    PERSONAL_MESSAGE(3),

    /** EIP-2718 typed transaction: 0x02 followed by RLP. */
    TYPED_TRANSACTION(4);

    companion object {
        fun fromWire(value: Long): DataType? = entries.firstOrNull { it.wire.toLong() == value }
    }
}

/** A parsed ur:eth-sign-request. Optional fields are null when the wallet left them out. */
class EthSignRequest(
    /** 16-byte UUID that the response must echo. Null when the wallet omitted it. */
    val requestId: ByteArray?,
    /** Bytes to sign, at most [MAX_SIGN_DATA_BYTES]. */
    val signData: ByteArray,
    val dataType: DataType,
    val chainId: Long?,
    val derivationPath: List<PathStep>,
    /** Fingerprint of the root key that [derivationPath] is relative to. */
    val sourceFingerprint: Int?,
    /** 20-byte address the wallet asks for. Rabby sends it and MetaMask does not. */
    val address: ByteArray?,
    val origin: String?,
    /**
     * Key 8: the unsigned cancel the wallet asks Lensly to sign with this request (#2806), of the same [dataType], chain and key path. Null
     * when the wallet sent none, as every request before #2806 does. At most [MAX_CANCEL_SIGN_DATA_BYTES], and only for a transaction.
     */
    val cancelSignData: ByteArray? = null,
) {
    /** Outcome of [decode]. Decoding never throws, so every failure comes back as [Rejected]. */
    sealed interface Result {
        class Ok(val request: EthSignRequest) : Result

        class Rejected(val reason: String) : Result
    }

    companion object {
        const val UR_TYPE = "eth-sign-request"

        /** The reason for a scanned UR of another type. It names no type, because the scanned QR code chooses it. */
        const val WRONG_UR_TYPE = "This QR code is not an Ethereum signing request."

        /** Largest signData accepted: 64 KiB. */
        const val MAX_SIGN_DATA_BYTES = ParserLimits.MAX_SIGN_DATA_BYTES

        /** Largest cancel (key 8) accepted: 1 KiB. An EVM cancel (to the sender, value 0, empty data) is about 120 bytes. */
        const val MAX_CANCEL_SIGN_DATA_BYTES = ParserLimits.MAX_CANCEL_SIGN_DATA_BYTES

        // The other fields are small, so the whole payload has a fixed headroom above the sign data and the cancel.
        const val MAX_PAYLOAD_BYTES = ParserLimits.MAX_APP_PAYLOAD_BYTES

        /** Decodes the CBOR payload of an eth-sign-request UR. */
        fun decode(urCbor: ByteArray): Result {
            if (urCbor.size > MAX_PAYLOAD_BYTES) {
                return Result.Rejected("payload exceeds $MAX_PAYLOAD_BYTES bytes")
            }
            return try {
                Result.Ok(parse(urCbor))
            } catch (e: MalformedPayloadException) {
                Result.Rejected(e.message ?: "malformed payload")
            } catch (e: RuntimeException) {
                // Last-resort guard so that no parser bug escapes a QR scan.
                Result.Rejected("malformed payload")
            }
        }

        /** Decodes a scanned UR, refusing any type other than eth-sign-request. */
        fun decode(ur: UR): Result =
            if (ur.type == UR_TYPE) {
                decode(ur.cborBytes)
            } else {
                Result.Rejected(WRONG_UR_TYPE)
            }

        private fun parse(urCbor: ByteArray): EthSignRequest {
            val fields = fieldsOf(Cbor.decodeRequest(urCbor))

            val requestId = fields[1L]?.let { requestIdOf(it) }

            val signData = bytesOf(fields[2L] ?: malformed("signData is missing"), "signData")
            if (signData.isEmpty()) malformed("signData is empty")
            if (signData.size > MAX_SIGN_DATA_BYTES) malformed("signData exceeds $MAX_SIGN_DATA_BYTES bytes")

            val typeValue = uintOf(fields[3L] ?: malformed("dataType is missing"), "dataType")
            val dataType = DataType.fromWire(typeValue) ?: malformed("This request names a signing type Lensly does not read.")

            val chainId = fields[4L]?.let { uintOf(it, "chainId") }

            val (path, sourceFingerprint) = keyPathOf(fields[5L] ?: malformed("derivationPath is missing"))

            val address = fields[6L]?.let {
                bytesOf(it, "address").also { bytes -> if (bytes.size != 20) malformed("address must be 20 bytes") }
            }

            val origin = fields[7L]?.let { textOf(it, "origin") }
            if (origin != null && origin.toByteArray(Charsets.UTF_8).size > ParserLimits.MAX_ORIGIN_BYTES) {
                malformed("origin exceeds ${ParserLimits.MAX_ORIGIN_BYTES} bytes")
            }

            val cancelSignData = fields[8L]?.let { cancelSignDataOf(it, dataType) }

            return EthSignRequest(requestId, signData, dataType, chainId, path, sourceFingerprint, address, origin, cancelSignData)
        }

        /**
         * Key 8, the cancel to sign with the request. Only a transaction has a cancel, and the cancel must hold bytes within its cap; any
         * other key 8 refuses the whole request with the reader fallback sentence, so the cancel adds no refusal text (#2806).
         */
        private fun cancelSignDataOf(item: Cbor, dataType: DataType): ByteArray {
            if (dataType != DataType.TRANSACTION && dataType != DataType.TYPED_TRANSACTION) malformed(READER_FALLBACK)
            val bytes = (item as? Cbor.Bytes)?.value ?: malformed(READER_FALLBACK)
            if (bytes.isEmpty() || bytes.size > MAX_CANCEL_SIGN_DATA_BYTES) malformed(READER_FALLBACK)
            return bytes
        }

        private fun fieldsOf(root: Cbor): Map<Long, Cbor> {
            val dict = root as? Cbor.Dict ?: malformed("payload is not a CBOR map")
            val fields = HashMap<Long, Cbor>()
            for ((key, value) in dict.entries) {
                val number = uintOf(key, "map key")
                if (number !in 1L..8L) malformed(UNKNOWN_REQUEST)
                if (fields.put(number, value) != null) malformed("duplicate map key")
            }
            return fields
        }

        private fun requestIdOf(item: Cbor): ByteArray {
            val inner = if (item is Cbor.Tagged) {
                if (item.tag != UUID_TAG) malformed("requestId must use tag 37")
                item.value
            } else {
                item
            }
            val bytes = bytesOf(inner, "requestId")
            if (bytes.size != 16) malformed("requestId must be 16 bytes")
            return bytes
        }

        private fun uintOf(item: Cbor, name: String): Long =
            (item as? Cbor.Uint ?: malformed("$name must be an unsigned integer")).value

        private fun bytesOf(item: Cbor, name: String): ByteArray =
            (item as? Cbor.Bytes ?: malformed("$name must be a byte string")).value

        private fun textOf(item: Cbor, name: String): String =
            (item as? Cbor.Text ?: malformed("$name must be text")).value
    }
}
