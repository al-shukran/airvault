package app.lumio.market.positions.perps

import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.portfolio.ChainFamily
import java.math.BigDecimal
import java.math.BigInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request

/** One network where GMX V2 runs: its DataStore and Reader contracts, and GMX's list of its tokens. */
internal class GmxNetwork(val chain: EvmChain, val dataStore: String, val reader: String, val tokensUrl: String)

private fun network(chainId: Long, name: String, symbol: String, dataStore: String, reader: String, api: String) =
    GmxNetwork(EvmChain(chainId, name, symbol, 18, false, null), dataStore, reader, "https://$api-api.gmxinfra.io/tokens")

/**
 * The networks of GMX V2, with the addresses of https://docs.gmx.io/docs/api/contracts/addresses (read on 2026-12-14). Botanix is left out: GMX no
 * longer supports it. GMX V1 is closed to trading.
 */
internal val GMX_NETWORKS = listOf(
    network(42_161, "Arbitrum One", "ETH", "0xFD70de6b91282D8017aA4E741e9Ae325CAb992d8", "0xAda708aFf0f1D784D28cd8Ff4d6D977fF9599e5D", "arbitrum"),
    network(43_114, "Avalanche", "AVAX", "0x2F0b22339414ADeD7D5F06f9D604c7fF5b2fe3f6", "0x9390285097B4a1997B91F61AF756DCD2509FcD0F", "avalanche"),
    network(4_326, "MegaETH", "ETH", "0xE43C7B694f6b652a9F4A0f275C008d18758Dce35", "0x12c4E1A499f2fFcB55683F682549049e29d70Cba", "megaeth"),
)

/** `getAccountPositions(address dataStore, address account, uint256 start, uint256 end)` */
private const val GET_ACCOUNT_POSITIONS = "0x77cfb162"

/** `getMarket(address dataStore, address market)` */
private const val GET_MARKET = "0x714af34b"

/** The positions asked for in one call: their answer stays under the 64 KiB that the RPC client reads. */
private const val PAGE = 50

/** An account with more pages than this is not read. */
private const val MAX_PAGES = 20

private const val WORD = 64

/**
 * The words of one `Position.Props`: 3 addresses, 15 numbers and the side, as in contracts/position/Position.sol of gmx-synthetics at
 * 5891b295a41bc3d2b383882708d2f52f4eed006e, the commit that the address page links.
 */
private const val POSITION_WORDS = 19
private const val MARKET_WORD = 1
private const val SIZE_USD_WORD = 3
private const val SIZE_TOKENS_WORD = 4
private const val SIDE_WORD = 18

/** GMX writes dollar amounts with 30 decimals. */
private const val USD_DECIMALS = 30
private val HEX = Regex("0x([0-9a-fA-F]{64})+")
private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")

private class Held(val market: String, val sizeUsd: BigInteger, val sizeTokens: BigInteger, val long: Boolean)

private class Token(val symbol: String, val decimals: Int)

/**
 * The open positions of each account on every network of GMX V2, read from GMX's Reader contract through the EVM provider set in Lumio. The size in
 * tokens and in dollars and the side are as the contract holds them. The contract states no profit or loss and no liquidation price (both depend on
 * prices of the moment, which it is not given), so neither is shown. A token's symbol and decimals come from GMX's token list, which is asked only
 * when a position is found and is sent no address. With any of [networks] switched off in [settings], asked on each read, GMX is not read: a read
 * of the others alone would not say what the account holds in GMX.
 */
