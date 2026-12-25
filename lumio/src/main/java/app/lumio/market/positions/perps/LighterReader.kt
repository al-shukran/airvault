package app.lumio.market.positions.perps

import app.lumio.evm.EvmSettings
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.portfolio.ChainFamily
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Lighter's error code for an address that has no account. */
private const val NO_ACCOUNT = 21_100
private val POSITION = setOf(
    "market_id", "symbol", "initial_margin_fraction", "open_order_count", "pending_order_count", "position_tied_order_count", "sign", "position",
    "avg_entry_price", "position_value", "unrealized_pnl", "realized_pnl", "liquidation_price", "total_funding_paid_out", "margin_mode",
    "allocated_margin", "total_discount", "margin_set_flag",
)

/**
 * The open perpetual trades of every Lighter account of each Ethereum address (the main account and its sub-accounts), as Lighter states them. A
 * public pool that the address runs is left out: its trades are made with the money of everyone who holds its shares.
 *
 * Source: https://apidocs.lighter.xyz/reference/account-1 and the OpenAPI file of https://github.com/elliottech/lighter-python
 * (`GET /api/v1/account`). With Ethereum switched off in [settings], asked on each read, Lighter is not read and no address is sent.
 */
internal class LighterReader(
    private val client: OkHttpClient,
    private val settings: () -> EvmSettings,
    private val nowMs: () -> Long,
    private val url: String = "https://mainnet.zklighter.elliot.ai/api/v1/account",
) : PositionReader {
    override val app = "Lighter"
    override val family = ChainFamily.EVM

    override fun switchedOff(): List<String> = listOfNotNull(ETHEREUM.name.takeIf { ETHEREUM.chainId !in settings().enabled })

    // One request at a time: Lighter limits how often an address may ask.
    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
        // No address leaves the phone for a network that is switched off.
        val off = switchedOff()
        if (off.isNotEmpty()) return PositionRead.NetworkOff(off)
        return wholeRead(nowMs) { accounts.flatMap { positions(it) } }
    }

    private suspend fun positions(account: PositionAccount): List<Position> {
        val target = url.toHttpUrl().newBuilder()
            .addQueryParameter("by", "l1_address")
            .addQueryParameter("value", account.address)
            .addQueryParameter("active_only", "true")
            .build()
        val answer = client.answer(Request.Builder().url(target).build())
        val root = json(answer.text).obj()
        val code = root["code"].int()
        if (answer.status == 400 && code == NO_ACCOUNT) return emptyList()
        check(answer.status == 200 && code == 200) { "HTTP ${answer.status}" }
        val found = root["accounts"].array()
        val cursor = root["next_cursor"]
        require(cursor == null || cursor is JsonNull || cursor.string().isEmpty()) { "Only a page of the accounts." }
        require(root["total"].int() == found.size) { "Only a part of the accounts." }
        return found.flatMap { of(account, it) }
    }

    private fun of(account: PositionAccount, element: JsonElement): List<Position> {
        val found = element.obj()
        require(found["l1_address"].string().equals(account.address, ignoreCase = true)) { "Another address's account." }
        if (found["pool_info"] is JsonObject) return emptyList()
        return found["positions"].array().mapNotNull { entry ->
            val position = entry.obj().only(POSITION)
            val size = position["position"].decimal()
            require(size.signum() >= 0) { "A size below zero." }
            if (size.signum() == 0) return@mapNotNull null
            val sign = position["sign"].int()
            require(sign == 1 || sign == -1) { "Unknown side." }
            Position.Perp(
                account = account,
                asset = position["symbol"].string(),
                long = sign == 1,
                size = size,
                pnlUsd = position["unrealized_pnl"].decimal().usd(),
                notionalUsd = position["position_value"].decimal().usd(),
                // Zero stands for no liquidation price.
                liquidationUsd = position["liquidation_price"].decimal().takeIf { it.signum() > 0 }?.usd(),
            )
        }
    }
}
