package app.lumio.data.tx

import app.lumio.btc.EsploraTx
import app.lumio.btc.isBlockAt
import app.lumio.data.Clock
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.AddressTxHistory
import app.lumio.data.provider.ALGORAND_TX_PAGE
import app.lumio.data.provider.AddressTxs
import app.lumio.data.provider.AlgorandAccountTxs
import app.lumio.data.provider.AsaAssetInfo
import app.lumio.data.provider.AsaHoldings
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.EvmTx
import app.lumio.data.provider.HeadBlock
import app.lumio.data.provider.MAX_TX_PAGE
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Request
import app.lumio.data.provider.TipHeight
import app.lumio.data.provider.TxByHash
import app.lumio.data.provider.TxReceipt
import app.lumio.data.provider.explorer.ExplorerTx
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import kotlinx.coroutines.CancellationException

/** The most EVM pages one refresh reads from the first page: 10,000 rows, more than a normal wallet holds. */
internal const val MAX_EVM_HISTORY_PAGES = 100

/** The most Algorand pages one refresh reads from the first page: 10,000 rows at [ALGORAND_TX_PAGE] a page. */
internal const val MAX_ALGORAND_HISTORY_PAGES = 200

/**
 * The longest one history refresh may run, measured from its start: no new page is read once it has run this long. Rows stored before then are kept.
 * The refresh's last request may still run to its scheduler deadline.
 */
internal const val HISTORY_DEADLINE_MS = 10 * 60 * 1_000L

