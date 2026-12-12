package app.lumio.data.tx

import androidx.sqlite.db.SimpleSQLiteQuery
import app.lensly.core.vault.Aead
import app.lumio.data.db.CHECKPOINT_SQL
import app.lumio.data.db.TxComment
import app.lumio.data.db.TxDao
import app.lumio.data.db.TxRow
import app.lumio.data.db.TxTermRow
import app.lumio.data.db.truncateLog
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.EvmReceipt
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.GeneralSecurityException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A comment as the store reads it: the transaction it is on, its text, and the time it was written in epoch milliseconds. */
data class TxNote(val txId: String, val text: String, val updatedAt: Long)

/**
 * The transaction history of the open vault, in Room: one row per transaction per account, the terms that search reads, and the comments.
 *
 * The row's payload is the whole [LumioTx], sealed. Its name, and every account, asset and word the index names, is a keyed hash, so the database holds
 * no transaction id, address, memo, comment text, network, transaction time, amount or status in the clear. Two values stay plain: a row's
 * [settled] flag, which says the transaction is final, and a comment's update time. [put] never replaces a settled
 * row, that is, one that is final on its network, so a later read cannot change it; [putJudged] writes one again only to change its spam flag. A pending row is replaced by its newer form. [dropPending] removes the
 * pending rows that the network no longer lists, and no settled row, including a pending row whose payload opens but does not decode.
 *
 * [page] and [count] apply a [TxQuery]. The SQL selects by account, asset, spam and the search words, which are keyed hashes. The opened payloads are then
 * filtered and sorted in memory. Each search word must match a term of the transaction or of its comment. Sorting is stable, so paging never repeats a row.
 */
class TxStore(private val dao: TxDao, private val keys: TxKeys) {
    /**
     * Writes [txs]. Each transaction is stored under its id and its account, and a settled one is left as it is. The log is truncated when a write
     * replaced a row or its terms, so the replaced bytes are not left in it.
     */
    suspend fun put(txs: List<LumioTx>) {
        var removed = 0
        for (tx in txs) {
            val txId = keys.name(TX_LABEL, tx.id)
            val accountKey = keys.accountKey(tx.account)
            if (dao.row(txId, accountKey)?.settled == true) continue
            val terms = termsOf(tx).map { TxTermRow(txId, accountKey, keys.name(TERM_LABEL, it)) }
            removed += dao.writeRow(rowOf(tx, txId, accountKey), terms)
        }
        if (removed > 0) checkpointLog()
    }

    /**
     * Writes [txs], the rows that a read of [account]'s history gave, as [put] does, each with its spam flag. The flags are [spamIdsOf]'s verdict on
     * every row of the account, the stored ones and [txs], and a stored row whose flag the verdict changes is written again, settled or not: the flag is
     * Lumio's own judgement, not the network's, so a row that settled before the address it copies was stored is flagged once it is (#3655).
     */
    suspend fun putJudged(account: String, txs: List<LumioTx>, spamIdsOf: suspend (List<LumioTx>) -> Set<String>) {
        val accountKey = keys.accountKey(account)
        val stored = dao.rowsOf(accountKey).mapNotNull { row -> open(row)?.let { row to it } }
        val settled = stored.filter { it.first.settled }.mapTo(HashSet()) { it.second.id }
        val fresh = txs.filter { it.id !in settled }
        val freshIds = fresh.mapTo(HashSet()) { it.id }
        val spam = spamIdsOf(stored.map { it.second }.filter { it.id !in freshIds } + fresh)
        put(fresh.map { it.copy(spam = it.id in spam) })
        var removed = 0
        for ((row, tx) in stored) {
            val flag = tx.id in spam
            if (tx.id in freshIds || (flag == tx.spam && flag == row.spam)) continue
            val flagged = tx.copy(spam = flag)
            val terms = termsOf(flagged).map { TxTermRow(row.txId, accountKey, keys.name(TERM_LABEL, it)) }
            removed += dao.rewriteRow(rowOf(flagged, row.txId, accountKey), terms, row.payload)
        }
        if (removed > 0) checkpointLog()
    }

