package app.lumio.market.provider

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/** A network as a site's request names it to the owner. */
data class SiteNetwork(val chainId: Long, val name: String)

/** What a site asks of the owner. Each request names the [origin] that asked. */
sealed interface SiteRequest {
    val origin: SiteOrigin

    /** A site that holds no permission asks to see an account. [chainId] is the chain an Ethereum page is on, and null for Solana. */
    data class Connect(override val origin: SiteOrigin, val chainId: Long?) : SiteRequest

    /** A connected site asks to move from the network [from] to [to]. Lumio has both. [account] is the account the site is connected to. */
    data class SwitchNetwork(override val origin: SiteOrigin, val account: SiteAccount, val from: SiteNetwork, val to: SiteNetwork) : SiteRequest

    /** A site asks for a network with a chain ID that Lumio does not have. The owner is told; no answer of theirs adds it. */
    data class UnknownNetwork(override val origin: SiteOrigin, val chainId: Long) : SiteRequest

    /** A site asks [account], the Solana account it is connected to, to sign the serialized [transaction] it built, and with [send] to send it too. */
    class SignSolanaTransaction(override val origin: SiteOrigin, val account: String, val transaction: ByteArray, val send: Boolean) : SiteRequest

    /** A connected Solana site asks to have [message], the bytes it sent, signed by [account]. */
    class SolanaMessage(override val origin: SiteOrigin, val account: String, val message: ByteArray) : SiteRequest

    /** A request that needs a signature from [account], the account the origin is connected to. [params] are the site's own, unchecked. */
    sealed interface Signing : SiteRequest {
        val chainId: Long
        val account: String
        val params: JsonArray
    }

    data class SignTransaction(override val origin: SiteOrigin, override val chainId: Long, override val account: String, override val params: JsonArray) : Signing

    data class SendTransaction(override val origin: SiteOrigin, override val chainId: Long, override val account: String, override val params: JsonArray) : Signing

    data class PersonalSign(override val origin: SiteOrigin, override val chainId: Long, override val account: String, override val params: JsonArray) : Signing

    data class TypedData(override val origin: SiteOrigin, override val chainId: Long, override val account: String, override val params: JsonArray) : Signing

    /** `eth_sign`: a signature on a raw hash. No handler passes it to Lensly. */
    data class SignHash(override val origin: SiteOrigin, override val chainId: Long, override val account: String, override val params: JsonArray) : Signing
}

/** How a [SiteRequest] ended. */
sealed interface SiteAnswer {
    /** The owner connected [address] to the origin. */
    data class Connected(val address: String) : SiteAnswer

    /** The result of a signing request. */
    data class Signed(val result: JsonElement) : SiteAnswer

    /** The owner said yes to a [SiteRequest.SwitchNetwork]. */
    data object Switched : SiteAnswer

    /** The owner said no: EIP-1193 error 4001. */
    data object Rejected : SiteAnswer

    /** Lumio does not serve this request: EIP-1193 error 4200. */
    data object Unsupported : SiteAnswer
}

/**
 * The one place a [SiteRequest] is decided. It suspends while the owner decides, and it is cancelled when the request is dropped. It throws
 * [ProviderFailure] to answer the page with an error that no [SiteAnswer] stands for.
 */
fun interface SiteRequestHandler {
    suspend fun handle(request: SiteRequest): SiteAnswer
}
