package app.lumio.data.provider

import app.lumio.btc.EsploraAddressStats
import app.lumio.btc.EsploraBlock
import app.lumio.btc.EsploraTx
import app.lumio.btc.EsploraTxStatus
import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.ChartFrame
import app.lumio.data.price.PriceSeries
import app.lumio.market.provider.SiteReads
import java.math.BigInteger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/** A Bitcoin address: letters and digits only, so a request can never carry a path separator into a URL. */
private val BTC_ADDRESS = Regex("[A-Za-z0-9]{14,90}")

/** A block hash or a transaction id: 32 bytes in lowercase hex. */
private val BTC_HASH = Regex("[0-9a-f]{64}")

/** An EVM address: 0x and 40 hex digits. */
private val EVM_ADDRESS = Regex("0x[0-9a-fA-F]{40}")

/** Hex data of any length, as a JSON-RPC call sends it: 0x and an even number of hex digits. */
private val HEX_DATA = Regex("0x([0-9a-fA-F]{2})*")

/**
 * A typed read or write. The type parameter is the result a provider returns. The router matches each request's [op] against the operations
 * a provider supports. The EVM requests map to JSON-RPC calls in `app.lumio.data.rpc.EvmCalls`.
 */
sealed class Request<T>(val net: NetworkId, val op: OpKey)

/** The height of the chain tip. */
class TipHeight(net: NetworkId) : Request<Long>(net, Ops.BTC_TIP_HEIGHT)

/** The native coin balance of [address] in the chain's base unit, at the latest block. */
class NativeBalance(net: NetworkId, val address: String) : Request<BigInteger>(net, OpKey.on(net, "nativeBalance"))

/**
 * The transaction count of [address]: the nonce of the next transaction when [pending] is true, else the count at the latest block. A pending count
 * below the latest count is refused.
 */
class Nonce(net: NetworkId, val address: String, val pending: Boolean) : Request<Long>(net, Ops.EVM_NONCE)

/** The transaction counts of [address] from one endpoint: the count at the latest block and the pending count. A pending count below the latest is refused. */
class PendingNonce(net: NetworkId, val address: String) : Request<NonceCounts>(net, Ops.EVM_NONCE)

/** The [confirmed] transaction count of an address at the latest block, and its [pending] count, the nonce of its next transaction. */
data class NonceCounts(val confirmed: Long, val pending: Long)

/** The receipt of the transaction [hash] on [net]: null while the network has not included it. */
class TxReceipt(net: NetworkId, val hash: String) : Request<EvmReceipt?>(net, Ops.EVM_RECEIPT)

/**
 * How an EVM transaction ended: [success] is false when the network included it and the transfer reverted. [feeWei] is the gas it paid (gas used times
 * the effective gas price), and [blockNumber] and [blockHash] (lower case) the block that holds it, each null when the receipt does not read it. [logs]
 * are the events it emitted, in order; a log that does not read is left out. [contractAddress] (lower case) is the contract that a creation made, null
 * for any other transaction or when the receipt does not read it.
 */
data class EvmReceipt(
    val success: Boolean,
    val feeWei: BigInteger? = null,
    val blockNumber: Long? = null,
    val blockHash: String? = null,
    val logs: List<EvmLog> = emptyList(),
    val contractAddress: String? = null,
)

/** The transaction [hash] on [net] as the endpoint holds it (`eth_getTransactionByHash`), or null when the endpoint does not know it. */
class TxByHash(net: NetworkId, val hash: String) : Request<EvmTx?>(net, Ops.EVM_TX)

/** Who sent an EVM transaction, to whom, and the native value it moved, in lower case. [to] is null for a contract creation. */
data class EvmTx(val from: String, val to: String?, val valueWei: BigInteger)

/** One event of a receipt: the contract [address] that emitted it, its [topics] and its [data], all in lower-case hex. */
data class EvmLog(val address: String, val topics: List<String>, val data: String)

