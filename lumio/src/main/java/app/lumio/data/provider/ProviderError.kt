package app.lumio.data.provider

import kotlinx.serialization.json.JsonElement
import java.net.ConnectException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/**
 * Why a provider call failed. The scheduler reads the class to choose what happens next: cool the provider, try another, or give up.
 */
sealed class ProviderError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The provider refused for rate reasons. [retryAfterMs] is its Retry-After, when it sent one. */
    class RateLimited(val retryAfterMs: Long? = null) : ProviderError("rate limited")

    /** A failure that may pass: a timeout, a server error, a dropped connection. */
    class Transient(cause: Throwable? = null) : ProviderError("transient failure", cause) {
        /**
         * True when a cause shows that the request never left: the host did not resolve, the connection was refused, or the TLS handshake failed. It
         * reads the chain, since a coroutine that recovers a stack trace wraps this error in a copy of itself. An error that carries a suppressed
         * failure of another kind, such as a dropped connection, says an earlier attempt may have sent it, so the answer is false.
         */
        val neverSent: Boolean
            get() {
                val chain = generateSequence(cause) { it.cause }.take(MAX_CAUSES).toList()
                return chain.any { it is NotSent } || chain.any { it.isUnsent() } && chain.none { error -> error.suppressed.any { !it.isUnsent() } }
            }
    }

    /** The provider does not serve this request after all. It is skipped for this request, and this is not a failure. */
    class Unsupported : ProviderError("unsupported request")

    /** The provider has no answer for this request. That is an answer, so it is not retried. */
    class NotFound : ProviderError("not found")

    /** A failure another provider may not share, such as a rejected key. The provider is skipped for this request. */
    open class Fatal(message: String) : ProviderError(message)

    /**
     * A [Fatal] for an answer that was a success (2xx) but cannot be read. The provider may have accepted the request, so the scheduler does not send
     * a [Broadcast] again after it. Every other request treats it as any [Fatal].
     */
    class Unreadable(message: String) : Fatal(message)

    /**
     * The node answered a broadcast that it already holds this exact transaction. That is an acceptance, not a refusal: the caller that knows the
     * transaction's hash answers with it. Any other request treats it as any [Fatal].
     */
    class AlreadyKnown : Fatal("The endpoint already holds this transaction.")

    /**
     * A JSON-RPC error object in the node's own answer that names nothing more specific (no rate limit, no unserved method, no held transaction, no
     * balance or blockhash refusal). For a broadcast it is the node's refusal of the transaction it was sent, such as a gas limit below what it charges.
     * Any other request treats it as any [Fatal]. [reverted] is true when the node says that it ran a call and the contract failed it, which is not so
     * of an error such as a block the node does not hold.
     */
    class JsonRpcError(message: String, val code: Int? = null, val data: JsonElement? = null, val reverted: Boolean = code == 3) : Fatal(message)

    /**
     * An HTTP 400 answered to a broadcast whose body is a Bitcoin node's own error, or algod's transaction pool error, and not [AlreadyKnown]: the node's
     * refusal of the transaction it was sent (#2806), such as a spent input, a fee below what replaces the transaction in its place, or an overlapping
     * lease. A 400 with any other body is a plain [Fatal]. Its words are those of any other 400, and any other request treats it as any [Fatal].
     */
    class BroadcastRefused : Fatal("The provider answered HTTP 400.")
}

/**
 * The mark of a failure that happened before any request left: the scheduler refused the call, or a read that comes before the send failed. A
 * [ProviderError.Transient] that has it as a cause is [ProviderError.Transient.neverSent], and nothing below it in the chain counts as a sign that
 * the network may hold the transaction.
 */
class NotSent(message: String, cause: Throwable? = null) : Exception(message, cause)

private const val MAX_CAUSES = 4

private fun Throwable.isUnsent() = this is UnknownHostException || this is ConnectException || this is SSLHandshakeException
