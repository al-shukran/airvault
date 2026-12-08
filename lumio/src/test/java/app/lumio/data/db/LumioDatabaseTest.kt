package app.lumio.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.lumio.data.containsBytes
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The database file on real SQLite under Robolectric. Robolectric's SQLite zeroes deleted content by default, so each test that needs a deleted row to
 * stay in the file turns `secure_delete` off on the connection that writes it, and the tests then prove what the app does about it.
 */
@RunWith(RobolectricTestRunner::class)
class LumioDatabaseTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()
    private val file get() = File(tmp.root, "lumio-data.db")
    private val marker = "REMNANTMARKER".toByteArray()

    /** Builds [file] with a `tx` table of an older schema holding a row with [marker], at schema [version]. */
    private fun builtByAnEarlierBuild(version: Int) {
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        db.execSQL("CREATE TABLE tx (id INTEGER PRIMARY KEY, assetSymbol TEXT)")
        db.execSQL("INSERT INTO tx (id, assetSymbol) VALUES (1, 'REMNANTMARKER')")
        db.version = version
        db.close()
    }

    /**
     * Builds [file] as the released Lumio did: the current tables, a row with [marker] that was deleted without zeroing, and the released schema number,
     * so a build that trusts the number keeps the row's bytes in the file.
     */
    private fun builtByTheReleasedBuild() {
        LumioDatabase.open(context, file).close()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        db.rawQuery("PRAGMA secure_delete=OFF", null).use { it.moveToFirst() }
        db.execSQL("INSERT INTO tx VALUES (zeroblob(32), zeroblob(32), zeroblob(32), 0, 1, 'REMNANTMARKER')")
        db.execSQL("DELETE FROM tx")
        db.version = RELEASED_SCHEMA
        db.close()
    }

    /**
     * Builds [file] as Lumio 1.1.0 wrote it at schema 3, with [marker] as the plain asset symbol of a transaction, the transaction's term, and a comment
     * with its own term (under the comment key, zeros). The DDL is the schema that Room generated for that build.
     */
    private fun builtByVersionThree() {
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        // Robolectric's SQLite starts a file with auto_vacuum on, which truncates the freed pages at commit and so hides what a migration leaves in
        // them. A device file has it off. The pragma alone did not take effect on this file, so VACUUM applies it.
        db.rawQuery("PRAGMA auto_vacuum=NONE", null).use { it.moveToFirst() }
        db.execSQL("VACUUM")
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
        // The payload spills into overflow pages: DROP TABLE frees more pages than the rebuilt tables reuse, so a freed page keeps the marker
        // unless the migration zeroes it, and the test sees whether it does.
        val payload = ByteArray(PAYLOAD_COPIES * marker.size) { marker[it % marker.size] }
        db.execSQL(
            "INSERT INTO tx VALUES (X'$TX_ID', X'$ACCOUNT_ID', zeroblob(32), 'net', 1, 'a', 'f', 'REMNANTMARKER', 'IN', 'CONFIRMED', 0, 1, ?)",
            arrayOf<Any>(payload),
        )
        db.execSQL("INSERT INTO tx_term VALUES (X'$TX_ID', X'$ACCOUNT_ID', zeroblob(32))")
        db.execSQL("INSERT INTO tx_comment VALUES (X'$TX_ID', X'$COMMENT_TEXT_HEX', 42)")
        db.execSQL("INSERT INTO tx_term VALUES (X'$TX_ID', zeroblob(32), zeroblob(32))")
        db.version = 3
        db.close()
    }

    private fun assertMarkerGone() {
        listOf(file, File(tmp.root, "lumio-data.db-wal")).filter { it.exists() }
            .forEach { assertFalse(it.readBytes().containsBytes(marker), "${it.name} still holds the old row") }
    }

    private fun checkpoint(db: LumioDatabase) {
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    @Test
    fun aFileOfAnOlderSchemaIsReplacedWithoutLeavingItsRowsInAFreePage() {
        builtByAnEarlierBuild(version = 1)
        assertEquals(true, file.readBytes().containsBytes(marker), "the fixture holds the marker")

        val db = LumioDatabase.open(context, file)
        checkpoint(db)
        db.close()

        assertMarkerGone()
    }

    @Test
    fun aFileOfTheReleasedSchemaWithADeletedRowInAFreePageIsCleared() {
        builtByTheReleasedBuild()
        assertEquals(true, file.readBytes().containsBytes(marker), "the free page of the fixture holds the marker")

        val db = LumioDatabase.open(context, file)
        checkpoint(db)
        db.close()

        assertMarkerGone()
    }

    /**
     * Opens [file] with `secure_delete` off from `onConfigure`, which runs before the migrations. The fixture's default is on, so without this the
     * migration's own pragma would never be tested: only that pragma can zero the rows the migration deletes.
     */
    private fun openWithSecureDeleteOffBeforeMigrations(): LumioDatabase = LumioDatabase.open(context, file) {
        openHelperFactory(secureDeleteOffFactory)
    }

    /** Room's open helper, with the callback's `onConfigure` turning `secure_delete` off first. `RoomDatabase.Callback` has no `onConfigure`. */
    private val secureDeleteOffFactory = SupportSQLiteOpenHelper.Factory { configuration ->
        val room = configuration.callback
        val wrapped = object : SupportSQLiteOpenHelper.Callback(room.version) {
            override fun onConfigure(db: SupportSQLiteDatabase) {
                db.query("PRAGMA secure_delete=OFF").use { it.moveToFirst() }
                room.onConfigure(db)
            }

            override fun onCreate(db: SupportSQLiteDatabase) = room.onCreate(db)

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = room.onUpgrade(db, oldVersion, newVersion)

            override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = room.onDowngrade(db, oldVersion, newVersion)

            override fun onOpen(db: SupportSQLiteDatabase) = room.onOpen(db)
        }
        FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration(
                configuration.context,
                configuration.name,
                wrapped,
                configuration.useNoBackupDirectory,
                configuration.allowDataLossOnRecovery,
            ),
        )
    }

    /** A version 3 file opens: its transactions go, since they are a cache the history scan reads again, and its comment and the comment's term stay. */
    @Test
    fun aVersionThreeFileKeepsItsCommentAndDropsItsTransactions() = runBlocking {
        builtByVersionThree()
        assertEquals(true, file.readBytes().containsBytes(marker), "the fixture holds the marker")

        val db = openWithSecureDeleteOffBeforeMigrations()
        val comments = db.txs().comments()
        val rows = db.txs().rowsPage(10, 0)
        val terms = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM tx_term").use { it.moveToFirst(); it.getInt(0) }
        checkpoint(db)
        db.close()

        assertEquals(0, rows.size, "the transactions are a cache, read again")
        assertEquals(1, terms, "only the comment's term is left")
        assertEquals(1, comments.size)
        assertEquals(42L, comments.single().updatedAt)
        assertContentEquals(COMMENT_TEXT.toByteArray(), comments.single().text)
        assertMarkerGone()
    }

    /**
     * Issue #2148: when [LumioDatabase.open] returns on a version 3 file, neither the file nor its write-ahead log holds a value of the old
     * transaction columns. No checkpoint runs before the bytes are read: a copy of the file made right after the upgrade, or an app killed before
     * any later checkpoint, must not hold them either. Both files are read while the database is still open, since closing it checkpoints the log.
     */
    @Test
    fun theOldTransactionValuesAreGoneFromTheFileAndTheLogWhenOpenReturns() {
        builtByVersionThree()
        assertEquals(true, file.readBytes().containsBytes(marker), "the fixture holds the marker")

        val db = LumioDatabase.open(context, file)
        val wal = File(tmp.root, "lumio-data.db-wal")
        val mainBytes = file.readBytes()
        val walBytes = if (wal.exists()) wal.readBytes() else ByteArray(0)
        db.close()

        assertFalse(mainBytes.containsBytes(marker), "lumio-data.db holds an old transaction value when open returns")
        assertFalse(walBytes.containsBytes(marker), "lumio-data.db-wal holds an old transaction value when open returns")
    }

    @Test
    fun theDatabaseZeroesWhatItDeletesEvenWhenTheConnectionStartedWithItOff() = runBlocking {
        val db = LumioDatabase.open(context, file) {
            addCallback(
                object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        db.query("PRAGMA secure_delete=OFF").use { it.moveToFirst() }
                    }
                },
            )
        }
        val row = TxRow(
            txId = ByteArray(32) { 1 }, accountKey = ByteArray(32) { 2 }, assetKey = ByteArray(32) { 3 }, spam = false, settled = true,
            payload = marker,
        )
        db.txs().insertRow(row)
        checkpoint(db)
        assertEquals(true, file.readBytes().containsBytes(marker), "the row is in the file before the delete")

        db.txs().deleteRow(row.txId, row.accountKey)
        checkpoint(db)
        db.close()

        assertMarkerGone()
    }

    /**
     * A corrupt file of an older schema (its header is damaged, so SQLite reports "file is not a database" while the probe opens it) must be zeroed too.
     * A hard link keeps each inode readable after the app unlinks the name, so the test sees what was in the blocks at the moment of the unlink.
     */
    @Test
    fun aCorruptFileOfAnOlderSchemaIsZeroedBeforeItIsUnlinked() {
        builtByAnEarlierBuild(version = 1)
        RandomAccessFile(file, "rw").use { it.write(ByteArray(16) { 0x41 }) }
        val keptDb = File(tmp.root, "kept-db").toPath().also { Files.createLink(it, file.toPath()) }
        assertEquals(true, Files.readAllBytes(keptDb).containsBytes(marker), "the fixture holds the marker")

        LumioDatabase.open(context, file).close()

        assertFalse(Files.readAllBytes(keptDb).containsBytes(marker), "the corrupt database was unlinked with its bytes unzeroed")
    }

    private companion object {
        /** The schema number of Lumio 1.0.0, whose database was written without `secure_delete`. */
        const val RELEASED_SCHEMA = 2

        /** Copies of the marker in the version 3 fixture's payload: enough overflow pages to outlive the tables rebuilt over them. */
        const val PAYLOAD_COPIES = 1000

        /** The ids and the text of the version 3 fixture, as hex and as plain text. */
        val TX_ID = "01".repeat(32)
        val ACCOUNT_ID = "02".repeat(32)
        const val COMMENT_TEXT = "Rent for March"
        val COMMENT_TEXT_HEX = COMMENT_TEXT.toByteArray().joinToString("") { "%02x".format(it) }
    }
}