/**
 * The ERC-20 Approval events that [owners] emitted through the token contracts [tokens] on [net], from block [fromBlock] to [toBlock] (both included),
 * read with `eth_getLogs`. At least one token and one owner, each an EVM address. The answer is read fail-closed in `app.lumio.data.rpc.EvmCalls`: an
 * answer that is not a list of Approval events of the asked tokens and owners in the asked blocks is a malformed answer, never an empty list.
 */
class ApprovalLogs(net: NetworkId, val tokens: List<String>, val owners: List<String>, val fromBlock: Long, val toBlock: Long) :
    Request<List<ApprovalLog>>(net, Ops.EVM_LOGS) {
    init {
        require(tokens.isNotEmpty() && tokens.all { EVM_ADDRESS.matches(it) }) { "Not a list of token contracts." }
        require(owners.isNotEmpty() && owners.all { EVM_ADDRESS.matches(it) }) { "Not a list of owner addresses." }
        require(fromBlock in 0..toBlock) { "Not a block range." }
    }
}

/**
 * One Approval event: [owner] set what [spender] may take of the token [token], in block [blockNumber]. Addresses in lower case. The event's amount is
 * not read: only an allowance read says what a spender may take now. A [permit2] event set an allowance held inside Permit2 (#3341), an ERC-20 one
 * an allowance of the token contract itself.
 */
data class ApprovalLog(val token: String, val owner: String, val spender: String, val blockNumber: Long, val permit2: Boolean = false)

/**
 * The Approval and Permit events of Permit2 (#3341) that name [owners] as owner on [net], from block [fromBlock] to [toBlock] (both included), read
 * with `eth_getLogs` from an endpoint that holds [toBlock]. Each sets what a spender may move of a token through Permit2. At least one owner, each an
 * EVM address. The answer is read fail-closed in `app.lumio.data.rpc.EvmCalls`, as [ApprovalLogs] is.
 */
class Permit2Logs(net: NetworkId, val owners: List<String>, val fromBlock: Long, val toBlock: Long) : Request<List<ApprovalLog>>(net, Ops.EVM_LOGS) {
    init {
        require(owners.isNotEmpty() && owners.all { EVM_ADDRESS.matches(it) }) { "Not a list of owner addresses." }
        require(fromBlock in 0..toBlock) { "Not a block range." }
    }
}

/**
 * The ERC-20 Approval events of [owner] on [net] from block 0 to [toBlock], as an explorer indexes them: the Etherscan-compatible
 * `module=logs&action=getLogs` of Etherscan V2, Blockscout and Routescan (#2762 D1). One page of at most [PAGE] events, so the answer can stop short of
 * the newest ones. It only proposes: the approvals scan shows a pair it names only after an allowance read over RPC, and its own event read over RPC
 * still decides whether a network is complete. The answer is read fail-closed in `app.lumio.data.provider.explorer`.
 */
class IndexedApprovalLogs(net: NetworkId, val owner: String, val toBlock: Long) : Request<List<ApprovalLog>>(net, Ops.EVM_INDEXED_LOGS) {
    init {
        require(EVM_ADDRESS.matches(owner)) { "Not an owner address." }
        require(toBlock >= 0) { "Not a block number." }
    }

    companion object {
        /** The events asked for in one call: the most that Blockscout's logs API answers (https://docs.blockscout.com/devs/apis/rpc/logs). */
        const val PAGE = 1_000
    }
}

/** The number of the newest block the endpoint holds (`eth_blockNumber`). An EVM history row's confirmations are counted from it (#3071). */
class HeadBlock(net: NetworkId) : Request<Long>(net, Ops.EVM_HEAD_BLOCK)

/**
 * The gas that a call of [to] with [valueWei] and [data] from [from] uses, as the endpoint estimates it. A native transfer has no data; an ERC-20
 * transfer calls the token contract with its transfer data and no value.
 */
class EstimateGas(net: NetworkId, val from: String, val to: String, val valueWei: BigInteger, val data: String = "0x") :
    Request<BigInteger>(net, Ops.EVM_CALL) {
    init {
        require(HEX_DATA.matches(data)) { "The call data is not hex." }
    }
}

/** The base fee of the next block and the priority fee that the endpoint suggests. */
class GasFees(net: NetworkId) : Request<GasQuote>(net, Ops.EVM_GAS_FEES)

