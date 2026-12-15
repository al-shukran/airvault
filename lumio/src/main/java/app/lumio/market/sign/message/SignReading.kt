package app.lumio.market.sign.message

import app.airvault.core.islands.Islands
import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger

/** What Lumio makes of one request to sign a message or typed data: ready for its sheet, or refused before Lensly sees it. */
sealed interface SignReading {
    class Ready(val request: SignBytes, val sheet: SignSheet) : SignReading

    data class Refused(val refusal: SignRefusal) : SignReading
}

/** The bytes of one request as Lensly is asked to sign them, and the check of its reply. */
sealed interface SignBytes {
    /** The frames of the request under [requestId]. */
    fun parts(requestId: ByteArray): List<String>

    /**
     * The signature that [reply] carries, when it answers [requestId] and verifies for the account over exactly the bytes of this request. Throws
     * IllegalArgumentException, with the words to show, for every other reply.
     */
    fun signature(requestId: ByteArray, reply: UR): ByteArray
}

/** The words of a Request Refused sheet: why the request did not reach Lensly, and the line that follows. */
data class SignRefusal(val reason: String, val note: String = NOTHING_SIGNED) {
    companion object {
        private const val NOTHING_SIGNED = "Nothing was signed."

        fun unreadable(host: String) = SignRefusal("Lumio could not read what $host asked you to sign, so it did not pass it to Lensly.")

        fun otherNetwork(host: String, chainId: BigInteger, connectedName: String) = SignRefusal(
            "$host asked you to sign data for a network with chain ID $chainId. This connection is on $connectedName, " +
                "so Lumio did not pass it to Lensly.",
        )

        fun solanaMessage(host: String) = SignRefusal(
            "$host asked you to sign a plain message. Lensly reads Solana messages only in the off-chain message format, " +
                "so Lumio did not pass it to Lensly.",
            "A sign-in that needs this message cannot finish.",
        )

        fun solanaSigners(host: String) = SignRefusal(
            "$host asked you to sign a message that does not name this account first and only once in its list of signers. " +
                "Lumio passes Lensly only a message that does, so it did not pass this one.",
            "A sign-in that needs this message cannot finish.",
        )
    }
}

/** What a sign sheet shows of the bytes: its [title], the [warnings] that come first, and the [notes] of its footer. */
sealed interface SignSheet {
    val title: String
    val warnings: List<String>
    val notes: List<String>
}

/** The Sign a Message sheet. [message] is the text as sent, or the bytes as hex when they are not printable text; [label] names it. */
data class MessageSheet(
    override val title: String,
    override val warnings: List<String>,
    val label: String,
    val message: String,
    override val notes: List<String>,
) : SignSheet {
    /** True when [message] is the hex of bytes that are not printable text. */
    val isHex: Boolean get() = label != "Message"
}

/**
 * The Sign Typed Data sheet. [network] is the connected network's name, or "Any Chain" when the domain names no chain. [signingFor] is the domain's
 * name and [verifyingContract] its contract, when it has them. [domain] holds every other member of the domain, and [fields] every signed value of
 * the message, of the type [primaryType].
 */
data class TypedDataSheet(
    override val title: String,
    override val warnings: List<String>,
    val network: String,
    val signingFor: SignField?,
    val verifyingContract: String?,
    val domain: List<SignField>,
    val primaryType: String,
    val fields: List<SignField>,
    override val notes: List<String>,
) : SignSheet

/** One signed value: its [name], with the path to a nested one, and its [value]. [note] says why a text is shown as bytes. */
data class SignField(val name: String, val value: String, val kind: Kind, val note: String? = null) {
    enum class Kind { TEXT, ADDRESS, NUMBER, BOOL, BYTES, EMPTY }
}

internal const val ORIGIN = "Lumio"
internal const val NOT_A_SIGNATURE = "This code is not a signature from Lensly."
private const val OTHER_REQUEST = "This signature is for a different request."
private const val OTHER_ACCOUNT = "This signature does not match the account. Scan the reply Lensly shows for this request."

/** Takes the same island decision as a send does on the three facts of a reply, and throws the refusal's words. */
internal fun requireAccepted(answersThisRequest: Boolean, verifies: Boolean, paired: Boolean) {
    val verdict = PairedSignature.decide(answersThisRequest = answersThisRequest, signatureVerifies = verifies, signerIsPairedAccount = paired) {}
    if (verdict is Verdict.Refused) {
        throw IllegalArgumentException(if ((verdict.reasons and Islands.OTHER_REQUEST) != 0) OTHER_REQUEST else OTHER_ACCOUNT)
    }
}
