package app.lumio.market.provider

import app.lumio.market.ConnectionStore
import fr.acinq.bitcoin.Base58
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The Solana provider of one browser page, behind the Wallet Standard wallet of [SolanaProviderScript]. [PageProvider] holds the rules of which
 * page is served and which account it sees. It connects only: every signing method answers "unsupported".
 */
class SolanaProvider(
    connections: ConnectionStore,
    wallet: suspend () -> SiteWallet?,
    pageUrl: () -> String?,
    handler: SiteRequestHandler,
) : PageProvider(connections, wallet, pageUrl, handler) {
    /** The last page that sent a served message, and the way back to it. */
    private var page: Pair<SiteOrigin, PageChannel>? = null

    override fun heard(origin: SiteOrigin, channel: PageChannel) {
        page = origin to channel
    }

    /** Tells the page when it holds no permission any more. */
    override suspend fun refresh() {
        val (origin, channel) = page ?: return
        if (connectedAccount(origin) == null && shows(origin)) channel.post("""{"event":"disconnect"}""")
    }

    // A base58 address is case sensitive.
    override fun sameAddress(first: String, second: String): Boolean = first == second

    override suspend fun answer(origin: SiteOrigin, method: String, params: JsonElement?, channel: PageChannel): JsonElement {
        if (method != "connect") throw unsupported()
        // A silent connect only reads the permission: it never opens the sheet.
        val silent = (params as? JsonObject)?.get("silent") == JsonPrimitive(true)
        val account = connectedAccount(origin) ?: if (silent) null else askToConnect(origin, chainId = null)
        return buildJsonObject {
            putJsonArray("accounts") {
                if (account != null) {
                    addJsonObject {
                        put("address", account.address)
                        putJsonArray("publicKey") { Base58.decode(account.address).forEach { add(it.toInt() and 0xFF) } }
                    }
                }
            }
        }
    }
}
