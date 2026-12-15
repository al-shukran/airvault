package app.lumio.market.provider

import app.lumio.market.ConnectionStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One account a site can be connected to. */
data class SiteAccount(val name: String, val address: String)

/** The current wallet as sites can use it: [accounts] are its accounts of the site's chain family. */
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
 * [PageProvider] holds the rules of which page is served and which account it sees.
 */
class EvmProvider(
    private val connections: ConnectionStore,
    wallet: suspend () -> SiteWallet?,
    private val chainId: () -> Long,
    pageUrl: () -> String?,
    private val reads: SiteReads,
    /** The name of the network with a chain ID, built in or custom, or null when Lumio does not have it. */
    private val networkName: suspend (Long) -> String? = { null },
    private val handler: SiteRequestHandler,
) : PageProvider(connections, wallet, pageUrl, handler) {
    /** The last page that sent a message, and the accounts and chain it was last told, so [refresh] reports only a change. */
    private var page: Page? = null

    private class Page(val origin: SiteOrigin, var channel: PageChannel, var accounts: List<String>, var chainId: Long)

    override fun sameAddress(first: String, second: String): Boolean = first.equals(second, ignoreCase = true)

    /** Events follow the newest message's channel, also when that message is not served. */
    override fun heard(origin: SiteOrigin, channel: PageChannel) {
        page?.takeIf { it.origin == origin }?.channel = channel
    }

    override suspend fun refresh() {
        val current = page ?: return
        if (!shows(current.origin)) return
        val held = permission(current.origin)
        val chain = chainOf(held)
        val accounts = accountsOf(held)
        if (!shows(current.origin)) return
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

    override suspend fun answer(origin: SiteOrigin, method: String, params: JsonElement?, channel: PageChannel): JsonElement {
        // One read, so the account and the chain of a request belong to the same permission.
        val held = permission(origin)
        val accounts = accountsOf(held)
        val chain = chainOf(held)
        val current = page?.takeIf { it.origin == origin }
            ?: Page(origin, channel, accounts, chain).also { page = it }
        return when (method) {
            "eth_chainId" -> JsonPrimitive(hex(chain))
            "eth_accounts" -> JsonArray(accounts.map(::JsonPrimitive))
            "eth_requestAccounts" -> JsonArray(connect(current, accounts).map(::JsonPrimitive))
            in SIGNING -> sign(origin, method, list(params), accounts, chain)
            in NETWORK_CHANGES -> switchNetwork(origin, list(params))
            in SiteReads.METHODS -> {
                if (accounts.isEmpty()) throw ProviderFailure(UNAUTHORIZED, "Connect to Lumio first.")
                reads.read(chain, method, list(params))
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

    private fun accountsOf(held: Permission?): List<String> = listOfNotNull(held?.account?.address)

    /** The chain a site is on: the one it was switched to, else the one every site starts on. */
    private fun chainOf(held: Permission?): Long = held?.chainId ?: chainId()

    /**
     * `wallet_switchEthereumChain` and `wallet_addEthereumChain`. Only the chain ID is read: what else a site says about a network is ignored, so no
     * site adds or changes one. The owner is asked on every request that would move the site to another network, and no answer is remembered.
     */
    private suspend fun switchNetwork(origin: SiteOrigin, params: JsonArray): JsonElement {
        val target = requestedChain(params)
        val name = networkName(target)
        if (name == null) {
            val answer = handler.handle(SiteRequest.UnknownNetwork(origin, target))
            throw if (answer == SiteAnswer.Unsupported) unsupported() else rejected()
        }
        val asked = permission(origin) ?: throw ProviderFailure(UNAUTHORIZED, "Connect to Lumio first.")
        val from = chainOf(asked)
        if (from == target) return JsonNull
        val request = SiteRequest.SwitchNetwork(origin, asked.account, SiteNetwork(from, networkName(from) ?: "chain $from"), SiteNetwork(target, name))
        val answer = handler.handle(request)
        if (answer == SiteAnswer.Unsupported) throw unsupported()
        if (answer != SiteAnswer.Switched) throw rejected()
        // Nothing is stored for a page that is gone, or for a wallet or account that is no longer the one the owner saw.
        val now = permission(origin)
        if (now == null || now.walletId != asked.walletId || !sameAddress(now.account.address, asked.account.address)) throw rejected()
        if (!shows(origin)) throw rejected()
        connections.setChain(asked.walletId, origin, target)
        refresh()
        return JsonNull
    }

    /** The chain ID of the first param, a `0x` hexadecimal number above zero. */
    private fun requestedChain(params: JsonArray): Long {
        val text = ((params.getOrNull(0) as? JsonObject)?.get("chainId") as? JsonPrimitive)?.takeIf { it.isString }?.content
        return text?.takeIf { CHAIN_ID.matches(it) }?.drop(2)?.toLongOrNull(16)?.takeIf { it > 0 }
            ?: throw ProviderFailure(INVALID_PARAMS, "Invalid params.")
    }

    private suspend fun connect(current: Page, accounts: List<String>): List<String> {
        if (accounts.isNotEmpty()) return accounts
        val connected = listOf(askToConnect(current.origin, chainId()).address)
        tell(current, connected)
        return connected
    }

    private suspend fun sign(origin: SiteOrigin, method: String, params: JsonArray, accounts: List<String>, chain: Long): JsonElement {
        val account = accounts.firstOrNull() ?: throw unsupported()
        requireSameAccount(method, params, account)
        val request = when (method) {
            "eth_signTransaction" -> SiteRequest.SignTransaction(origin, chain, account, params)
            "eth_sendTransaction" -> SiteRequest.SendTransaction(origin, chain, account, params)
            "personal_sign" -> SiteRequest.PersonalSign(origin, chain, account, params)
            "eth_sign" -> SiteRequest.SignHash(origin, chain, account, params)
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

    private fun event(name: String, data: JsonElement): String = buildJsonObject {
        put("event", name)
        put("data", data)
    }.toString()

    private fun hex(chain: Long): String = "0x" + chain.toString(16)

    private companion object {
        val NETWORK_CHANGES = setOf("wallet_switchEthereumChain", "wallet_addEthereumChain")
        val CHAIN_ID = Regex("0x[0-9a-fA-F]+")

        /** The methods that go to the handler as signing requests. `eth_sign` is one so that it is refused on screen. Every other method is unsupported. */
        val SIGNING = setOf("eth_signTransaction", "eth_sendTransaction", "personal_sign", "eth_signTypedData_v4", "eth_sign")
    }
}
