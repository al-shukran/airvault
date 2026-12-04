package app.airvault.chains.evm.signer

import app.airvault.core.model.FieldPath

/**
 * One value an EVM personal message signature commits to (FS-656-P2). The signer signs the bytes of this field and the review shows them, so
 * both read the same value.
 */
sealed interface EvmMessageField {
    /** The message bytes that EIP-191 (personal_sign) signs, and that the review shows as its Message rows. */
    class Message(val bytes: ByteArray) : EvmMessageField
}

/**
 * The bytes of [field] that are signed and shown. The `when` covers every kind, so a kind added to [EvmMessageField] does not compile until
 * it is read here.
 */
fun messageBytesOf(field: EvmMessageField): ByteArray = when (field) {
    is EvmMessageField.Message -> field.bytes
}

/**
 * The path the review decodes this signed value as, which a row must name (FS-656-P1). The `when` is exhaustive, so a new kind does not compile
 * until it has a path.
 */
internal val EvmMessageField.path: FieldPath
    get() = when (this) {
        is EvmMessageField.Message -> FieldPath("evm.message")
    }
