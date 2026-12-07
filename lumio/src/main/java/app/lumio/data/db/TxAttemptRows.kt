package app.lumio.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

/**
 * One broadcast of a send. [sendKey] is the keyed hash of the send's ID, and [attemptIndex] counts that send's attempts from 0, so they keep the order
 * they were broadcast in. [payload] is the attempt sealed under the vault's key: its kind, transaction id, planned fee, time sent, status, chain and slot.
 * No column names a transaction, a fee or a chain.
 */
@Entity(tableName = "tx_attempt", primaryKeys = ["sendKey", "attemptIndex"])
class TxAttemptRow(
    val sendKey: ByteArray,
    val attemptIndex: Int,
    val payload: ByteArray,
)

/** The table of the broadcast attempts. A send's attempts are read in index order, and counted per send. */
@Dao
abstract class TxAttemptDao {
    @Insert
    abstract suspend fun insertRow(row: TxAttemptRow)

    @Query("SELECT COALESCE(MAX(attemptIndex), -1) + 1 FROM tx_attempt WHERE sendKey = :sendKey")
    abstract suspend fun nextIndex(sendKey: ByteArray): Int

    /** Writes the next attempt of the send [sendKey]. [seal] receives the index of the attempt, which its payload is sealed with. */
    @Transaction
    open suspend fun append(sendKey: ByteArray, seal: (Int) -> ByteArray) {
        val index = nextIndex(sendKey)
        insertRow(TxAttemptRow(sendKey, index, seal(index)))
    }

    @Query("SELECT * FROM tx_attempt WHERE sendKey = :sendKey ORDER BY attemptIndex")
    abstract suspend fun rowsOf(sendKey: ByteArray): List<TxAttemptRow>

    @Query("SELECT COUNT(*) FROM tx_attempt WHERE sendKey = :sendKey")
    abstract suspend fun countOf(sendKey: ByteArray): Int

    @Query("SELECT * FROM tx_attempt")
    abstract suspend fun all(): List<TxAttemptRow>

    @Query("DELETE FROM tx_attempt WHERE sendKey = :sendKey AND attemptIndex = :attemptIndex")
    abstract suspend fun delete(sendKey: ByteArray, attemptIndex: Int)
}
