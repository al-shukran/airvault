package app.lumio.market.provider

import app.lumio.market.ConnectionStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One account a site can be connected to. */
data class SiteAccount(val name: String, val address: String)

/** The current wallet as sites can use it: [accounts] are its Ethereum accounts. */
data class SiteWallet(val id: String, val accounts: List<SiteAccount>)

/**
 * One message of the page, as the WebView's message listener delivers it. [sourceOrigin] and [isMainFrame] come from the WebView, never from the page.
 */
data class PageMessage(val data: String, val sourceOrigin: String, val isMainFrame: Boolean)

/** The way back to the frame that sent a message: the WebView's reply proxy. */
fun interface PageChannel {
    fun post(message: String)
}

/**
 * The Ethereum provider (EIP-1193) of one browser page. The WebView passes each message of the injected script ([ProviderScript]) to [onMessage].
 * It serves only the top frame of the https page that [pageUrl] names, and it gives an origin nothing of the wallet until the owner connected it.
 * Permission is read from [connections] on every request, for the current [wallet]. Call it on the thread that [pageUrl] needs.
 */
class EvmProvider(
    private val connections: ConnectionStore,
    private val wallet: suspend () -> SiteWallet?,
    private val chainId: () -> Long,
    private val pageUrl: () -> String?,
    private val reads: SiteReads,
    private val handler: SiteRequestHandler,
) {
    /** The last page that sent a message, and the accounts and chain it was last told, so [refresh] reports only a change. */
    private var page: Page? = null

    private class Page(val origin: SiteOrigin, var channel: PageChannel, var accounts: List<String>, var chainId: Long)

    private var connecting = false

    /** Handles one message. A message of a frame, of an http page or of another origin than the page's is dropped without an answer. */
    suspend fun onMessage(message: PageMessage, channel: PageChannel) {
        if (!message.isMainFrame) return
        val origin = SiteOrigin.of(message.sourceOrigin) ?: return
        if (SiteOrigin.of(pageUrl()) != origin) return
        // Events follow the newest message's channel, also when that message is not served.
        page?.takeIf { it.origin == origin }?.channel = channel
        if (message.data.length > MAX_MESSAGE_CHARS) {
            // The script writes the id first, so it is read without reading the rest.
            val id = LEADING_ID.matchAt(message.data, 0)?.groupValues?.get(1) ?: return
            channel.post(failure(id, ProviderFailure(LIMIT_EXCEEDED, "The request is too large.")))
            return
        }
        val call = parse(message.data) ?: return
        val reply = try {
            result(call.id, answer(origin, call.method, call.params, channel))
        } catch (e: CancellationException) {
            // The request was dropped, as the app lock does: the page's call still ends. It says nothing about what was done before the drop.
            post(origin, channel, failure(call.id, ProviderFailure(INTERNAL, "Lumio closed the request before it finished.")))
            throw e
        } catch (e: ProviderFailure) {
            failure(call.id, e)
        } catch (e: Exception) {
            failure(call.id, ProviderFailure(INTERNAL, "Lumio could not complete the request."))
        }
        post(origin, channel, reply)
    }

    /** Posts [reply], unless the page moved on from [origin] while the request ran. */
    private fun post(origin: SiteOrigin, channel: PageChannel, reply: String) {
        if (SiteOrigin.of(pageUrl()) == origin) channel.post(reply)
    }

    /** Tells the page of a change of its account or chain: after a disconnect, a wallet switch or a network switch. */
    suspend fun refresh() {
        val current = page ?: return
        if (SiteOrigin.of(pageUrl()) != current.origin) return
        val chain = chainId()
        val accounts = accountsOf(current.origin)
        if (SiteOrigin.of(pageUrl()) != current.origin) return
        if (chain != current.chainId) {
            current.chainId = chain
            current.channel.post(event("chainChanged", JsonPrimitive(hex(chain))))
        }
        tell(current, accounts)
    }

    private fun tell(current: Page, accounts: List<String>) {
        if (accounts == current.accounts) return
        current.accounts = accounts
        current.channel.post(event("accountsChanged", JsonArray(accounts.map(::JsonPrimitive))))
    }

    private suspend fun answer(origin: SiteOrigin, method: String, params: JsonElement?, channel: PageChannel): JsonElement {
        val accounts = accountsOf(origin)
        val current = page?.takeIf { it.origin == origin }
            ?: Page(origin, channel, accounts, chainId()).also { page = it }
        return when (method) {
            "eth_chainId" -> JsonPrimitive(hex(chainId()))
            "eth_accounts" -> JsonArray(accounts.map(::JsonPrimitive))
            "eth_requestAccounts" -> JsonArray(connect(current, accounts).map(::JsonPrimitive))
            in SIGNING -> sign(origin, method, list(params), accounts)
            in SiteReads.METHODS -> {
                if (accounts.isEmpty()) throw ProviderFailure(UNAUTHORIZED, "Connect to Lumio first.")
                reads.read(chainId(), method, list(params))
            }
            else -> throw unsupported()
        }
    }

    /** The params of a method that reads them: a list, or nothing. EIP-1193 also allows an object, which none of these methods takes. */
    private fun list(params: JsonElement?): JsonArray = when (params) {
        null, JsonNull -> JsonArray(emptyList())
        is JsonArray -> params
        else -> throw ProviderFailure(INVALID_PARAMS, "Invalid params.")
    }

    /** The account [origin] is connected to in the current wallet, or nothing. An account that left the wallet is not connected. */
    private suspend fun accountsOf(origin: SiteOrigin): List<String> {
        val open = wallet() ?: return emptyList()
        val connected = connections.get(open.id, origin) ?: return emptyList()
        return open.accounts.filter { it.address.equals(connected.address, ignoreCase = true) }.map { it.address }.take(1)
    }

    private suspend fun connect(current: Page, accounts: List<String>): List<String> {
        if (accounts.isNotEmpty()) return accounts
        if (connecting) throw alreadyOpen()
        connecting = true
        try {
            val asked = wallet()?.takeIf { it.accounts.isNotEmpty() } ?: throw ProviderFailure(UNAUTHORIZED, "Lumio has no account to connect.")
            val answer = handler.handle(SiteRequest.Connect(current.origin, chainId()))
            if (answer == SiteAnswer.Unsupported) throw unsupported()
            val address = (answer as? SiteAnswer.Connected)?.address ?: throw rejected()
            // No permission is stored for a page that is gone, or for a wallet or account that is no longer the current one.
            val open = wallet()?.takeIf { it.id == asked.id } ?: throw rejected()
            val account = open.accounts.firstOrNull { it.address.equals(address, ignoreCase = true) } ?: throw rejected()
            if (SiteOrigin.of(pageUrl()) != current.origin) throw rejected()
            connections.connect(open.id, current.origin, account.address)
            val connected = listOf(account.address)
            tell(current, connected)
            return connected
        } finally {
            connecting = false
        }
    }

    private suspend fun sign(origin: SiteOrigin, method: String, params: JsonArray, accounts: List<String>): JsonElement {
        val account = accounts.firstOrNull() ?: throw unsupported()
        requireSameAccount(method, params, account)
        val chain = chainId()
        val request = when (method) {
            "eth_signTransaction" -> SiteRequest.SignTransaction(origin, chain, account, params)
            "eth_sendTransaction" -> SiteRequest.SendTransaction(origin, chain, account, params)
            "personal_sign" -> SiteRequest.PersonalSign(origin, chain, account, params)
            else -> SiteRequest.TypedData(origin, chain, account, params)
        }
        return when (val answer = handler.handle(request)) {
            is SiteAnswer.Signed -> answer.result
            SiteAnswer.Rejected -> throw rejected()
            else -> throw unsupported()
        }
    }

    /**
     * Refuses a signing request whose params name another account than [account], so no handler signs with an account the site did not ask for. The
     * name is the `from` of a transaction, the second param of `personal_sign` and the first of `eth_signTypedData_v4`.
     */
    private fun requireSameAccount(method: String, params: JsonArray, account: String) {
        val named = when (method) {
            "personal_sign" -> params.getOrNull(1)
            "eth_signTypedData_v4" -> params.getOrNull(0)
            else -> (params.getOrNull(0) as? JsonObject)?.get("from")
        }
        if (named == null || named == JsonNull) return
        if (named is JsonPrimitive && named.isString && named.content.equals(account, ignoreCase = true)) return
        throw ProviderFailure(UNAUTHORIZED, "The request names an account that is not connected.")
    }

    private class Call(val id: String, val method: String, val params: JsonElement?)

    /** The call in [data], or null when it is not one. Its params are checked where a method uses them, so that every call is answered. */
    private fun parse(data: String): Call? {
        val root = try {
            Json.parseToJsonElement(data) as? JsonObject
        } catch (e: IllegalArgumentException) {
            null
        } ?: return null
        val id = (root["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val method = (root["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return Call(id, method, root["params"])
    }

    private fun result(id: String, value: JsonElement): String = buildJsonObject {
        put("id", id)
        put("result", value)
    }.toString()

    private fun failure(id: String, failure: ProviderFailure): String = buildJsonObject {
        put("id", id)
        put(
            "error",
            buildJsonObject {
                put("code", failure.code)
                put("message", failure.message)
                failure.data?.let { put("data", it) }
            },
        )
    }.toString()

    private fun event(name: String, data: JsonElement): String = buildJsonObject {
        put("event", name)
        put("data", data)
    }.toString()

    private fun rejected() = ProviderFailure(REJECTED, "The request was rejected.")

    private fun unsupported() = ProviderFailure(UNSUPPORTED, "Lumio does not support this method.")

    private fun hex(chain: Long): String = "0x" + chain.toString(16)

    companion object {
        const val REJECTED = 4001
        const val UNAUTHORIZED = 4100
        const val UNSUPPORTED = 4200
        const val PENDING = -32002
        const val INVALID_PARAMS = -32602
        const val INTERNAL = -32603
        const val LIMIT_EXCEEDED = -32005

        /** The answer to a connect request while another one is open. */
        fun alreadyOpen() = ProviderFailure(PENDING, "A connection request is already open.")

        /** The longest message read, well over any contract call a page sends. */
        private const val MAX_MESSAGE_CHARS = 512 * 1024

        /** The id at the start of a message as [ProviderScript] writes it. */
        private val LEADING_ID = Regex("""\{"id":"([^"\\]{1,100})"""")

        /** The methods that need a signature. Every other way to sign, such as `eth_sign`, is unsupported. */
        private val SIGNING = setOf("eth_signTransaction", "eth_sendTransaction", "personal_sign", "eth_signTypedData_v4")
    }
}

/** An EIP-1193 error answered to the page. */
class ProviderFailure(val code: Int, override val message: String, val data: JsonElement? = null) : Exception(message)