    /**
     * Removes the pending transactions of [account] on [network] whose ids are not in [keep]. A transaction that the network has since confirmed, or
     * that is settled, is not removed here: only a pending row that the network no longer lists goes.
     */
    suspend fun dropPending(account: String, network: NetworkId, keep: Set<String>) {
        val accountKey = keys.accountKey(account)
        val net = networkKey(network)
        val kept = keep.mapTo(HashSet()) { keys.name(TX_LABEL, it).asList() }
        var removed = 0
        for (row in dao.rowsOf(accountKey)) {
            val tx = open(row)
            if (tx == null) {
                // The network is sealed in a payload that does not decode, so such a row is removed for the account whatever its network. Settled rows stay.
                if (!row.settled && opens(row)) removed += dao.removeRow(row.txId, row.accountKey)
                continue
            }
            if (networkKey(tx.network) == net && tx.status == TxStatus.PENDING && row.txId.asList() !in kept) removed += dao.removeRow(row.txId, row.accountKey)
        }
        if (removed > 0) checkpointLog()
    }

    /**
     * Ends the pending transaction [txId] of [account] as its [receipt] shows: confirmed, or failed when it reverted, with the fee it paid and its block
     * when the receipt reads them. A row that is no longer pending, such as the explorer's row of the same transaction, is left as it is, and so is a
     * transaction the store does not hold. The receipt's fee is the sender's, so it is kept only on the row of a transaction the account sent, not on a
     * received one or on a token transfer row, which an explorer row whose block was not checked yet can be (#3062). A token transfer row is ended only
     * when the receipt holds a log of that transfer (#3071), as many as its ordinal counts: the receipt alone shows the transaction, not the transfer.
     */
    suspend fun endPending(account: String, txId: String, receipt: EvmReceipt) {
        val tx = tx(account, txId)?.takeIf { it.status == TxStatus.PENDING } ?: return
        val own = tx.id == txIdOf(tx.network, tx.hash)
        if (!own && !receipt.showsTransferOf(tx)) return
        val status = if (receipt.success) TxStatus.CONFIRMED else TxStatus.FAILED
        val paid = tx.direction != TxDirection.IN && own
        put(listOf(tx.copy(status = status, fee = if (paid) receipt.feeWei ?: tx.fee else tx.fee, blockNumber = receipt.blockNumber ?: tx.blockNumber)))
    }

    /**
     * True when this receipt holds a log of the token transfer [tx]: its contract, its parties as its direction names them, and its amount. The ordinal
     * that ends the row's id counts identical transfers from 0, so ordinal 1 needs two such logs, as [TxHistory.refresh] asks.
     */
    private fun EvmReceipt.showsTransferOf(tx: LumioTx): Boolean {
        val contract = tx.asset.contract ?: return false
        val other = tx.counterparty ?: tx.account.takeIf { tx.direction == TxDirection.SELF } ?: return false
        val (from, to) = if (tx.direction == TxDirection.IN) other to tx.account else tx.account to other
        val ordinal = tx.id.substringAfterLast(':').toIntOrNull() ?: return false
        return transfersOf(contract, from, to, tx.amount) > ordinal
    }

    /** The pending transactions of [account] on [network]. A row that does not open is left out. */
    suspend fun pendingOf(account: String, network: NetworkId): List<LumioTx> {
        val net = networkKey(network)
        return dao.rowsOf(keys.accountKey(account)).mapNotNull { open(it) }.filter { networkKey(it.network) == net && it.status == TxStatus.PENDING }
    }

    /**
     * Removes the pending transaction [txId] of [account], which the network dropped, as [dropPending] removes a pending row that the network no longer
     * lists. A row that is no longer pending, such as the explorer's row of a mined transaction, stays.
     */
    suspend fun removePending(account: String, txId: String) {
        val name = keys.name(TX_LABEL, txId)
        val accountKey = keys.accountKey(account)
        val row = dao.row(name, accountKey) ?: return
        if (open(row)?.status == TxStatus.PENDING) dao.removeRow(name, accountKey)
    }

