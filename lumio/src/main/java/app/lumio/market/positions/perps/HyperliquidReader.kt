package app.lumio.market.positions.perps

import app.lumio.evm.EvmSettings
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.portfolio.ChainFamily
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The most requests in flight at once, under Hyperliquid's weight limit per address of 1200 a minute (this read's weigh 2, or 20 for a list). */
private const val PARALLEL = 4

private val JSON_TYPE = "application/json".toMediaType()
private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
private val STATE = setOf("marginSummary", "crossMarginSummary", "crossMaintenanceMarginUsed", "withdrawable", "assetPositions", "time")
private val ENTRY = setOf("type", "position")
private val POSITION = setOf(
    "coin", "szi", "leverage", "entryPx", "positionValue", "unrealizedPnl", "returnOnEquity", "liquidationPx", "marginUsed", "maxLeverage",
    "cumFunding",
)

/**
 * The open perpetual trades of each account and of its sub-accounts, on Hyperliquid's own perpetuals and on every builder-deployed one, as the
 * info endpoint states them.
 *
 * Sources: https://hyperliquid.gitbook.io/hyperliquid-docs/for-developers/api/info-endpoint (subAccounts) and its "perpetuals" page (perpDexs,
 * clearinghouseState, whose "dex" defaults to the first perpetuals only). With Ethereum switched off in [settings], asked on each read, Hyperliquid
 * is not read and no address is sent.
 */
internal class HyperliquidReader(
    private val client: OkHttpClient,
    private val settings: () -> EvmSettings,
    private val nowMs: () -> Long,
    private val url: String = "https://api.hyperliquid.xyz/info",
) : PositionReader {
    override val app = "Hyperliquid"
    override val family = ChainFamily.EVM

    override fun switchedOff(): List<String> = listOfNotNull(ETHEREUM.name.takeIf { ETHEREUM.chainId !in settings().enabled })

    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
        // No address leaves the phone for a network that is switched off.
        val off = switchedOff()
        if (off.isNotEmpty()) return PositionRead.NetworkOff(off)
        return wholeRead(nowMs) {
            coroutineScope {
                val gate = Semaphore(PARALLEL)
                // The first entry is null and stands for Hyperliquid's own perpetuals, whose name is empty.
                val dexes = ask("perpDexs").array().map { if (it is JsonNull) "" else it.obj()["name"].string() }
                require("" in dexes) { "No first perpetuals." }
                accounts.map { account ->
                    async {
                        val subs = gate.withPermit { ask("subAccounts", "user" to account.address) }
                        val users = listOf(account.address) + if (subs is JsonNull) emptyList() else subs.array().map { subAccount(it) }
                        users.flatMap { user -> dexes.map { user to it } }
                            .map { (user, dex) -> async { gate.withPermit { positions(account, ask("clearinghouseState", "user" to user, "dex" to dex)) } } }
                            .awaitAll().flatten()
                    }
                }.awaitAll().flatten()
            }
        }
    }

    private fun subAccount(entry: JsonElement): String = entry.obj()["subAccountUser"].string().also { require(ADDRESS.matches(it)) }

    private suspend fun ask(type: String, vararg fields: Pair<String, String>): JsonElement {
        val body = JsonObject((listOf("type" to type) + fields).associate { it.first to JsonPrimitive(it.second) }).toString()
        return json(client.body(Request.Builder().url(url).post(body.toRequestBody(JSON_TYPE)).build()))
    }

    private fun positions(account: PositionAccount, state: JsonElement): List<Position> =
        state.obj().only(STATE)["assetPositions"].array().mapNotNull { element ->
            val entry = element.obj().only(ENTRY)
            require(entry["type"].string() == "oneWay") { "Unknown position type." }
            val position = entry["position"].obj().only(POSITION)
            val size = position["szi"].decimal()
            if (size.signum() == 0) return@mapNotNull null
            val liquidation = position.getValue("liquidationPx")
            Position.Perp(
                account = account,
                asset = position["coin"].string(),
                long = size.signum() > 0,
                size = size.abs(),
                pnlUsd = position["unrealizedPnl"].decimal().usd(),
                notionalUsd = position["positionValue"].decimal().usd(),
                liquidationUsd = if (liquidation is JsonNull) null else liquidation.decimal().usd(),
            )
        }
}
