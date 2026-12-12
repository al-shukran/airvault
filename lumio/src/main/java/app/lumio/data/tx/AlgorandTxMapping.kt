package app.lumio.data.tx

import app.lensly.app.plainNameOf
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.AlgorandIndexerTx
import app.lumio.data.provider.AlgorandMove
import app.lumio.data.provider.AsaInfo
import app.lumio.send.algorand.AlgorandAssets
import java.math.BigInteger

/** ALGO, Algorand's native coin, whose base unit is the microAlgo: 6 decimals. */
val ALGO_ASSET = TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6)

/** The longest name an Algorand asset may have: 32 bytes, so at most 32 characters. */
private const val ASSET_NAME_MAX = 32

/** The asset [assetId] as a row names it: its unit name ([AlgorandAssets.symbolOf]: "ASA {id}" without one), its name, and its decimals from [info]. */
fun algorandAssetOf(assetId: ULong, info: AsaInfo): TxAsset {
    val symbol = AlgorandAssets.symbolOf(assetId, info.unitName)
    return TxAsset(contract = assetId.toString(), symbol = symbol, name = plainNameOf(info.name, ASSET_NAME_MAX).ifEmpty { symbol }, decimals = info.decimals)
}

/** The assets that the rows of [txs] for [account] move: every asset transfer, inner ones included, that names the account. */
fun algorandAssetIds(txs: List<AlgorandIndexerTx>, account: String): Set<ULong> =
    txs.flatMap { it.flatten() }.mapNotNull { node ->
        node.assetTransfer?.takeIf { node.sourceOf(it) == account || it.receiver == account || it.closeTo == account }?.assetId
    }.toSet()

/**
 * The rows of [this] indexer transaction for [account] on [net], at the indexer's [currentRound]. [assets] names each asset that [algorandAssetIds] lists;
 * an asset it lacks is a read that failed, so it throws rather than guess a scale. Each node, the transaction and each of its inner transactions, that
 * names the account gives one row:
 * - one the account sent that moves its coin: SELF when the coin came back to it (an opt-in is a SELF transfer of 0), else OUT. The amount includes what a
 *   close-out sent on ([closeTo]);
 * - one that moves coin to the account from another: IN, with what reached it as receiver and as close target;
 * - one the account sent that moves none of its coin (an application call, an asset configuration, a key registration): OUT, 0 ALGO, its type in
 *   [LumioTx.txType].
 * The fee is set only on a node the account sent, since the sender pays it. A node that names the account in no other way gives no row. An inner node's id
 * is its parent's with its path, and its hash is the parent's, which the explorer shows. Every row is confirmed, at the depth of [currentRound].
 */
fun AlgorandIndexerTx.toLumioTxs(account: String, net: NetworkId, currentRound: Long, observedAtMs: Long, assets: Map<ULong, TxAsset>): List<LumioTx> {
    val root = checkNotNull(id) { "A listed transaction has an ID." }
    val base = txIdOf(net, root)
    return nodes("").mapNotNull { (path, node) -> node.rowOf(account, net, currentRound, observedAtMs, assets, if (path.isEmpty()) base else "$base:inner:$path", root) }
}

/** This transaction and its inner ones, each with its path: "" for this one, "0", "0.1" and so on below it. */
private fun AlgorandIndexerTx.nodes(path: String): List<Pair<String, AlgorandIndexerTx>> =
    listOf(path to this) + inner.flatMapIndexed { i, child -> child.nodes(if (path.isEmpty()) "$i" else "$path.$i") }

private fun AlgorandIndexerTx.flatten(): List<AlgorandIndexerTx> = listOf(this) + inner.flatMap { it.flatten() }

private val AlgorandIndexerTx.move: AlgorandMove? get() = payment ?: assetTransfer

/** The account whose coin [move] takes: a clawback's asset sender, else the sender. */
private fun AlgorandIndexerTx.sourceOf(move: AlgorandMove): String = move.assetSender ?: sender

private fun AlgorandIndexerTx.involves(account: String): Boolean {
    val move = move ?: return sender == account
    return sender == account || sourceOf(move) == account || move.receiver == account || move.closeTo == account
}

private fun AlgorandIndexerTx.rowOf(account: String, net: NetworkId, currentRound: Long, observedAtMs: Long, assets: Map<ULong, TxAsset>, rowId: String, hash: String): LumioTx? {
    if (!involves(account)) return null
    val move = move?.takeIf { sourceOf(it) == account || it.receiver == account || it.closeTo == account }
    val source = move?.let { sourceOf(it) }
    val (direction, amount, counterparty) = when {
        move == null -> Triple(TxDirection.OUT, BigInteger.ZERO, null)
        source == account && move.receiver == account && move.closeTo == null -> Triple(TxDirection.SELF, move.amount, null)
        source == account -> Triple(
            TxDirection.OUT,
            (if (move.receiver != account) move.amount else BigInteger.ZERO) + (if (move.closeTo != account) move.closeAmount else BigInteger.ZERO),
            move.receiver.takeIf { it != account } ?: move.closeTo,
        )
        else -> Triple(
            TxDirection.IN,
            (if (move.receiver == account) move.amount else BigInteger.ZERO) + (if (move.closeTo == account) move.closeAmount else BigInteger.ZERO),
            source,
        )
    }
    return LumioTx(
        id = rowId,
        network = net,
        account = account,
        hash = hash,
        timestampMs = millisOf(roundTime, observedAtMs),
        asset = move?.assetId?.let { checkNotNull(assets[it]) { "No decimals for asset $it." } } ?: ALGO_ASSET,
        amount = amount,
        direction = direction,
        fee = fee.takeIf { sender == account },
        counterparty = counterparty,
        status = TxStatus.CONFIRMED,
        confirmations = (currentRound - confirmedRound + 1).coerceAtLeast(1L),
        blockNumber = confirmedRound,
        inputData = null,
        memo = note?.let { memoOf(it) },
        txType = if (move == null) type else null,
        rekeyTo = rekeyTo.takeIf { sender == account },
        closeTo = move?.closeTo?.takeIf { source == account && it != account },
    )
}

/** The note as a memo: printable UTF-8 text, as [memoOf] reads EVM input data. */
private fun memoOf(note: ByteArray): String? = memoOf("0x" + note.joinToString("") { "%02x".format(it) })
