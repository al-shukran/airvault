package app.lumio.market.provider

import app.lumio.market.ConnectionStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The rules every provider of a browser page follows. The WebView passes each message of the injected script to [onMessage]. It serves only the top
 * frame of the https page that [pageUrl] names, and it gives an origin nothing of the wallet until the owner connected it. Permission is read from
 * [connections] on every request, for the current [wallet]. Call it on the thread that [pageUrl] needs.
 */
abstract class PageProvider(
    private val connections: ConnectionStore,
    private val wallet: suspend () -> SiteWallet?,
    private val pageUrl: () -> String?,
    private val handler: SiteRequestHandler,
) {
    private var connecting = false

    /** Handles one message. A message of a frame, of an http page or of another origin than the page's is dropped without an answer. */
    suspend fun onMessage(message: PageMessage, channel: PageChannel) {
        if (!message.isMainFrame) return
        val origin = SiteOrigin.of(message.sourceOrigin) ?: return
        if (!shows(origin)) return
        heard(origin, channel)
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

    /** A message of the page on [origin] arrived, served or not. */
    protected open fun heard(origin: SiteOrigin, channel: PageChannel) {}

    /** The result of the page's call of [method]. @throws ProviderFailure to answer with an error. */
    protected abstract suspend fun answer(origin: SiteOrigin, method: String, params: JsonElement?, channel: PageChannel): JsonElement

    /** Whether two addresses of this chain family name the same account. */
    protected abstract fun sameAddress(first: String, second: String): Boolean

    protected fun shows(origin: SiteOrigin): Boolean = SiteOrigin.of(pageUrl()) == origin

    /** Posts [reply], unless the page moved on from [origin] while the request ran. */
    private fun post(origin: SiteOrigin, channel: PageChannel, reply: String) {
        if (shows(origin)) channel.post(reply)
    }

    /** What [origin] may see in wallet [walletId]: [account], and the chain the site was switched to, null while it never was. */
    protected class Permission(val walletId: String, val account: SiteAccount, val chainId: Long?)

    /** The permission of [origin] in the current wallet, or null. An account that left the wallet holds none. */
    protected suspend fun permission(origin: SiteOrigin): Permission? {
        val open = wallet() ?: return null
        val connected = connections.get(open.id, origin) ?: return null
        val account = open.accounts.firstOrNull { sameAddress(it.address, connected.address) } ?: return null
        return Permission(open.id, account, connected.chainId)
    }

    /** The account [origin] is connected to in the current wallet, or null. */
    suspend fun connectedAccount(origin: SiteOrigin): SiteAccount? = permission(origin)?.account

    /** The chain that the site on [origin] was switched to, or null while it never was. */
    suspend fun switchedChain(origin: SiteOrigin): Long? = permission(origin)?.chainId

    /** Tells the open page what changed since it was last told: after a disconnect, a wallet switch or a network switch. */
    abstract suspend fun refresh()

    /** Asks the owner to connect an account to [origin] and stores the permission. [chainId] is null for a chain that has no id. */
    protected suspend fun askToConnect(origin: SiteOrigin, chainId: Long?): SiteAccount {
        if (connecting) throw alreadyOpen()
        connecting = true
        try {
            val asked = wallet()?.takeIf { it.accounts.isNotEmpty() } ?: throw ProviderFailure(UNAUTHORIZED, "Lumio has no account to connect.")
            val answer = handler.handle(SiteRequest.Connect(origin, chainId))
            if (answer == SiteAnswer.Unsupported) throw unsupported()
            val address = (answer as? SiteAnswer.Connected)?.address ?: throw rejected()
            // No permission is stored for a page that is gone, or for a wallet or account that is no longer the current one.
            val open = wallet()?.takeIf { it.id == asked.id } ?: throw rejected()
            val account = open.accounts.firstOrNull { sameAddress(it.address, address) } ?: throw rejected()
            if (!shows(origin)) throw rejected()
            connections.connect(open.id, origin, account.address)
            return account
        } finally {
            connecting = false
        }
    }

    protected fun rejected() = ProviderFailure(REJECTED, "The request was rejected.")

    protected fun unsupported() = ProviderFailure(UNSUPPORTED, "Lumio does not support this method.")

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

        /** The id at the start of a message as the injected scripts write it. */
        private val LEADING_ID = Regex("""\{"id":"([^"\\]{1,100})"""")
    }
}

/** An EIP-1193 error answered to the page. */
class ProviderFailure(val code: Int, override val message: String, val data: JsonElement? = null) : Exception(message)
