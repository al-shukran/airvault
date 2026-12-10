package app.lumio.data.provider

import app.lumio.data.net.NetworkId
import java.math.BigInteger

/** An Algorand address: 58 characters of the base32 alphabet, so a request never carries a path separator into a URL. */
private val HISTORY_ADDRESS = Regex("[A-Z2-7]{58}")

/** The rows one page of an Algorand history asks the indexer for. */
const val ALGORAND_TX_PAGE = 50

/**
 * One page of the confirmed transactions of [address] on [net], newest first, from the indexer: `GET /v2/accounts/{address}/transactions`. [next] is the
 * next-token of the page before, or null for the first page. The pool is not in it: a transaction appears once a round confirms it.
 */
class AlgorandAccountTxs(net: NetworkId, val address: String, val next: String? = null) : Request<AlgorandTxPage>(net, Ops.ALGO_TX_HISTORY) {
    init {
        require(HISTORY_ADDRESS.matches(address)) { "Not an Algorand address." }
    }
}

/** A page of an account's history: the indexer's [currentRound] when it answered, the [nextToken] of the next page or null, and the [txs]. */
data class AlgorandTxPage(val currentRound: Long, val nextToken: String?, val txs: List<AlgorandIndexerTx>)

/**
 * One transaction as the indexer lists it. [id] is null only for an inner transaction, which has no ID of its own. [type] is the indexer's tx-type
 * (`pay`, `axfer`, `appl`, `acfg`, `afrz`, `keyreg` and others). [fee] is in microAlgos and paid by [sender]. [roundTime] is in seconds.
 * [payment] is set for `pay` and [assetTransfer] for `axfer`. [rekeyTo] is the address that controls [sender] from this transaction on. [note] is the
 * note's bytes. [inner] are the inner transactions an application call made.
 */
data class AlgorandIndexerTx(
    val id: String?,
    val type: String,
    val sender: String,
    val fee: BigInteger,
    val roundTime: Long,
    val confirmedRound: Long,
    val payment: AlgorandMove? = null,
    val assetTransfer: AlgorandMove? = null,
    val rekeyTo: String? = null,
    val note: ByteArray? = null,
    val inner: List<AlgorandIndexerTx> = emptyList(),
)

/**
 * What a payment or an asset transfer moves: [amount] to [receiver], and, when it closes the account out, [closeAmount] to [closeTo]. [assetId] is the asset
 * of a transfer and null for ALGO. [assetSender] is the account a clawback takes the asset from, and null otherwise.
 */
data class AlgorandMove(
    val receiver: String,
    val amount: BigInteger,
    val closeTo: String? = null,
    val closeAmount: BigInteger = BigInteger.ZERO,
    val assetId: ULong? = null,
    val assetSender: String? = null,
)