internal class GmxReader(
    private val client: OkHttpClient,
    private val contracts: ContractReads,
    private val settings: () -> EvmSettings,
    private val nowMs: () -> Long,
    private val networks: List<GmxNetwork> = GMX_NETWORKS,
) : PositionReader {
    override val app = "GMX"
    override val family = ChainFamily.EVM

    override fun switchedOff(): List<String> {
        val enabled = settings().enabled
        return networks.filter { it.chain.chainId !in enabled }.map { it.chain.name }
    }

    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
        // No address leaves the phone for a network that is switched off.
        val off = switchedOff()
        if (off.isNotEmpty()) return PositionRead.NetworkOff(off)
        return wholeRead(nowMs) { coroutineScope { networks.map { async { on(it, accounts) } }.awaitAll().flatten() } }
    }

    private suspend fun on(network: GmxNetwork, accounts: List<PositionAccount>): List<Position> {
        val held = accounts.flatMap { account -> held(network, account).map { account to it } }
        if (held.isEmpty()) return emptyList()
        val tokens = tokens(network)
        val indexes = held.map { it.second.market }.distinct().associateWith { indexToken(network, it) }
        return held.map { (account, position) ->
            val token = tokens.getValue(indexes.getValue(position.market))
            Position.Perp(
                account = account,
                asset = token.symbol,
                long = position.long,
                size = BigDecimal(position.sizeTokens, token.decimals),
                pnlUsd = null,
                notionalUsd = BigDecimal(position.sizeUsd, USD_DECIMALS).usd(),
                liquidationUsd = null,
            )
        }
    }

    private suspend fun held(network: GmxNetwork, account: PositionAccount): List<Held> {
        require(ADDRESS.matches(account.address)) { "Not an EVM address." }
        val all = mutableListOf<Held>()
        for (page in 0 until MAX_PAGES) {
            val data = GET_ACCOUNT_POSITIONS + word(network.dataStore) + word(account.address) + word(page * PAGE) + word((page + 1) * PAGE)
            val words = words(network, data)
            // A dynamic array: its offset, its length, then the structs.
            require(words.size >= 2 && words[0].number() == BigInteger.valueOf(32)) { "Not a list of positions." }
            val count = words[1].number().intValueExact()
            require(count in 0..PAGE && words.size == 2 + count * POSITION_WORDS) { "Not the positions' layout." }
            for (i in 0 until count) {
                val position = words.subList(2 + i * POSITION_WORDS, 2 + (i + 1) * POSITION_WORDS)
                require(position[0].address().equals(account.address, ignoreCase = true)) { "Another account's position." }
                val side = position[SIDE_WORD].number()
                require(side == BigInteger.ZERO || side == BigInteger.ONE) { "Unknown side." }
                val held = Held(position[MARKET_WORD].address(), position[SIZE_USD_WORD].number(), position[SIZE_TOKENS_WORD].number(), side == BigInteger.ONE)
                if (held.sizeTokens.signum() > 0) all += held
            }
            if (count < PAGE) return all
        }
        error("Too many positions.")
    }

    /** The token that the market at [market] tracks: the second of the four addresses that `getMarket` returns. */
    private suspend fun indexToken(network: GmxNetwork, market: String): String {
        val words = words(network, GET_MARKET + word(network.dataStore) + word(market))
        require(words.size == 4 && words[0].address().equals(market, ignoreCase = true)) { "Not a market." }
        return words[1].address()
    }

    private suspend fun words(network: GmxNetwork, data: String): List<String> {
        val result = contracts.call(network.chain, network.reader, data)
        require(HEX.matches(result)) { "Not a contract's answer." }
        return result.substring(2).chunked(WORD)
    }

    /** GMX's tokens of [network], by lowercase address. */
    private suspend fun tokens(network: GmxNetwork): Map<String, Token> =
        json(client.body(Request.Builder().url(network.tokensUrl).build())).obj()["tokens"].array().associate {
            val token = it.obj()
            val decimals = token["decimals"].int()
            require(decimals in 0..USD_DECIMALS) { "Unknown decimals." }
            token["address"].string().lowercase() to Token(token["symbol"].string(), decimals)
        }

    private fun word(value: Int): String = value.toString(16).padStart(WORD, '0')

    private fun word(address: String): String = address.removePrefix("0x").lowercase().padStart(WORD, '0')

    private fun String.number() = BigInteger(this, 16)

    /** The address that the word holds, in lowercase. */
    private fun String.address(): String {
        require(startsWith("0".repeat(WORD - 40))) { "Not an address." }
        return "0x" + takeLast(40).lowercase()
    }
}