    /**
     * Removes every transaction of [accounts], with its terms, and the comment on each transaction that no other account still lists. Remove Wallet calls
     * it with the wallet's accounts, so the database keeps no history of a wallet that is no longer paired. The log is then truncated, so it holds no copy
     * of the deleted rows.
     */
    suspend fun removeAccounts(accounts: Collection<String>) {
        var removed = 0
        val txIds = accounts.flatMap { account -> dao.rowsOf(keys.accountKey(account)).onEach { removed += dao.removeRow(it.txId, it.accountKey) }.map { it.txId } }
        txIds.distinctBy { it.asList() }.filterNot { dao.hasRow(it) }.forEach { removed += dao.writeComment(it, COMMENT_KEY, comment = null, terms = emptyList()) }
        if (removed > 0) checkpointLog()
    }

    /**
     * Deletes every row and comment that does not open under [keys], then the terms that name nothing. The rows of a vault that a Duress Password unlock
     * replaced are sealed under a key that no session holds, and their keyed hashes would stay in the database. Run once when the vault opens, as the cache and the scan queue are (see `Cache.purgeUnreadable`). Rows that an earlier
     * release stored with a whole input are cut first (see [capOversized]), so every row can be read. A row that opens but does not
     * decode is kept: only a row that no session can open is the old vault's. The log is then truncated when a row or term was removed, so it holds no copy of
     * the pages that held them. A truncated log is emptied, not erased: the file system may keep its freed blocks
     * until they are reused, as it does for every shredded file.
     */
    suspend fun purgeUnreadable() {
        var kept = 0
        var removed = capOversized()
        while (true) {
            val page = dao.rowsPage(PURGE_PAGE, kept)
            if (page.isEmpty()) break
            for (row in page) {
                if (opens(row)) kept++ else removed += dao.removeRow(row.txId, row.accountKey)
            }
        }
        for (row in dao.comments()) {
            if (!opensComment(row)) removed += dao.writeComment(row.txId, COMMENT_KEY, comment = null, terms = emptyList())
        }
        removed += dao.deleteOrphanTerms(COMMENT_KEY)
        if (removed > 0) checkpointLog()
    }

    /**
     * Writes every row larger than [MAX_PAYLOAD_BYTES] again with its input cut to [MAX_INPUT_CHARS], as this version stores it. An earlier release kept
     * the whole input (#3726), and a row too large for a cursor window cannot be read, so no read of the history worked. The payload is read in parts that
     * a cursor window holds. The row keeps its settled and spam flags, its pending state, its terms and its comment: only the tail of the input, which the
     * chain still holds, is dropped, so a row that no refresh lists again (Prefer RPC, past the refresh window) is not lost. A row that does not open or
     * does not decode is removed, since no read shows it. Returns how many rows and terms the writes removed.
     */
    private suspend fun capOversized(): Int {
        var removed = 0
        for (big in dao.oversized(MAX_PAYLOAD_BYTES)) {
            val payload = ByteArrayOutputStream(big.size.toInt())
            var start = 1L
            while (start <= big.size) {
                payload.write(dao.payloadPart(big.txId, big.accountKey, start, PAYLOAD_PART) ?: break)
                start += PAYLOAD_PART
            }
            val tx = openPayload(big.txId, big.accountKey, payload.toByteArray())
            if (tx == null) {
                removed += dao.removeRow(big.txId, big.accountKey)
                continue
            }
            val cut = tx.copy(inputData = tx.inputData?.take(MAX_INPUT_CHARS))
            if (cut == tx) continue
            val terms = termsOf(cut).map { TxTermRow(big.txId, big.accountKey, keys.name(TERM_LABEL, it)) }
            removed += dao.writeRow(rowOf(cut, big.txId, big.accountKey), terms)
        }
        return removed
    }

    /** The counterparties of the account's transactions that are not spam: the addresses the account has dealt with. */
    suspend fun counterparties(account: String): Set<String> =
        dao.rowsOf(keys.accountKey(account)).asSequence().filter { !it.spam }.mapNotNull { open(it)?.counterparty }.toSet()

    /**
     * The transactions that [query] matches, in its order. The store is read once for the call, so a screen that shows a page and counts the matches
     * takes both from one list: [search] once, not [page] and [count] each reading the store.
     */
    suspend fun search(query: TxQuery): List<LumioTx> = matching(query).map { it.tx }

    /** The transactions that [query] matches, from [offset] on, at most [limit] of them. */
    suspend fun page(query: TxQuery, offset: Int, limit: Int): List<LumioTx> {
        require(offset >= 0 && limit >= 1) { "A page starts at 0 or later and holds at least one row." }
        return search(query).drop(offset).take(limit)
    }