/**
 * Reads one account's history from the providers and stores it. An EVM history is one page of the explorers' normal transactions and token transfers.
 * A Bitcoin history is the Esplora address list. An Algorand history is every page of the indexer's list (see [refreshAlgorand]). Each row becomes a [LumioTx], is flagged by [TxSpam] against the counterparties the store already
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
    /** The last round an Algorand send [hash] is valid in, from its stored attempt, or null when no attempt names it. */
    private val algorandLastValid: suspend (hash: String) -> Long? = { null },
) {
    /** The chain reads that settle a pending EVM row. */
    interface PendingReads {
        /** The confirmed transaction count of [address] on [net]: every nonce below it is used. */
        suspend fun confirmedNonce(net: NetworkId, address: String): Long

        /** The receipt of [hash] on [net], or null while the network has not included it. */
        suspend fun receipt(net: NetworkId, hash: String): EvmReceipt?

        /** The transaction [hash] on [net] as the endpoint holds it, or null when the endpoint does not know it. */
        suspend fun transaction(net: NetworkId, hash: String): EvmTx?

        /** The nonce that the transaction [hash] spends, from its stored attempt, or null when no attempt names it. */
        suspend fun nonceOf(hash: String): Long?
    }

    /**
     * Reads the history of [address] on [net], and stores it. Returns the number of transactions read. An EVM history is read page by page, from the
     * first page, until a page holds fewer than [MAX_TX_PAGE] transactions, or until [MAX_EVM_HISTORY_PAGES] pages or [HISTORY_DEADLINE_MS] is reached;
     * each page is stored as it arrives, so a failed page keeps the pages before it, and a refresh that stops at a limit keeps every page it read.
     * A Bitcoin history has one page.
     *
     * An explorer row is stored as confirmed (or failed) only when the network's RPC endpoint shows its transaction in the block the row names (#3071):
     * see [Inclusions]. Until then, and when a read fails, it is stored as pending and checked again on the next read. Its confirmations are the
     * endpoint's depth, never the explorer's count, so it settles at [TxStore.finalityOf] blocks below the endpoint's head. A row the store already
     * holds as settled is not read again.
     * @throws ProviderError when the providers cannot serve the history now, and [ProviderError.Unsupported] when none can serve it at all.
     */
    suspend fun refresh(net: NetworkId, address: String, priority: Priority = Priority.VISIBLE): Int {
        if (net.isBtc) {
            val tip = scheduler.run(TipHeight(net), priority)
            return storeBitcoin(net, address, scheduler.run(AddressTxs(net, address), priority), tip, priority)
        }
        if (net.isAlgo) return refreshAlgorand(net, address, priority)
        if (net.isEvm) settlePending(net, address)
        if (!net.isEvm || preferRpc()) throw ProviderError.Unsupported()
        val native = nativeAsset(net) ?: throw ProviderError.Unsupported()
        var stored = 0
        var page = 1
        val started = clock.nowMs()
        val inclusions = Inclusions(net, priority)
        while (true) {
            if (page > MAX_EVM_HISTORY_PAGES || clock.nowMs() - started >= HISTORY_DEADLINE_MS) return stored
            val rows = scheduler.run(AddressTxHistory(net, address, page, MAX_TX_PAGE), priority)
            val shown = rows.associateWith { inclusions.of(address, it) }
            stored += write(address, rows.toLumioTxs(address, net, native, clock.nowMs()) { shown[it] }, priority)
            if (rows.size < MAX_TX_PAGE) return stored
            page++
        }
    }

    /**
     * The endpoint reads of one EVM refresh. A row is shown in its block when the receipt of its transaction names the row's block number and block hash,
     * and, for a token transfer, holds a log of that transfer (contract, parties, amount; the row's ordinal counts identical ones). A normal row also
     * needs the endpoint's transaction of its hash to have the row's sender, recipient and value, and a contract creation the receipt's contract as the
     * row's (#3108): the receipt alone shows the hash in the block, not what it moved or between whom. Its depth is the
     * endpoint's head block minus the receipt's block. No receipt, another block, no matching log, or a failed read shows nothing, and the row stays
     * pending. Each transaction's receipt and the head are read at most once per refresh, and only for a row that names a block and is not settled yet;
     * the transaction itself only for a normal row whose receipt is in its block.
     */
    private inner class Inclusions(private val net: NetworkId, private val priority: Priority) {
        private val receipts = HashMap<String, EvmReceipt?>()
        private val txs = HashMap<String, EvmTx?>()
        private var head: Long? = null
        private var headRead = false

        suspend fun of(address: String, row: ExplorerTx): Inclusion? {
            val blockHash = row.blockHash ?: return null
            if (store.isSettled(address, txIdOf(net, row.hash, row as? ExplorerTx.Token))) return null
            val receipt = receipts.getOrElse(row.hash) { read(TxReceipt(net, row.hash)).also { receipts[row.hash] = it } } ?: return null
            val block = receipt.blockNumber
            if (block != row.blockNumber || !blockHash.equals(receipt.blockHash, ignoreCase = true)) return null
            if (row is ExplorerTx.Token && receipt.transfersOf(row.contract, row.from, row.to ?: return null, row.amount) <= row.ordinal) return null
            if (row is ExplorerTx.Normal && !shows(row, receipt)) return null
            if (!headRead) {
                head = read(HeadBlock(net))
                headRead = true
            }
            val top = head ?: return null
            return Inclusion(confirmations = (top - block).coerceAtLeast(0L), failed = !receipt.success)
        }

        /**
         * True when the endpoint's transaction of [row] has the row's sender, recipient and value, and [receipt] the contract a creation row names. A
         * creation row that names no contract is not shown, whatever the receipt names.
         */
        private suspend fun shows(row: ExplorerTx.Normal, receipt: EvmReceipt): Boolean {
            val tx = txs.getOrElse(row.hash) { read(TxByHash(net, row.hash)).also { txs[row.hash] = it } } ?: return false
            val created = row.to != null || (row.createdContract != null && receipt.contractAddress.equals(row.createdContract, ignoreCase = true))
            return tx.from.equals(row.from, ignoreCase = true) && tx.to.equals(row.to, ignoreCase = true) && tx.valueWei == row.valueWei && created
        }

        private suspend fun <T> read(req: Request<T>): T? = try {
            scheduler.run(req, priority)
        } catch (e: ProviderError) {
            null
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
        val stored = write(address, fetched, priority)
        store.dropPending(address, net, fetched.mapTo(HashSet()) { it.id })
        return stored
    }

    /**
     * Reads the whole Algorand history of [address] on [net] from the indexer, page by page, then the decimals of every asset it moves, and stores it.
     * The read is all or nothing: a page or an asset that cannot be read throws before anything is written, so no row is shown with a guessed scale.
     *
     * The indexer lists only confirmed transactions. A pending row (Lumio's own send) that the history now lists is replaced by it. One that it does not
     * list ends as failed (Not Sent), with no fee, once the indexer had read past the last round the send was valid in ([algorandLastValid]), since no
     * later round can include it: the first page's round is used, read before any later page. Until then it stays pending. A pending row whose send no
     * attempt names is removed, since nothing can end it.
     *
     * A read that stops at [MAX_ALGORAND_HISTORY_PAGES] or at [HISTORY_DEADLINE_MS] keeps the rows it read, and judges no pending row: a row it does not
     * list may be on a page it did not read.
     */
    private suspend fun refreshAlgorand(net: NetworkId, address: String, priority: Priority): Int {
        val started = clock.nowMs()
        val first = scheduler.run(AlgorandAccountTxs(net, address), priority)
        val txs = ArrayList(first.txs)
        var page = first
        var pages = 1
        var truncated = false
        val seen = HashSet<String>()
        while (page.txs.size >= ALGORAND_TX_PAGE) {
            val next = page.nextToken ?: break
            if (!seen.add(next)) break
            if (pages == MAX_ALGORAND_HISTORY_PAGES || clock.nowMs() - started >= HISTORY_DEADLINE_MS) {
                truncated = true
                break
            }
            page = scheduler.run(AlgorandAccountTxs(net, address, next), priority)
            pages++
            txs += page.txs
        }
        val assets = algorandAssetIds(txs, address).associateWith { id -> algorandAssetOf(id, scheduler.run(AsaAssetInfo(net, id), priority)) }
        val observedAt = clock.nowMs()
        val fetched = txs.flatMap { it.toLumioTxs(address, net, first.currentRound, observedAt, assets) }
        val stored = write(address, fetched, priority)
        if (truncated) return stored
        val listed = fetched.mapTo(HashSet()) { it.id }
        for (tx in store.pendingOf(address, net)) {
            if (tx.id in listed) continue
            // A row no attempt names (its attempt was not stored, or no longer opens) has no last round to end it by: it is removed rather than left
            // Confirming for ever. The history lists the transaction if it confirmed.
            val lastValid = algorandLastValid(tx.hash)
            if (lastValid == null) {
                store.removePending(address, tx.id)
                continue
            }
            if (first.currentRound > lastValid) {
                store.put(listOf(tx.copy(status = TxStatus.FAILED, fee = null, confirmations = TxStore.finalityOf(net), blockNumber = null)))
            }
        }
        return stored
    }

    /**
     * Settles the pending EVM rows of [address] on [net] that the network has decided, as a Bitcoin refresh drops the pending rows its list no longer has
     * (#2968). A row with a receipt ends confirmed, or failed when the transaction reverted. A row of the native coin, which can be the explorer's row of
     * the hash, ends only when the endpoint's transaction also has the row's sender, recipient and value (#3108). A row without one, whose nonce the account's confirmed nonce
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
                        if (!tx.asset.isNative || reads.transaction(net, tx.hash)?.isTransferOf(tx) == true) store.endPending(address, tx.id, receipt)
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

    /** True when this transaction moved [row]'s amount of the native coin between the parties the row names, as its direction reads them. */
    private fun EvmTx.isTransferOf(row: LumioTx): Boolean {
        val (sender, recipient) = when (row.direction) {
            TxDirection.IN -> row.counterparty to row.account
            TxDirection.OUT -> row.account to row.counterparty
            TxDirection.SELF -> row.account to row.account
        }
        // A row that names no other party (a creation that names no contract) is no transfer that this transaction can show.
        if (sender == null || recipient == null) return false
        return valueWei == row.amount && from.equals(sender, ignoreCase = true) && to.equals(recipient, ignoreCase = true)
    }

    /**
     * [fetched], written with the spam flags that the heuristic gives the whole history of [address] (see [TxSpam.spamIds]), with the Algorand assets that
     * the account has opted in to as added ones ([algorandOptIns]). Returns the number written.
     */
    private suspend fun write(address: String, fetched: List<LumioTx>, priority: Priority): Int {
        store.putJudged(address, fetched) { rows -> spam.spamIds(rows, algorandOptIns(scheduler, address, rows, priority)) }
        return fetched.size
    }
}

/**
 * The network and the asset ID of each Algorand asset that [address] has opted in to, on each Algorand mainnet that an asset row of [txs] is on (#3711):
 * the account's holdings list every asset it has opted in to, zero balances included. Testnet rows are never flagged, so no testnet is read. A network
 * whose holdings cannot be read gives no pair, so its rows are judged as before, as assets the account did not add.
 */
internal suspend fun algorandOptIns(scheduler: Scheduler, address: String, txs: List<LumioTx>, priority: Priority): Set<Pair<NetworkId, String>> =
    txs.filter { it.network.isAlgo && !it.network.testnet && it.asset.contract != null }.mapTo(HashSet()) { it.network }.flatMapTo(HashSet()) { net ->
        val held = try {
            scheduler.run(AsaHoldings(net, address), priority)
        } catch (e: ProviderError) {
            emptyList()
        } catch (e: IllegalArgumentException) {
            emptyList()
        }
        held.map { net to it.assetId.toString() }
    }