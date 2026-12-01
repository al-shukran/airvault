package app.airvault.chains.solana.signer

import app.airvault.core.model.FieldPath
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * One value a Solana off-chain signature commits to: the envelope is the encoding of these four values and nothing else (FS-656-P2).
 * [signedFields] lists every one of a reviewed message, and [OffchainSigned] encodes that list alone. The review turns each kind into its rows
 * with an exhaustive `when` (SolanaReview.kt), so a new kind does not compile until the review shows it.
 */
sealed interface SolanaOffchainField {
    /** The application domain: the 32 bytes that name what the message is for. */
    class ApplicationDomain(val bytes: ByteArray) : SolanaOffchainField

    /** The format of the message text, which sets its format byte and how the text is encoded. */
    class Format(val format: SolanaOffchainMessage.Format) : SolanaOffchainField

    /** The signers the message names, in the order it gives them. */
    class Signers(val keys: List<ByteArray>) : SolanaOffchainField

    /** The message text, which the envelope carries as its body. */
    class Text(val text: String) : SolanaOffchainField
}

/**
 * The review fields that show this value, for a message that [signer] signs. The `when` has no `else`, so a new kind does not compile until it
 * names its paths, and the review's decoded set is these paths (FS-656-P1). The signers list names this account, shown as the Signer, and
 * any other key, shown as an Other Signer.
 */
fun SolanaOffchainField.paths(signer: ByteArray): Set<FieldPath> = when (this) {
    is SolanaOffchainField.ApplicationDomain -> setOf(Fields.applicationDomain)
    is SolanaOffchainField.Format -> setOf(Fields.format)
    is SolanaOffchainField.Signers ->
        if (keys.all { it.contentEquals(signer) }) setOf(Fields.signer) else setOf(Fields.signer, Fields.otherSigner)
    is SolanaOffchainField.Text -> setOf(Fields.text)
}

/** Every signed value of this message, in the order its envelope encodes them: the application domain, the format, the signers and the text. */
fun SolanaOffchainMessage.signedFields(): List<SolanaOffchainField> = listOf(
    SolanaOffchainField.ApplicationDomain(applicationDomain),
    SolanaOffchainField.Format(format),
    SolanaOffchainField.Signers(signers),
    SolanaOffchainField.Text(text),
)

/**
 * What an off-chain signature covers, built from [fields] and nothing else: the envelope they spell out, in the layout of
 * [SolanaOffchainMessage]. A list that lacks a field, repeats one or puts them out of order is refused, and so is a value the envelope cannot hold.
 */
class OffchainSigned(fields: List<SolanaOffchainField>) {
    /** The envelope, as [SolanaOffchainMessage.parse] reads it. The account signs these. */
    val bytes: ByteArray

    init {
        val domain = fields.getOrNull(0) as? SolanaOffchainField.ApplicationDomain
        val format = fields.getOrNull(1) as? SolanaOffchainField.Format
        val signers = fields.getOrNull(2) as? SolanaOffchainField.Signers
        val message = fields.getOrNull(3) as? SolanaOffchainField.Text
        require(fields.size == 4 && domain != null && format != null && signers != null && message != null) { NOT_IN_ORDER }
        val body = when (format.format) {
            SolanaOffchainMessage.Format.RESTRICTED_ASCII -> message.text.toByteArray(StandardCharsets.US_ASCII)
            SolanaOffchainMessage.Format.LIMITED_UTF8 -> message.text.toByteArray(StandardCharsets.UTF_8)
        }
        require(domain.bytes.size == DOMAIN_BYTES) { NOT_ENCODABLE }
        require(signers.keys.size in 1..MAX_SIGNERS && signers.keys.all { it.size == KEY_BYTES }) { NOT_ENCODABLE }
        require(body.size in 1..MAX_BODY) { NOT_ENCODABLE }
        val out = ByteArrayOutputStream()
        out.write(SolanaOffchainMessage.SIGNING_DOMAIN)
        out.write(SolanaOffchainMessage.HEADER_VERSION)
        out.write(domain.bytes)
        out.write(format.format.wire)
        out.write(signers.keys.size)
        signers.keys.forEach { out.write(it) }
        out.write(body.size and 0xff)
        out.write(body.size shr 8)
        out.write(body)
        bytes = out.toByteArray()
    }
}

private const val NOT_IN_ORDER = "the off-chain fields are not the four kinds in order"
private const val NOT_ENCODABLE = "the off-chain fields do not fit the off-chain message format"
private const val DOMAIN_BYTES = 32
private const val KEY_BYTES = 32
private const val MAX_SIGNERS = 255
private const val MAX_BODY = 65535