/** A fee quote, both in wei per gas: the next block's base fee and the suggested priority fee. */
data class GasQuote(val baseFee: BigInteger, val priorityFee: BigInteger)

/**
 * The USD price of the native coin of [net]. Only a network with a price coin is priced: see `app.lumio.data.price.NativeCoins`. A testnet has none.
 */
class NativePrice(net: NetworkId) : Request<PriceQuote>(net, Ops.PRICE_NATIVE)

/** The logo of the ERC-20 token at [contract] on [net], as the source serves its image. A token with no logo at the source is not found. */
class TokenLogo(net: NetworkId, val contract: String) : Request<LogoImage>(net, Ops.LOGO_TOKEN)

/** A token's logo: the bytes of the image file, as the source served them. */
class LogoImage(val bytes: ByteArray)

/**
 * A USD price for one coin: [usd] per coin, the change over the last 24 hours in percent ([change24hPct] is null when the source gives none), and
 * [asOfMs], the time the source gives for the price, in epoch milliseconds. It is stored in the cache, so it is serializable.
 */
@Serializable
data class PriceQuote(val usd: Double, val change24hPct: Double?, val asOfMs: Long)

/**
 * The USD price of the token [token] on [net]: an ERC-20 contract (lowercase), an SPL mint (case kept) or an ASA ID, as [AssetId.token] reads it. Only a
 * network with a price prefix is priced: see `app.lumio.data.price.DefiLlamaChains`. The price is asked for with the token's id, never with an owner's address.
 */
class TokenPrice(net: NetworkId, val token: String) : Request<PriceQuote>(net, Ops.PRICE_TOKEN) {
    init {
        AssetId.token(net, token)
    }
}

/**
 * The USD price points of [asset] over [range], ending at [nowMs] (epoch milliseconds). The answer may hold no points when the source has no price in
 * the window. It is kept in memory by the price repository for the session, and never written to the cache.
 */
class PriceChart(val asset: AssetId, val range: ChartFrame, val nowMs: Long) : Request<PriceSeries>(asset.net, Ops.PRICE_CHART)

/**
 * The network every market request names. The market is not one network's, so these requests name Bitcoin's mainnet, which only passes the router's
 * network check. No provider reads a network from them.
 */
val MARKET_NET: NetworkId = NetworkId(Networks.BTC_MAINNET, testnet = false)

/** The coins the source lists as trending now, in the source's order. */
class TrendingCoins : Request<TrendingList>(MARKET_NET, Ops.MARKET_TRENDING)

/** The units of each fiat currency that one US dollar buys, from the source's fiat table. */
class FiatRates : Request<FiatQuote>(MARKET_NET, Ops.MARKET_FIAT)

/** The coins with the largest market cap, largest first: the source's first page of [MARKET_PAGE] coins. */
class TopCoins : Request<MarketCoins>(MARKET_NET, Ops.MARKET_COINS)

/** The market rows of the coins [ids], named by the source's own ids, largest market cap first. At most [MARKET_PAGE] ids. */
class CoinMarkets(val ids: List<String>) : Request<MarketCoins>(MARKET_NET, Ops.MARKET_COINS) {
    init {
        require(ids.size in 1..MARKET_PAGE) { "A market read names 1 to $MARKET_PAGE coins." }
    }
}

/** Every coin the source lists, with its contracts on the networks the source names by a chain id. */
class CoinDirectoryRead : Request<CoinDirectory>(MARKET_NET, Ops.MARKET_DIRECTORY)

/** The most coins one market read answers: the source's largest page. */
const val MARKET_PAGE = 250

/**
 * One coin of a market read: the source's [id], its [name] and [symbol], its [rank] by market cap (null when the source ranks it nowhere), and the HTTPS
 * URL of its logo [image], or null when the source gives none.
 */
@Serializable
data class MarketCoin(val id: String, val name: String, val symbol: String, val rank: Int?, val image: String?)

/** The coins of a market read in the source's order, and [asOfMs], the time they were read, since the source gives no time for the list. */
@Serializable
data class MarketCoins(val coins: List<MarketCoin>, val asOfMs: Long)

