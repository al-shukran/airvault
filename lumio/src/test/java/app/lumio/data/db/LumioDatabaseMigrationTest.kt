package app.lumio.data.db

import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The migrations that reach schema 5 on real SQLite under Robolectric. A version 4 file keeps its rows and gets an empty attempt table. A version 3 file
 * migrates through 4 to 5 and then takes attempt rows.
 */
@RunWith(RobolectricTestRunner::class)
class LumioDatabaseMigrationTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()
    private val file get() = File(tmp.root, "lumio-data.db")

    /** The tables that schemas 3 to 5 share, as Room generated them. */
    private fun sharedTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS kv (k BLOB NOT NULL, v BLOB NOT NULL, policy INTEGER NOT NULL, atMs INTEGER NOT NULL, PRIMARY KEY(k))")
        db.execSQL("CREATE TABLE IF NOT EXISTS scan_job (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, payload BLOB NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS tx_term (txId BLOB NOT NULL, accountKey BLOB NOT NULL, term BLOB NOT NULL, PRIMARY KEY(txId, accountKey, term))")
        db.execSQL("CREATE TABLE IF NOT EXISTS tx_comment (txId BLOB NOT NULL, text BLOB NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(txId))")
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '212c4fc9a81adb9e72dbf6400af64874')")
    }

    /** Builds [file] as schema 4, with one row in each table that schema 4 keeps. */
    private fun builtAsVersionFour() {
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        sharedTables(db)
        db.execSQL("CREATE TABLE IF NOT EXISTS tx (txId BLOB NOT NULL, accountKey BLOB NOT NULL, assetKey BLOB NOT NULL, spam INTEGER NOT NULL, settled INTEGER NOT NULL, payload BLOB NOT NULL, PRIMARY KEY(txId, accountKey))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_tx_accountKey ON tx (accountKey)")
        db.execSQL("INSERT INTO tx VALUES (X'01', X'02', X'03', 0, 1, X'726F772D7061796C6F6164')")
        db.execSQL("INSERT INTO tx_term VALUES (X'01', X'02', X'04')")
        db.execSQL("INSERT INTO tx_comment VALUES (X'01', X'05', 42)")
        db.version = 4
        db.close()
    }

    /** Builds [file] as schema 3, with one transaction row that schema 4 drops. */
    private fun builtAsVersionThree() {
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        sharedTables(db)
        db.execSQL("CREATE TABLE IF NOT EXISTS tx (txId BLOB NOT NULL, accountKey BLOB NOT NULL, assetKey BLOB NOT NULL, network TEXT NOT NULL, timestampMs INTEGER NOT NULL, amountKey TEXT NOT NULL, feeKey TEXT NOT NULL, assetSymbol TEXT NOT NULL, direction TEXT NOT NULL, status TEXT NOT NULL, spam INTEGER NOT NULL, settled INTEGER NOT NULL, payload BLOB NOT NULL, PRIMARY KEY(txId, accountKey))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_tx_accountKey ON tx (accountKey)")
        db.execSQL("INSERT INTO tx VALUES (X'01', X'02', zeroblob(32), 'net', 1, 'a', 'f', 'SYM', 'IN', 'CONFIRMED', 0, 1, X'00')")
        db.version = 3
        db.close()
    }

    private fun attemptRows(db: LumioDatabase): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM tx_attempt").use { it.moveToFirst(); it.getInt(0) }

    @Test
    fun aVersionFourFileKeepsItsRowsAndGetsAnEmptyAttemptTable() = runBlocking {
        builtAsVersionFour()

        val db = LumioDatabase.open(context, file)
        val rows = db.txs().rowsPage(10, 0)
        assertEquals(1, rows.size)
        assertEquals("row-payload", rows.single().payload.decodeToString())
        assertEquals(1, db.txs().comments().size)
        assertEquals(0, attemptRows(db))
        db.close()
    }

    @Test
    fun aVersionThreeFileMigratesToAnAttemptTableThatAcceptsRows() = runBlocking {
        builtAsVersionThree()

        val db = LumioDatabase.open(context, file)
        assertEquals(0, db.txs().rowsPage(10, 0).size)
        assertEquals(0, attemptRows(db))
        db.attempts().insertRow(TxAttemptRow(ByteArray(32), ByteArray(32), 0, byteArrayOf(1)))
        assertEquals(1, attemptRows(db))
        db.close()
    }
}