    /** The number of transactions that [query] matches. */
    suspend fun count(query: TxQuery): Int = search(query).size

    /** The rows that [query] matches, opened, filtered and sorted. A row that does not open is left out. */
    private suspend fun matching(query: TxQuery): List<Hit> {
        val args = ArrayList<Any?>()
        val where = where(query, args)
        val networks = query.networks.map { networkKey(it) }
        return dao.matching(SimpleSQLiteQuery("SELECT t.* FROM tx t WHERE $where", args.toTypedArray()))
            .mapNotNull { row -> open(row)?.let { Hit(row, it) } }
            .filter { fits(query, networks, it.tx) }
            .sortedWith(order(query))
    }

    /** Sets the comment on [txId] to [text], stamped [updatedAt]. A blank [text] clears the comment. */
    suspend fun setComment(txId: String, text: String, updatedAt: Long) {
        if (text.isBlank()) return clearComment(txId)
        val id = keys.name(TX_LABEL, txId)
        val payload = json.encodeToString(CommentPayload.serializer(), CommentPayload(txId, text)).encodeToByteArray()
        val sealed = keys.encKey.use { Aead.seal(it, commentAad(id), payload) }
        val terms = TxTerms.of(text).map { TxTermRow(id, COMMENT_KEY, keys.name(TERM_LABEL, it)) }
        if (dao.writeComment(id, COMMENT_KEY, TxComment(id, sealed, updatedAt), terms) > 0) checkpointLog()
    }

    /** Removes the comment on [txId], and its search terms. */
    suspend fun clearComment(txId: String) {
        if (dao.writeComment(keys.name(TX_LABEL, txId), COMMENT_KEY, comment = null, terms = emptyList()) > 0) checkpointLog()
    }

    /** The comment on [txId], or null when there is none. */
    suspend fun comment(txId: String): TxNote? = dao.comment(keys.name(TX_LABEL, txId))?.let { openComment(it) }

    /** True when the store holds the transaction [txId] of [account] as settled, so [put] leaves it as it is. */
    suspend fun isSettled(account: String, txId: String): Boolean = dao.row(keys.name(TX_LABEL, txId), keys.accountKey(account))?.settled == true

    /** The transaction [txId] of [account] as the store holds it, or null when it is not there or does not open. */
    suspend fun tx(account: String, txId: String): LumioTx? =
        dao.row(keys.name(TX_LABEL, txId), keys.accountKey(account))?.let { open(it) }

    /** Every comment in the store. A comment that does not open under the key is left out. */
    suspend fun comments(): List<TxNote> = dao.comments().mapNotNull { openComment(it) }

    /** Truncates the log, so the pages of the rows deleted before it are not left in it (see [truncateLog]). */
    private suspend fun checkpointLog() = truncateLog { dao.truncateLog(SimpleSQLiteQuery(CHECKPOINT_SQL)) }

    private fun rowOf(tx: LumioTx, txId: ByteArray, accountKey: ByteArray): TxRow = TxRow(
        txId = txId,
        accountKey = accountKey,
        assetKey = keys.name(ASSET_LABEL, assetNameOf(TxAssetRef(tx.network, tx.asset.contract))),
        spam = tx.spam,
        settled = tx.status != TxStatus.PENDING && tx.confirmations >= finalityOf(tx.network),
        payload = keys.encKey.use { Aead.seal(it, rowAad(txId, accountKey), json.encodeToString(LumioTx.serializer(), tx).encodeToByteArray()) },
    )

    /** The words that a transaction is found by: its hash, its counterparty, its asset's symbol and name, and its memo. */
    private fun termsOf(tx: LumioTx): Set<String> =
        TxTerms.of(tx.hash) + TxTerms.of(tx.counterparty) + TxTerms.of(tx.asset.symbol) + TxTerms.of(tx.asset.name) + TxTerms.of(tx.memo)

