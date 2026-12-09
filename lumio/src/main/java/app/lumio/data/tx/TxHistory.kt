package app.lumio.data.tx

import app.lumio.btc.EsploraTx
import app.lumio.btc.isBlockAt
import app.lumio.data.Clock
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.AddressTxHistory
import app.lumio.data.provider.AddressTxs
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.MAX_TX_PAGE
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.TipHeight
import app.lumio.data.provider.explorer.ExplorerTx
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import kotlinx.coroutines.CancellationException

/**
 * Reads one account's history from the providers and stores it. An EVM history is one page of the explorers' normal transactions and token transfers.
 * A Bitcoin history is the Esplora address list. Each row becomes a [LumioTx], is flagged by [TxSpam] against the counterparties the store already
 * holds, and is written with [TxStore.put]. A Bitcoin refresh also removes the pending rows that the list no longer has. The Bitcoin scan hands its own
 * reads to [storeBitcoin], so a scan and a refresh store the same rows. An EVM refresh first settles the account's pending rows through [pendingReads],
 * since the explorers list no pending transaction: see [settlePending].
 *
 * With [preferRpc] on, no explorer is asked, as that setting promises, so an EVM history is refused with [ProviderError.Unsupported] rather than read
 * from an explorer. [nativeAsset] names the native coin of an EVM network from the registry. The Bitcoin coin is [BTC_ASSET].
 */
