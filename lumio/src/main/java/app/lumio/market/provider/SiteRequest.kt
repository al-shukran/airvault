package app.lumio.market.provider

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/** What a site asks of the owner. Each request names the [origin] that asked. */
sealed interface SiteRequest {
    val origin: SiteOrigin

    /** A site that holds no permission asks to see an account. [chainId] is the chain an Ethereum page is on, and null for Solana. */
    data class Connect(override val origin: SiteOrigin, val chainId: Long?) : SiteRequest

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
}

/** How a [SiteRequest] ended. */
sealed interface SiteAnswer {
    /** The owner connected [address] to the origin. */
    data class Connected(val address: String) : SiteAnswer

    /** The result of a signing request. */
    data class Signed(val result: JsonElement) : SiteAnswer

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