    /** The SQL of [query] over the table's alias `t`, with its values appended to [args] in order. */
    private fun where(query: TxQuery, args: MutableList<Any?>): String {
        val clauses = ArrayList<String>()
        if (query.accounts.isNotEmpty()) {
            clauses += "t.accountKey IN (${marks(query.accounts.size)})"
            query.accounts.forEach { args += keys.accountKey(it) }
        }
        if (query.assets.isNotEmpty()) {
            clauses += "t.assetKey IN (${marks(query.assets.size)})"
            query.assets.forEach { args += keys.name(ASSET_LABEL, assetNameOf(it)) }
        }
        if (!query.includeSpam) clauses += "t.spam = 0"
        val words = TxTerms.of(query.text)
        if (words.isNotEmpty()) {
            // A word matches when the row's own terms or its comment's terms hold it. Every word must match, so the count of matched words is the number of words.
            clauses += "(SELECT COUNT(DISTINCT x.term) FROM tx_term x WHERE x.txId = t.txId " +
                "AND (x.accountKey = t.accountKey OR x.accountKey = ?) AND x.term IN (${marks(words.size)})) = ?"
            args += COMMENT_KEY
            words.forEach { args += keys.name(TERM_LABEL, it) }
            args += words.size.toLong()
        }
        return clauses.joinToString(" AND ").ifEmpty { "1" }
    }

    /** The row of [row] in the clear, or null when the payload does not open under the key or does not decode. */
    private fun open(row: TxRow): LumioTx? = openPayload(row.txId, row.accountKey, row.payload)

