package app.lumio.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteQuery

/**
 * One transaction in one account's history. [txId] and [accountKey] are keyed hashes, so no column names a transaction or an account. [payload] is the
 * whole transaction sealed under the vault's key, so the row holds no network, time, amount, asset symbol, direction or status in the clear, apart
 * from [settled]: filter and sort read the rest from the opened payload. [assetKey] is a keyed hash of the asset. [spam] is set by the spam
 * heuristic. [settled] is set once the transaction is final, so a later read never replaces it.
 */
@Entity(tableName = "tx", primaryKeys = ["txId", "accountKey"], indices = [Index(value = ["accountKey"])])
class TxRow(
    val txId: ByteArray,
    val accountKey: ByteArray,
    val assetKey: ByteArray,
    val spam: Boolean,
    val settled: Boolean,
    val payload: ByteArray,
)

/**
 * One search term of a transaction row, or of a comment. A row's terms are keyed by its [txId] and [accountKey]. A comment's terms carry the comment's key
 * in [accountKey], so a search reads a row's terms and its comment's terms as one set. The term is a keyed hash of the word, so the index names no word.
 */
@Entity(tableName = "tx_term", primaryKeys = ["txId", "accountKey", "term"])
class TxTermRow(val txId: ByteArray, val accountKey: ByteArray, val term: ByteArray)

/**
 * A user's comment on one transaction. [txId] is the keyed hash of the transaction's id, and it is the key, so a comment is never evicted with the cache. [text]
 * is sealed: it holds the transaction's id and the comment text. [updatedAt] is the time the comment was last written, in epoch milliseconds.
 */
@Entity(tableName = "tx_comment")
class TxComment(
    @PrimaryKey val txId: ByteArray,
    val text: ByteArray,
    val updatedAt: Long,
)

/** A row of [TxRow] named by its keys, with the size of its payload in bytes, as [TxDao.oversized] lists it. */
class OversizedRow(val txId: ByteArray, val accountKey: ByteArray, val size: Long)

/**
 * The transaction store's table, its term index and its comments. Every write that touches several of them runs in one transaction, so the index never
 * lags behind the rows that it names.
 */
@Dao
abstract class TxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertRow(row: TxRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertTerms(terms: List<TxTermRow>)

    @Query("DELETE FROM tx_term WHERE txId = :txId AND accountKey = :accountKey")
    abstract suspend fun deleteTerms(txId: ByteArray, accountKey: ByteArray): Int

    @Query("DELETE FROM tx WHERE txId = :txId AND accountKey = :accountKey")
    abstract suspend fun deleteRow(txId: ByteArray, accountKey: ByteArray): Int

    @Query("SELECT * FROM tx WHERE txId = :txId AND accountKey = :accountKey")
    abstract suspend fun row(txId: ByteArray, accountKey: ByteArray): TxRow?

    @Query("SELECT * FROM tx WHERE accountKey = :accountKey")
    abstract suspend fun rowsOf(accountKey: ByteArray): List<TxRow>

    @Query("SELECT * FROM tx ORDER BY txId, accountKey LIMIT :limit OFFSET :offset")
    abstract suspend fun rowsPage(limit: Int, offset: Int): List<TxRow>

    /** Deletes the terms that name no row any more: a row's terms whose row is gone, and a comment's terms (under [commentKey]) whose comment is gone. */
    @Query(
        "DELETE FROM tx_term WHERE (accountKey != :commentKey AND NOT EXISTS (SELECT 1 FROM tx WHERE tx.txId = tx_term.txId AND tx.accountKey = tx_term.accountKey)) " +
            "OR (accountKey = :commentKey AND NOT EXISTS (SELECT 1 FROM tx_comment WHERE tx_comment.txId = tx_term.txId))",
    )
    abstract suspend fun deleteOrphanTerms(commentKey: ByteArray): Int

    /** The rows whose payload is larger than [maxBytes], named with their payload's size. It reads no payload, so it works on a row too large to read. */
    @Query("SELECT txId, accountKey, length(payload) AS size FROM tx WHERE length(payload) > :maxBytes")
    abstract suspend fun oversized(maxBytes: Long): List<OversizedRow>

    /** [length] bytes of the payload of one row from byte [start], counted from 1, so a payload too large for one cursor window is read in parts. */
    @Query("SELECT substr(payload, :start, :length) FROM tx WHERE txId = :txId AND accountKey = :accountKey")
    abstract suspend fun payloadPart(txId: ByteArray, accountKey: ByteArray, start: Long, length: Int): ByteArray?

    @Query("SELECT EXISTS(SELECT 1 FROM tx WHERE txId = :txId)")
    abstract suspend fun hasRow(txId: ByteArray): Boolean

    /** The rows that [query] selects. The store filters and sorts them after it opens their payloads. */
    @RawQuery
    abstract suspend fun matching(query: SupportSQLiteQuery): List<TxRow>

    /**
     * Runs `PRAGMA wal_checkpoint(TRUNCATE)` in [query]: the log's pages go into the file and the log is truncated, so it holds no deleted row. Returns the
     * busy column, which is non-zero when a reader kept the log from being truncated.
     */
    @RawQuery
    abstract suspend fun truncateLog(query: SupportSQLiteQuery): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertComment(comment: TxComment)

    @Query("DELETE FROM tx_comment WHERE txId = :txId")
    abstract suspend fun deleteComment(txId: ByteArray): Int

    @Query("SELECT * FROM tx_comment WHERE txId = :txId")
    abstract suspend fun comment(txId: ByteArray): TxComment?

    @Query("SELECT * FROM tx_comment")
    abstract suspend fun comments(): List<TxComment>

    /** Writes [row] with [terms], replacing the row and the terms it had before. Returns how many rows and terms the write removed. */
    @Transaction
    open suspend fun writeRow(row: TxRow, terms: List<TxTermRow>): Int {
        val removed = deleteRow(row.txId, row.accountKey) + deleteTerms(row.txId, row.accountKey)
        insertRow(row)
        insertTerms(terms)
        return removed
    }

    /**
     * Writes [row] with [terms] when the stored row of its id still holds [payload], the one its writer read, so a write since that read is not undone.
     * Returns how many rows and terms the write removed.
     */
    @Transaction
    open suspend fun rewriteRow(row: TxRow, terms: List<TxTermRow>, payload: ByteArray): Int {
        val current = row(row.txId, row.accountKey) ?: return 0
        return if (current.payload.contentEquals(payload)) writeRow(row, terms) else 0
    }

    /** Deletes the row of [txId] for [accountKey], and its terms. Returns how many rows and terms it removed. */
    @Transaction
    open suspend fun removeRow(txId: ByteArray, accountKey: ByteArray): Int {
        val removed = deleteRow(txId, accountKey) + deleteTerms(txId, accountKey)
        return removed
    }

    /**
     * Stores [comment] for [txId], with [terms] under [commentKey], replacing the comment's earlier terms. A null [comment] clears it, and its terms with it.
     */
    @Transaction
    open suspend fun writeComment(txId: ByteArray, commentKey: ByteArray, comment: TxComment?, terms: List<TxTermRow>): Int {
        val removed = deleteTerms(txId, commentKey) + deleteComment(txId)
        if (comment != null) insertComment(comment)
        insertTerms(terms)
        return removed
    }
}
