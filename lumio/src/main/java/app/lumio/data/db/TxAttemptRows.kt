package app.lumio.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteQuery

/**
 * One broadcast of a send. [sendKey] is the keyed hash of the send's ID, and [accountKey] the keyed hash of the account the send spends from, as the
 * transaction rows name theirs. [attemptIndex] counts that send's attempts from 0, so they keep the order they were broadcast in. [payload] is the attempt
 * sealed under the vault's key: its kind, transaction id, planned fee, time sent, status, chain and slot. No column names a transaction, a fee or a chain.
 */
@Entity(tableName = "tx_attempt", primaryKeys = ["sendKey", "attemptIndex"], indices = [Index(value = ["accountKey"])])
class TxAttemptRow(
    val sendKey: ByteArray,
    val accountKey: ByteArray,
    val attemptIndex: Int,
    val payload: ByteArray,
)

/**
 * The table of the broadcast attempts. A send's attempts are read in index order, and counted per send. An account's attempts are read and deleted
 * together.
 */
@Dao
abstract class TxAttemptDao {
    @Insert
    abstract suspend fun insertRow(row: TxAttemptRow)

    @Query("SELECT COALESCE(MAX(attemptIndex), -1) + 1 FROM tx_attempt WHERE sendKey = :sendKey")
    abstract suspend fun nextIndex(sendKey: ByteArray): Int

    /** Writes the next attempt of the send [sendKey], broadcast from the account [accountKey]. [seal] receives the index of the attempt, which its payload is sealed with. */
    @Transaction
    open suspend fun append(sendKey: ByteArray, accountKey: ByteArray, seal: (Int) -> ByteArray) {
        val index = nextIndex(sendKey)
        insertRow(TxAttemptRow(sendKey, accountKey, index, seal(index)))
    }

    @Query("SELECT * FROM tx_attempt WHERE sendKey = :sendKey ORDER BY attemptIndex")
    abstract suspend fun rowsOf(sendKey: ByteArray): List<TxAttemptRow>

    @Query("SELECT * FROM tx_attempt WHERE accountKey = :accountKey ORDER BY sendKey, attemptIndex")
    abstract suspend fun rowsOfAccount(accountKey: ByteArray): List<TxAttemptRow>

    @Query("SELECT COUNT(*) FROM tx_attempt WHERE sendKey = :sendKey")
    abstract suspend fun countOf(sendKey: ByteArray): Int

    @Query("SELECT * FROM tx_attempt")
    abstract suspend fun all(): List<TxAttemptRow>

    @Query("DELETE FROM tx_attempt WHERE accountKey = :accountKey")
    abstract suspend fun deleteAccount(accountKey: ByteArray): Int

    @Query("DELETE FROM tx_attempt WHERE sendKey = :sendKey AND attemptIndex = :attemptIndex")
    abstract suspend fun delete(sendKey: ByteArray, attemptIndex: Int): Int

    @Query("UPDATE tx_attempt SET payload = :payload WHERE sendKey = :sendKey AND attemptIndex = :attemptIndex")
    abstract suspend fun replacePayload(sendKey: ByteArray, attemptIndex: Int, payload: ByteArray): Int

    /** Runs the checkpoint of [query], which truncates the log (see [TxDao.truncateLog]). */
    @RawQuery
    abstract suspend fun truncateLog(query: SupportSQLiteQuery): Int
}
