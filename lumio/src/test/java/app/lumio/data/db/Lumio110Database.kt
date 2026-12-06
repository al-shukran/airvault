package app.lumio.data.db

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Writes [file] as Lumio 1.1.0 wrote it at schema 3, with [rows] transactions of [account] in its `tx` table, as plain columns. The DDL is the schema
 * that Room generated for that build. Transaction `i` has the id that [txId] gives it, so the rows are distinct.
 */
fun writeLumio110Database(file: File, account: ByteArray, rows: Int) {
    SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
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
        repeat(rows) { i ->
            db.execSQL(
                "INSERT INTO tx VALUES (?, ?, zeroblob(32), 'eip155:1', 1, 'a', 'f', 'ETH', 'IN', 'CONFIRMED', 0, 1, zeroblob(8))",
                arrayOf<Any>(txId(i), account),
            )
        }
        db.version = 3
    }
}

/** The 32-byte id of transaction [i]. */
fun txId(i: Int): ByteArray = ByteArray(32).also {
    it[30] = (i shr 8).toByte()
    it[31] = i.toByte()
}