/**
 * One coin of the source's directory: its [id], [name] and [symbol], and its token [contracts] keyed by the CAIP-2 id of each network it is on. A
 * network the source names by no chain id is left out, and a network's own coin has none.
 */
@Serializable
data class DirectoryCoin(val id: String, val name: String, val symbol: String, val contracts: Map<String, String> = emptyMap())

/** Every coin of the source's directory, in its order, and [asOfMs], the time it was read. */
@Serializable
data class CoinDirectory(val coins: List<DirectoryCoin>, val asOfMs: Long)

/**
 * The fiat rates of the source, keyed by the upper-case currency code: [perUsd] is how many units of the currency one US dollar buys, and [asOfMs] the
 * time they were read, in epoch milliseconds, since the source gives no time for them. It is stored in the cache, so it is serializable.
 */
@Serializable
data class FiatQuote(val perUsd: Map<String, Double>, val asOfMs: Long)

/**
 * One trending coin: its [name] and [symbol], its [rank] by market cap (null when the source gives none), and its USD [priceUsd] and [change24hPct],
 * each null when the source gives none.
 */
@Serializable
data class TrendingCoin(val name: String, val symbol: String, val rank: Int?, val priceUsd: Double?, val change24hPct: Double?)

/** The trending coins in the source's order, and [asOfMs], the time they were read in epoch milliseconds, since the source gives no time for them. */
@Serializable
data class TrendingList(val coins: List<TrendingCoin>, val asOfMs: Long)

/**
 * A read-only contract call on an EVM network: [data] is the call's encoded input (a selector and its arguments) sent to [to], at the latest
 * block. The answer is the call's return data as hex text, `0x` when the address holds no code. Lumio uses it for token balances, token
 * metadata and allowances, and the arguments it sends are public: an owner's address, a token contract, and nothing that is secret. With
 * [minBlock], only an endpoint that holds that block answers (#3179), as one behind it would answer from older state.
 */
class ContractCall(net: NetworkId, val to: String, val data: String, val minBlock: Long? = null) : Request<String>(net, Ops.EVM_CALL) {
    init {
        require(EVM_ADDRESS.matches(to)) { "Not an EVM address." }
        require(HEX_DATA.matches(data)) { "The call data is not hex." }
        require(minBlock == null || minBlock >= 0) { "Not a block number." }
    }
}

/**
 * The read `method` with `params` as a connected site sent them (see [app.lumio.market.provider.SiteReads]). The method is one of those reads, so
 * nothing is signed or sent through it.
 */
class ChainRead(net: NetworkId, val method: String, val params: JsonArray) : Request<ChainAnswer>(net, Ops.EVM_CALL) {
    init {
        require(method in SiteReads.METHODS) { "Not a read method." }
    }
}

/** What a chain answered to a [ChainRead]: its result, or the revert data of the contract that refused the call. */
sealed interface ChainAnswer {
    data class Result(val value: JsonElement) : ChainAnswer

    data class Reverted(val data: JsonElement?) : ChainAnswer
}

/** Broadcasts the signed transaction [raw] and returns its hash as the endpoint reports it. */
class Broadcast(net: NetworkId, val raw: ByteArray) : Request<String>(net, OpKey.on(net, "broadcast"))

/** The confirmed and mempool history of a Bitcoin [address], as an Esplora server reports it. */
class AddressStats(net: NetworkId, val address: String) : Request<EsploraAddressStats>(net, Ops.BTC_ADDRESS_STATS) {
    init {
        require(BTC_ADDRESS.matches(address)) { "Not a Bitcoin address." }
    }
}

/** The most recent transactions that involve a Bitcoin [address]. */
class AddressTxs(net: NetworkId, val address: String) : Request<List<EsploraTx>>(net, Ops.BTC_ADDRESS_TXS) {
    init {
        require(BTC_ADDRESS.matches(address)) { "Not a Bitcoin address." }
    }
}

/** The fee rate in sat/vB for each confirmation target, in blocks. */
class FeeEstimates(net: NetworkId) : Request<Map<Int, Double>>(net, Ops.BTC_FEE_ESTIMATES)