class TxHistory(
    private val scheduler: Scheduler,
    private val store: TxStore,
    private val spam: TxSpam,
    private val nativeAsset: (NetworkId) -> TxAsset?,
    private val preferRpc: () -> Boolean,
    private val clock: Clock,
    private val pendingReads: PendingReads? = null,
    /** The pending EVM rows that one refresh found dropped, by account and id. The vault keeps it, so it lasts across refreshes until the vault locks. */
    private val dropNoticed: MutableSet<String> = HashSet(),
) {
    /** The chain reads that settle a pending EVM row. */
    interface PendingReads {
        /** The confirmed transaction count of [address] on [net]: every nonce below it is used. */
        suspend fun confirmedNonce(net: NetworkId, address: String): Long

        /** The receipt of [hash] on [net], or null while the network has not included it. */
        suspend fun receipt(net: NetworkId, hash: String): EvmReceipt?

        /** The nonce that the transaction [hash] spends, from its stored attempt, or null when no attempt names it. */
        suspend fun nonceOf(hash: String): Long?
    }

    /**
     * Reads the history of [address] on [net], and stores it. Returns the number of transactions read. An EVM history is read page by page, from the
     * first page, until a page holds fewer than [MAX_TX_PAGE] transactions; each page is stored as it arrives, so a failed page keeps the pages before it.
     * A Bitcoin history has one page.
     *
     * An explorer row is stored as confirmed (or failed) only when the network's RPC endpoint reports the block that the row names as the block at its
     * number (#3062), as a Bitcoin row is (#2931); until then, and when that read fails, it is stored as pending and checked again on the next read. A
     * row the store already holds as settled is not read again. Each block is read once per refresh.
     * @throws ProviderError when the providers cannot serve the history now, and [ProviderError.Unsupported] when none can serve it at all.
     */
    suspend fun refresh(net: NetworkId, address: String, priority: Priority = Priority.VISIBLE): Int {
        if (net.isBtc) {
            val tip = scheduler.run(TipHeight(net), priority)
            return storeBitcoin(net, address, scheduler.run(AddressTxs(net, address), priority), tip, priority)
        }
        if (net.isEvm) settlePending(net, address)
        if (!net.isEvm || preferRpc()) throw ProviderError.Unsupported()
        val native = nativeAsset(net) ?: throw ProviderError.Unsupported()
        var stored = 0
        var page = 1
        val checked = HashMap<Pair<Long, String>, Boolean>()
        while (true) {
            val rows = scheduler.run(AddressTxHistory(net, address, page, MAX_TX_PAGE), priority)
            val inItsBlock = rows.filterTo(HashSet()) { row ->
                val hash = row.blockHash ?: return@filterTo false
                store.isSettled(address, txIdOf(net, row.hash, row as? ExplorerTx.Token)) ||
                    checked.getOrPut(row.blockNumber to hash) { scheduler.isBlockAt(net, row.blockNumber, hash, priority) }
            }
            stored += write(address, rows.toLumioTxs(address, net, native) { it in inItsBlock })
            if (rows.size < MAX_TX_PAGE) return stored
            page++
        }
    }

    /**
     * Stores the Bitcoin transactions [txs] that an Esplora server lists for [address], at chain tip [tipHeight]. A pending row that [txs] no longer
     * list is removed. Returns the number of transactions stored.
     *
     * A transaction is stored as confirmed only when the provider reports the block that [txs] names as the block at its height (#2931); until then, and
     * when that read fails, it is stored as pending and checked again on the next read. A row the store already holds as settled is not replaced by
     * [TxStore.put], so its block is not read again. Each block is read once per call.
     */
    suspend fun storeBitcoin(net: NetworkId, address: String, txs: List<EsploraTx>, tipHeight: Long, priority: Priority = Priority.VISIBLE): Int {
        val observedAt = clock.nowMs()
        val checked = HashMap<Pair<Long, String>, Boolean>()
        val fetched = txs.map { tx ->
            val height = tx.blockHeight
            val hash = tx.blockHash?.lowercase()
            val inItsBlock = height != null && hash != null &&
                (store.isSettled(address, txIdOf(net, tx.txid)) || checked.getOrPut(height to hash) { scheduler.isBlockAt(net, height, hash, priority) })
            tx.toLumioTx(address, net, tipHeight, observedAt, inItsBlock)
        }
        val stored = write(address, fetched)
        store.dropPending(address, net, fetched.mapTo(HashSet()) { it.id })
        return stored
    }

    /**
     * Settles the pending EVM rows of [address] on [net] that the network has decided, as a Bitcoin refresh drops the pending rows its list no longer has
     * (#2968). A row with a receipt ends confirmed, or failed when the transaction reverted. A row without one, whose nonce the account's confirmed nonce
     * has passed, was dropped: it is removed on the second refresh in a row that finds it so, since one lagging read must not remove a send that landed,
     * as the send's watch does. The nonce is read before the receipt, so a transaction mined between the two reads is never taken for a dropped one. A
     * row whose read fails, or whose nonce no attempt names, stays pending for the next refresh. It runs with Prefer RPC on too: these are RPC reads.
     */
    private suspend fun settlePending(net: NetworkId, address: String) {
        val reads = pendingReads ?: return
        var confirmed: Long? = null
        for (tx in store.pendingOf(address, net)) {
            val key = "$address|${tx.id}"
            try {
                val nonce = reads.nonceOf(tx.hash)
                val used = nonce != null && nonce < (confirmed ?: reads.confirmedNonce(net, address).also { confirmed = it })
                val receipt = reads.receipt(net, tx.hash)
                when {
                    receipt != null -> {
                        dropNoticed.remove(key)
                        store.endPending(address, tx.id, receipt)
                    }
                    !used -> dropNoticed.remove(key)
                    dropNoticed.add(key) -> Unit
                    else -> {
                        dropNoticed.remove(key)
                        store.removePending(address, tx.id)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The read did not answer: the row stays pending, and the next refresh reads it again.
            }
        }
    }

    /** [fetched], flagged by the spam heuristic against the counterparties the store already holds, then written. Returns the number written. */
    private suspend fun write(address: String, fetched: List<LumioTx>): Int {
        val known = store.counterparties(address)
        val flagged = fetched.map { it.copy(spam = spam.isSpam(it, known)) }
        store.put(flagged)
        return flagged.size
    }
}
