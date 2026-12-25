package app.lumio.market.sign.message

import app.airvault.chains.evm.signer.DataType
import app.airvault.core.model.printableText
import app.lumio.market.provider.SiteRequest
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

private const val READABLE_WARNING =
    "A signature proves you hold this account, and a site can use it to act for you. Sign only a message from a site you trust."
private const val NOT_TEXT_WARNING = "This message is not readable text, so Lumio cannot say what signing it allows."
private const val HASH_WARNING =
    "This message is 32 bytes long, so it may be a hash. A contract such as a Safe can accept its signature as approval of a transaction " +
        "Lumio cannot show."
private val MESSAGE_NOTES = listOf(
    "Signing sends no transaction. A signed message is not tied to one network.",
    "Read the message on Lensly before you sign.",
)
private val HEX = Regex("(?:[0-9a-fA-F]{2})*")
private const val HASH_BYTES = 32

/**
 * Reads a `personal_sign` of the account at [accountIndex] of the wallet with [fingerprint]. The request names no chain. [mayAddSignatureKeys] is
 * true when the wallet's Lensly may add keys to its signature responses (pairing feature 2).
 */
fun readPersonalSign(request: SiteRequest.PersonalSign, accountIndex: Int, fingerprint: Long, mayAddSignatureKeys: Boolean = false): SignReading {
    val host = request.origin.shown
    val unreadable = SignReading.Refused(SignRefusal.unreadable(host))
    val bytes = messageBytes(request.params.getOrNull(0)) ?: return unreadable
    val eth = ethRequest(ByteArray(16), request.account, accountIndex, fingerprint, null, DataType.PERSONAL_MESSAGE, bytes, host)
    readAsLensly(eth) ?: return unreadable
    val text = printableText(bytes)
    val signing = EvmSignBytes(
        request.account, accountIndex, fingerprint, null, DataType.PERSONAL_MESSAGE, bytes, Sign.getEthereumMessageHash(bytes), host, mayAddSignatureKeys,
    )
    val sheet = MessageSheet(
        title = messageTitle(host),
        warnings = listOfNotNull(
            if (text != null) READABLE_WARNING else NOT_TEXT_WARNING,
            HASH_WARNING.takeIf { bytes.size == HASH_BYTES },
        ),
        label = if (text != null) "Message" else "Message · ${bytes.size} bytes",
        message = text ?: Numeric.toHexString(bytes),
        notes = MESSAGE_NOTES,
    )
    return SignReading.Ready(signing, sheet)
}

/** The sheet of a Solana off-chain message with [text]. Such a message is always printable text. */
internal fun offchainSheet(host: String, text: String) =
    MessageSheet(messageTitle(host), listOf(READABLE_WARNING), "Message", text, MESSAGE_NOTES)

private fun messageTitle(host: String) = "Sign a Message from $host?"

/** The bytes a site sent: the bytes of 0x hex, or the UTF-8 bytes of any other string. Null for anything that is neither. */
private fun messageBytes(param: JsonElement?): ByteArray? {
    val text = (param as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (!text.startsWith("0x", ignoreCase = true)) return utf8Of(text)
    return text.substring(2).takeIf(HEX::matches)?.let(Numeric::hexStringToByteArray)
}

/** The UTF-8 bytes of [text], or null when it has none, as a half of a surrogate pair does: it is not replaced by another character. */
internal fun utf8Of(text: String): ByteArray? = try {
    val buffer: ByteBuffer = Charsets.UTF_8.newEncoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .encode(CharBuffer.wrap(text))
    ByteArray(buffer.remaining()).also(buffer::get)
} catch (e: CharacterCodingException) {
    null
}
