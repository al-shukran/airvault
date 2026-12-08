package app.lumio.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Issue #2148 on a device's own SQLite: when [LumioDatabase.open] returns on a file that Lumio 1.1.0 wrote at schema 3, neither `lumio-data.db` nor
 * its write-ahead log holds a value of the old transaction columns. No checkpoint runs before the bytes are read, and both files are read while the
 * database is still open, since closing it checkpoints the log.
 */
@RunWith(AndroidJUnit4::class)
class LumioDatabaseUpgradeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "lumio-2148-${System.nanoTime()}").apply { mkdirs() }
    private val file = File(dir, LumioDatabase.FILE_NAME)
    private val marker = "REMNANTMARKER".toByteArray()

    @After
    fun deleteTheFiles() {
        dir.deleteRecursively()
    }

    /**
     * Writes [file] as Lumio 1.1.0 wrote it at schema 3, in write-ahead log mode, with [marker] as the plain asset symbol of a transaction and in
     * its payload, which spills into overflow pages. Auto-vacuum is off, so pages the migration frees stay in the file unless they are zeroed. The
     * DDL is the schema that Room generated for that build.
     */
    private fun builtByVersionThree() {
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        db.rawQuery("PRAGMA auto_vacuum=NONE", null).use { it.moveToFirst() }
        db.execSQL("VACUUM")
        db.enableWriteAheadLogging()
        db.execSQL("CREATE TABLE IF NOT EXISTS `kv` (`k` BLOB NOT NULL, `v` BLOB NOT NULL, `policy` INTEGER NOT NULL, `atMs` INTEGER NOT NULL, PRIMARY KEY(`k`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `scan_job` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `payload` BLOB NOT NULL)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tx` (`txId` BLOB NOT NULL, `accountKey` BLOB NOT NULL, `assetKey` BLOB NOT NULL, `network` TEXT NOT NULL, " +
                "`timestampMs` INTEGER NOT NULL, `amountKey` TEXT NOT NULL, `feeKey` TEXT NOT NULL, `assetSymbol` TEXT NOT NULL, `direction` TEXT NOT NULL, " +
                "`status` TEXT NOT NULL, `spam` INTEGER NOT NULL, `settled` INTEGER NOT NULL, `payload` BLOB NOT NULL, PRIMARY KEY(`txId`, `accountKey`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tx_accountKey` ON `tx` (`accountKey`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `tx_term` (`txId` BLOB NOT NULL, `accountKey` BLOB NOT NULL, `term` BLOB NOT NULL, PRIMARY KEY(`txId`, `accountKey`, `term`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `tx_comment` (`txId` BLOB NOT NULL, `text` BLOB NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`txId`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '212c4fc9a81adb9e72dbf6400af64874')")
        val payload = ByteArray(PAYLOAD_COPIES * marker.size) { marker[it % marker.size] }
        db.execSQL(
            "INSERT INTO tx VALUES (X'$TX_ID', X'$ACCOUNT_ID', zeroblob(32), 'net', 1, 'a', 'f', 'REMNANTMARKER', 'IN', 'CONFIRMED', 0, 1, ?)",
            arrayOf<Any>(payload),
        )
        db.execSQL("INSERT INTO tx_term VALUES (X'$TX_ID', X'$ACCOUNT_ID', zeroblob(32))")
        db.version = 3
        db.close()
    }

    @Test
    fun theOldTransactionColumnsAreGoneFromTheFileWhenOpenReturns() {
        builtByVersionThree()
        assertTrue("the fixture holds the marker", file.readBytes().containsBytes(marker))

        val db = LumioDatabase.open(context, file)
        val wal = File(dir, LumioDatabase.FILE_NAME + "-wal")
        val mainBytes = file.readBytes()
        val walBytes = if (wal.exists()) wal.readBytes() else ByteArray(0)
        db.close()

        assertFalse("lumio-data.db holds an old transaction value when open returns", mainBytes.containsBytes(marker))
        assertFalse("lumio-data.db-wal holds an old transaction value when open returns", walBytes.containsBytes(marker))
    }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean =
        (0..size - needle.size).any { start -> needle.indices.all { this[start + it] == needle[it] } }

    private companion object {
        /** Copies of the marker in the payload: enough overflow pages to outlive the tables rebuilt over them. */
        const val PAYLOAD_COPIES = 1000

        val TX_ID = "01".repeat(32)
        val ACCOUNT_ID = "02".repeat(32)
    }
}
