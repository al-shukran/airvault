package app.lumio.data.db

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.execSQL
import java.io.File
import java.io.RandomAccessFile

/**
 * The database under the cache, the scan queue and the transaction history. Every value in it is sealed, is a keyed hash, or is a plain scalar that
 * names no wallet: the cache's policy codes and entry times, the comments' update times, and a transaction row's spam and settled flags. The scalars
 * of a transaction (its network, time, amount, asset symbol, direction and status) are sealed in its payload. The file lives in the vault's own
 * folder, so a vault wipe deletes it with the rest of the vault.
 */
@Database(
    entities = [KvRow::class, ScanJobRow::class, TxRow::class, TxTermRow::class, TxComment::class, TxAttemptRow::class],
    version = LumioDatabase.VERSION,
    exportSchema = false,
)
abstract class LumioDatabase : RoomDatabase() {
    abstract fun kv(): KvDao

    abstract fun scanJobs(): ScanJobDao

    abstract fun txs(): TxDao

    abstract fun attempts(): TxAttemptDao

    companion object {
        /** The file name of the database, inside the vault's folder. */
        const val FILE_NAME = "lumio-data.db"

        /**
         * The schema number. Version 4 seals a transaction's network, time, amounts, asset symbol, direction and status into its payload, so no plain
         * column names them (see [TxRow]). Version 5 adds the broadcast attempts of each send (see [TxAttemptRow]). A version 3 or 4 file is migrated
         * (see [MIGRATION_3_4] and [MIGRATION_4_5]). Lumio 1.0.0 wrote its database as number 2, before it zeroed content, so a file of an older number
         * is replaced at open (see [open]).
         */
        const val VERSION = 5

        /** The oldest schema number that [open] keeps. A file of an older number holds free pages that Lumio 1.0.0 did not zero, so it is replaced. */
        private const val OLDEST_KEPT_VERSION = 3

        /**
         * Opens the database in [file], creating the file now. The folder of [file] must exist already, which it does while a vault is open. The file
         * is created at once, so a later check that it still exists tells whether a vault wipe has removed it. A file older than [OLDEST_KEPT_VERSION],
         * a file that cannot be read, and a file newer than [VERSION] are overwritten with zeros and deleted before Room sees them, so no page of an
         * older build is left in a free page (the file system may keep the freed blocks until they are reused, as it does for every shredded file). The
         * cache, the scan queue and the history are read from the chains again, so no owner data is lost. A deleted row is overwritten with zeros, not
         * left in a free page: the rows of a replaced vault keep keyed hashes that must not outlive it. A file of a kept number is migrated by Room.
         * [configure] adjusts the builder, for tests.
         */
        fun open(context: Context, file: File, configure: RoomDatabase.Builder<LumioDatabase>.() -> Unit = {}): LumioDatabase {
            eraseIfOfAnotherVersion(file)
            return Room.databaseBuilder(context.applicationContext, LumioDatabase::class.java, file.absolutePath)
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                .apply(configure)
                .build()
                .also { it.openHelper.writableDatabase.overwriteDeletedContent() }
        }

        /**
         * Version 3 to 4: `tx` is rebuilt without its plain columns. Its rows are a cache that the history scan reads again, so they are dropped, and
         * the database zeroes them on the way out (`secure_delete`, set here as the migration runs before [open] sets it). The comments stay, and so do
         * the terms of the comments (the rows of `tx_term` under the comment key), which search still needs. `tx_term` keeps its schema. A `VACUUM` is not
         * run: Room runs a migration inside a transaction, where `VACUUM` is refused.
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("PRAGMA secure_delete = ON")
                connection.execSQL("DELETE FROM tx_term WHERE accountKey <> zeroblob(32)")
                connection.execSQL("DELETE FROM tx")
                connection.execSQL("DROP TABLE tx")
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tx` (`txId` BLOB NOT NULL, `accountKey` BLOB NOT NULL, `assetKey` BLOB NOT NULL, " +
                        "`spam` INTEGER NOT NULL, `settled` INTEGER NOT NULL, `payload` BLOB NOT NULL, PRIMARY KEY(`txId`, `accountKey`))",
                )
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tx_accountKey` ON `tx` (`accountKey`)")
            }
        }

        /**
         * Version 4 to 5: `tx_attempt` is created empty. Each send's attempts are written from now on, so no earlier send has any. Its index on the account
         * key finds the attempts of a removed wallet.
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tx_attempt` (`sendKey` BLOB NOT NULL, `accountKey` BLOB NOT NULL, `attemptIndex` INTEGER NOT NULL, " +
                        "`payload` BLOB NOT NULL, PRIMARY KEY(`sendKey`, `attemptIndex`))",
                )
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tx_attempt_accountKey` ON `tx_attempt` (`accountKey`)")
            }
        }

        /** Zeroes and deletes [file] and its log files when its schema number is older than [OLDEST_KEPT_VERSION], newer than [VERSION], or unreadable. */
        private fun eraseIfOfAnotherVersion(file: File) {
            if (!file.exists()) return
            val version = try {
                // The default handler would unlink a corrupt file without zeroing it, so the probe gets one that leaves the file for the loop below.
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY, DatabaseErrorHandler { }).use { it.version }
            } catch (_: RuntimeException) {
                -1
            }
            if (version in OLDEST_KEPT_VERSION..VERSION) return
            listOf("", "-journal", "-wal", "-shm").map { File(file.path + it) }.filter { it.exists() }.forEach {
                RandomAccessFile(it, "rw").use { raf ->
                    val zeros = ByteArray(ZERO_CHUNK)
                    var left = raf.length()
                    while (left > 0) {
                        raf.write(zeros, 0, minOf(left, zeros.size.toLong()).toInt())
                        left -= zeros.size
                    }
                    raf.fd.sync()
                }
                it.delete()
            }
        }

        private const val ZERO_CHUNK = 8192

        /** Turns `secure_delete` on for the connection that writes, inside a transaction, which a statement of this connection always joins. */
        private fun SupportSQLiteDatabase.overwriteDeletedContent() {
            beginTransaction()
            try {
                query("PRAGMA secure_delete=ON").use { it.moveToFirst() }
                setTransactionSuccessful()
            } finally {
                endTransaction()
            }
        }
    }
}