    /** The [payload] of the row of [txId] and [accountKey] in the clear, or null when it does not open under the key or does not decode. */
    private fun openPayload(txId: ByteArray, accountKey: ByteArray, payload: ByteArray): LumioTx? {
        val plain = try {
            keys.encKey.use { Aead.open(it, rowAad(txId, accountKey), payload) }
        } catch (e: GeneralSecurityException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        }
        return try {
            json.decodeFromString(LumioTx.serializer(), plain.decodeToString())
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** [tx] passes the filters of [query] that the SQL does not apply. [networks] are the network names that [query] asks for. */
    private fun fits(query: TxQuery, networks: List<String>, tx: LumioTx): Boolean =
        (networks.isEmpty() || networkKey(tx.network) in networks) &&
            (query.fromMs?.let { tx.timestampMs >= it } ?: true) &&
            (query.untilMs?.let { tx.timestampMs < it } ?: true) &&
            (query.directions.isEmpty() || tx.direction in query.directions) &&
            (query.statuses.isEmpty() || tx.status in query.statuses) &&
            (query.amountAbove?.let { amountKeyOf(tx) > TxAmounts.keyOf(it) } ?: true) &&
            (query.amountBelow?.let { amountKeyOf(tx) < TxAmounts.keyOf(it) } ?: true)

    /** The sort of [query]: its field, in its direction, then the ids of the rows, ascending, so rows that tie keep a fixed order. */
    private fun order(query: TxQuery): Comparator<Hit> {
        val column = columnOf(query.sort)
        val byField = if (query.descending) column.reversed() else column
        return Comparator<Hit> { a, b -> byField.compare(a.tx, b.tx) }
            .thenComparator { a, b -> compareBlobs(a.row.txId, b.row.txId) }
            .thenComparator { a, b -> compareBlobs(a.row.accountKey, b.row.accountKey) }
    }

    /** True when the payload of [row] opens under the key, whatever it holds. */
    private fun opens(row: TxRow): Boolean = opensUnderKey(rowAad(row.txId, row.accountKey), row.payload)

    private fun opensComment(row: TxComment): Boolean = opensUnderKey(commentAad(row.txId), row.text)

    private fun opensUnderKey(aad: ByteArray, sealed: ByteArray): Boolean = try {
        keys.encKey.use { Aead.open(it, aad, sealed) }
        true
    } catch (e: GeneralSecurityException) {
        false
    } catch (e: IllegalArgumentException) {
        false
    }

    private fun openComment(row: TxComment): TxNote? {
        val plain = try {
            keys.encKey.use { Aead.open(it, commentAad(row.txId), row.text) }
        } catch (e: GeneralSecurityException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        }
        val payload = try {
            json.decodeFromString(CommentPayload.serializer(), plain.decodeToString())
        } catch (e: SerializationException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        }
        return TxNote(payload.txId, payload.text, row.updatedAt)
    }

    private fun assetNameOf(ref: TxAssetRef): String = "${networkKey(ref.network)}|${ref.contract?.lowercase() ?: NATIVE}"

    private fun rowAad(txId: ByteArray, accountKey: ByteArray): ByteArray = ROW_AAD + txId + accountKey

    private fun commentAad(txId: ByteArray): ByteArray = COMMENT_AAD + txId

    /** The payload of a comment: the transaction it is on, and its text. Its time is a column of its own. */
    @Serializable
    private class CommentPayload(val txId: String, val text: String)

    /** A row that matched, with its opened transaction. */
    private class Hit(val row: TxRow, val tx: LumioTx)

    companion object {
        private const val NATIVE = "native"
        private const val TX_LABEL = "tx"
        private const val ASSET_LABEL = "asset"
        private const val TERM_LABEL = "term"
        private const val PURGE_PAGE = 200

        /**
         * The largest payload a row can hold when this version writes it: the input is cut at its cap and the other fields are short, so a row is about
         * 12 KB at most. A larger row was written with a whole input by an earlier release (#3726), and [capOversized] cuts it before any row is read.
         */
        private const val MAX_PAYLOAD_BYTES = 64L * 1024

        /** The bytes of a payload that one read of [capOversized] takes: well inside a cursor window of about 2 MB. */
        private const val PAYLOAD_PART = 512 * 1024
        /** The key that a comment's terms are filed under. No keyed hash is all zeros, so it never names a row. */
        private val COMMENT_KEY = ByteArray(32)
        private val ROW_AAD = "lumio-tx-row-v1".toByteArray(Charsets.UTF_8)
        private val COMMENT_AAD = "lumio-tx-comment-v1".toByteArray(Charsets.UTF_8)
        private val json = Json

        /**
         * The confirmations at which a transaction on [net] is final: 6 on Bitcoin, and 64 on an EVM network, as the design sets them. Algorand is final in
         * the round that confirms it, so 1.
         */
        internal fun finalityOf(net: NetworkId): Long = when {
            net.isBtc -> 6L
            net.isAlgo -> 1L
            else -> 64L
        }

        /** The decimals of a network's native coin: 8 on Bitcoin, 6 on Algorand, and 18 on every EVM chain that Lumio lists, the registry's and the custom ones. */
        internal fun feeDecimals(net: NetworkId): Int = when {
            net.isBtc -> 8
            net.isAlgo -> 6
            else -> 18
        }

        /** The network's name in the table: its family and its chain. */
        internal fun networkKey(net: NetworkId): String = "${net.idPrefix}:${net.name}"

        /** The amount of [tx] as the sort and the amount filters compare it: its base units, keyed to a fixed width. */
        private fun amountKeyOf(tx: LumioTx): String = TxAmounts.key(tx.amount, tx.asset.decimals)

        /** The fee of [tx] as the sort compares it, in the network's native decimals. */
        private fun feeKeyOf(tx: LumioTx): String = TxAmounts.key(tx.fee ?: BigInteger.ZERO, feeDecimals(tx.network))

        /** The field that [sort] orders by. Asset symbols compare without case, as SQLite's NOCASE collation does: only ASCII letters fold. */
        private fun columnOf(sort: TxSort): Comparator<LumioTx> = when (sort) {
            TxSort.TIMESTAMP -> compareBy<LumioTx> { it.timestampMs }
            TxSort.AMOUNT -> compareBy<LumioTx> { amountKeyOf(it) }
            TxSort.FEE -> compareBy<LumioTx> { feeKeyOf(it) }
            TxSort.ASSET -> compareBy<LumioTx> { asciiFolded(it.asset.symbol) }
            TxSort.DIRECTION -> compareBy<LumioTx> { it.direction.name }
            TxSort.STATUS -> compareBy<LumioTx> { it.status.name }
            TxSort.NETWORK -> compareBy<LumioTx> { networkKey(it.network) }
        }

        private fun asciiFolded(text: String): String = buildString(text.length) {
            for (c in text) append(if (c in 'A'..'Z') c + ('a' - 'A') else c)
        }

        /** Unsigned byte order, then length, which is how SQLite compares two blobs. */
        private fun compareBlobs(a: ByteArray, b: ByteArray): Int {
            for (i in 0 until minOf(a.size, b.size)) {
                val diff = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
                if (diff != 0) return diff
            }
            return a.size - b.size
        }

        private fun marks(n: Int): String = List(n) { "?" }.joinToString(", ")
    }
}