/** The block with [hash]. A block never changes, so its answer is cached for good. */
class Block(net: NetworkId, val hash: String) : Request<EsploraBlock>(net, Ops.BTC_BLOCK) {
    init {
        require(BTC_HASH.matches(hash)) { "Not a block hash." }
    }
}

/**
 * The hash of the block at [height] (on an EVM network, the block number). A final transaction's block is checked against it before the status is kept
 * for good. A Bitcoin network asks Esplora, an EVM network asks its RPC endpoint.
 */
class BlockHashAt(net: NetworkId, val height: Long) : Request<String>(net, OpKey.on(net, "block")) {
    init {
        require(height >= 0) { "Not a block height." }
    }
}

/** The time of the EVM block [height], in seconds, as the block states it, from an endpoint that holds it. A Permit2 allowance past it can no longer be spent (#3341). */
class BlockTimeAt(net: NetworkId, val height: Long) : Request<Long>(net, Ops.EVM_BLOCK) {
    init {
        require(height >= 0) { "Not a block height." }
    }
}

/** The status of the transaction [txid]. */
class Tx(net: NetworkId, val txid: String) : Request<EsploraTxStatus>(net, Ops.BTC_TX) {
    init {
        require(BTC_HASH.matches(txid)) { "Not a transaction id." }
    }
}

/** The raw transaction [txid] in hex, as an Esplora server serves it. A send reads the transactions it spends this way. */
class RawTx(net: NetworkId, val txid: String) : Request<String>(net, Ops.BTC_TX) {
    init {
        require(BTC_HASH.matches(txid)) { "Not a transaction id." }
    }
}

/** An Algorand transaction id: 52 characters of the base32 alphabet, as algod writes it. */
internal val ALGORAND_TXID = Regex("[A-Z2-7]{52}")

/**
 * The parameters that algod suggests for the next transaction on [net]: the genesis, the round it starts from, and the fees. The answer is
 * [AlgorandSuggestedParams].
 */
class AlgorandParams(net: NetworkId) : Request<AlgorandSuggestedParams>(net, Ops.ALGO_SUGGESTED_PARAMS)

/**
 * What algod suggests for a new transaction: [genesisId] and [genesisHash] name the network, [lastRound] is the first round the transaction is
 * valid in, [feePerByte] is the fee per byte of the signed transaction, and [minFee] is the least fee a transaction may pay, in microAlgos.
 */
data class AlgorandSuggestedParams(
    val genesisId: String,
    val genesisHash: ByteArray,
    val lastRound: Long,
    val feePerByte: Long,
    val minFee: Long,
)

/** The pending state of the transaction [txid] (see [ALGORAND_TXID]) in the node's pool. */
class AlgorandPendingTx(net: NetworkId, val txid: String) : Request<AlgorandPendingInfo>(net, Ops.ALGO_PENDING_TX) {
    init {
        require(ALGORAND_TXID.matches(txid)) { "Not an Algorand transaction id." }
    }
}

/**
 * The pool's state of a transaction: [confirmedRound] is 0 while it is pending and the round that confirmed it after, and [poolError] is what the
 * node says when it refused the transaction, or an empty text.
 */
data class AlgorandPendingInfo(val confirmedRound: Long, val poolError: String)

/** The indexer's record of the transaction [txid] (see [ALGORAND_TXID]). The indexer keeps a confirmed transaction after the pool lets it go. */
class AlgorandIndexedTx(net: NetworkId, val txid: String) : Request<AlgorandIndexed>(net, Ops.ALGO_INDEXED_TX) {
    init {
        require(ALGORAND_TXID.matches(txid)) { "Not an Algorand transaction id." }
    }
}

/**
 * What the indexer holds: [confirmedRound] is the round that confirmed the transaction, or null when the indexer does not hold it. [indexerRound] is the
 * last round the indexer had read before it looked the transaction up, so a transaction it does not hold at that round was not confirmed by it.
 */
data class AlgorandIndexed(val confirmedRound: Long?, val indexerRound: Long)
