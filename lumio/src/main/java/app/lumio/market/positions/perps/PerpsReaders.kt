package app.lumio.market.positions.perps

import app.lumio.evm.ContractReads
import app.lumio.market.positions.PositionReader
import okhttp3.OkHttpClient

/**
 * The readers of open perpetual trades: Hyperliquid and Lighter from their own servers, GMX from its contracts. Reading Hyperliquid or Lighter sends
 * every account's address to that company, so with the marketplace off there is no reader and nothing is asked. [client] bounds each request by its
 * timeouts and follows no redirect, as Lumio's RPC client does.
 */
fun perpsReaders(marketplaceOn: Boolean, client: OkHttpClient, contracts: ContractReads, nowMs: () -> Long = System::currentTimeMillis): List<PositionReader> =
    if (!marketplaceOn) emptyList() else listOf(HyperliquidReader(client, nowMs), LighterReader(client, nowMs), GmxReader(client, contracts, nowMs))
