package app.lumio.market.positions.perps

import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.market.positions.PositionReader
import okhttp3.OkHttpClient

/** Ethereum mainnet, the network Hyperliquid and Lighter read their accounts on. */
internal val ETHEREUM = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)

/**
 * The readers of open perpetual trades: Hyperliquid and Lighter from their own servers, GMX from its contracts. Reading Hyperliquid or Lighter sends
 * every account's address to that company, so with the marketplace off there is no reader and nothing is asked. [client] bounds each request by its
 * timeouts and follows no redirect, as Lumio's RPC client does. [settings] gives the EVM network switches, asked on each read: Hyperliquid and Lighter
 * read Ethereum only while Ethereum is on, and GMX only while all its networks are on.
 */
fun perpsReaders(
    marketplaceOn: Boolean,
    client: OkHttpClient,
    contracts: ContractReads,
    settings: () -> EvmSettings,
    nowMs: () -> Long = System::currentTimeMillis,
): List<PositionReader> =
    if (!marketplaceOn) emptyList() else listOf(
        HyperliquidReader(client, settings, nowMs),
        LighterReader(client, settings, nowMs),
        GmxReader(client, contracts, settings, nowMs),
    )
