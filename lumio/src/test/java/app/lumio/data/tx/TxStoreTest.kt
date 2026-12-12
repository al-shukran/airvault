package app.lumio.data.tx

import app.lensly.core.vault.Aead
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.ETH
import app.lumio.data.containsBytes
import app.lumio.data.db.LumioDatabase
import app.lumio.data.db.TxRow
import app.lumio.data.db.truncateLog
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import java.util.concurrent.Executor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The transaction store on Robolectric, with a real Room database file and keys derived from a vault session. The fixture is eight transactions across
 * two accounts, one of them spam and one pending, so each filter, sort and search has rows that it must include and rows that it must leave out.
 */
@RunWith(RobolectricTestRunner::class)
class TxStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var database: LumioDatabase
    private lateinit var store: TxStore

    private val me = "0x" + "ab".repeat(20)
    private val other = "0x" + "77".repeat(20)
    private val bob = "0x" + "cd".repeat(20)
    private val carol = "0x" + "ef".repeat(20)
    private val spamSender = "0x" + "56".repeat(20)
    private val usdc = "0x" + "ee".repeat(20)
    private val native = TxAsset(null, "ETH", "Ether", 18)
    private val usdcAsset = TxAsset(usdc, "USDC", "USD Coin", 6)
    private val btc = NetworkId(Networks.BTC_MAINNET, testnet = false)
    private val btcAccount = "bc1qmine"
    private val oneEth: BigInteger = BigInteger.TEN.pow(18)
    private val fee: BigInteger = BigInteger.valueOf(21_000L) * BigInteger.valueOf(20_000_000_000L)

    /** The reads of the store by a search: each statement that selects the rows of a query. */
    private val reads = AtomicInteger()

    @Before
    fun open() {
        database = LumioDatabase.open(context, File(tmp.root, "tx.db")) {
            setQueryCallback({ sql, _ -> if (sql.startsWith("SELECT t.* FROM tx t ")) reads.incrementAndGet() }, Executor { it.run() })
        }
        store = TxStore(database.txs(), keys())
    }

    @After
    fun close() {
        database.close()
    }

    private fun keys(seed: Int = 1): TxKeys =
        TxKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + seed).toByte() }))

    private fun hashOf(n: Int): String = "0x" + n.toString(16).padStart(64, '0')

    private fun tx(
        n: Int,
        timestampMs: Long,
        amount: BigInteger,
        direction: TxDirection = TxDirection.IN,
        asset: TxAsset = native,
        counterparty: String? = bob,
        status: TxStatus = TxStatus.CONFIRMED,
        confirmations: Long = 1_000L,
        fee: BigInteger? = null,
        memo: String? = null,
        spam: Boolean = false,
        account: String = me,
    ): LumioTx = LumioTx(
        id = "EVM:1:${hashOf(n)}:${asset.contract ?: "native"}",
        network = ETH,
        account = account,
        hash = hashOf(n),
        timestampMs = timestampMs,
        asset = asset,
        amount = amount,
        direction = direction,
        fee = fee,
        counterparty = counterparty,
        status = status,
        confirmations = confirmations,
        inputData = null,
        memo = memo,
        spam = spam,
    )

    /** The eight transactions. Their timestamps are 1000 to 8000, so the newest first order is 7, 6, 4, 2, 3, 1, with 5 spam and 8 on another account. */
    private val rows: List<LumioTx> = listOf(
        tx(1, 1_000L, oneEth.multiply(BigInteger.valueOf(2)), memo = "Rent for March"),
        tx(2, 3_000L, oneEth, direction = TxDirection.OUT, counterparty = carol, fee = fee),
        tx(3, 2_000L, BigInteger.valueOf(500_000_000L), asset = usdcAsset, counterparty = carol),
        tx(4, 4_000L, BigInteger.ZERO, direction = TxDirection.OUT, status = TxStatus.FAILED, fee = BigInteger.valueOf(300_000_000_000_000L)),
        tx(5, 5_000L, BigInteger.ZERO, asset = usdcAsset, counterparty = spamSender, spam = true),
        tx(6, 6_000L, oneEth.divide(BigInteger.valueOf(2)), direction = TxDirection.SELF, counterparty = null),
        tx(7, 7_000L, oneEth.divide(BigInteger.TEN), status = TxStatus.PENDING, confirmations = 0L),
        tx(8, 8_000L, oneEth, account = other),
    )

    private fun btcTx(name: String, status: TxStatus, confirmations: Long) = LumioTx(
        id = "BTC:mainnet:$name",
        network = btc,
        account = btcAccount,
        hash = name,
        timestampMs = 1_000L,
        asset = BTC_ASSET,
        amount = BigInteger.valueOf(5_000L),
        direction = TxDirection.IN,
        fee = null,
        counterparty = "bc1qother",
        status = status,
        confirmations = confirmations,
        inputData = null,
        memo = null,
    )

    private fun seed() = runBlocking { store.put(rows) }

    private fun query(q: TxQuery): List<LumioTx> = runBlocking { store.page(q, 0, 100) }

    /** The transaction numbers of [txs], from the hash that [hashOf] made. */
    private fun List<LumioTx>.numbers(): List<Int> = map { it.hash.removePrefix("0x").trimStart('0').toInt(16) }

    @Test
    fun aStoredTransactionReadsBackAsItWasWritten() = runBlocking {
        store.put(listOf(rows[0]))

        assertEquals(rows[0], store.page(TxQuery(accounts = setOf(me)), 0, 10).single())
    }

    @Test
    fun aSearchReadsTheStoreOnceAndItsSpamFlagIsTheFilterOfTheCount() {
        seed()
        reads.set(0)

        val matches = runBlocking { store.search(TxQuery(accounts = setOf(me), includeSpam = true)) }

        assertEquals(1, reads.get(), "one read of the store serves the page, the count and the spam count")
        assertEquals(7, matches.size)
        assertEquals(runBlocking<Int> { store.count(TxQuery(accounts = setOf(me))) }, matches.count { !it.spam })
    }

    @Test
    fun theDefaultOrderIsNewestFirstAndSpamIsLeftOut() {
        seed()

        assertEquals(listOf(7, 6, 4, 2, 3, 1), query(TxQuery(accounts = setOf(me))).numbers())
        assertEquals(6, runBlocking { store.count(TxQuery(accounts = setOf(me))) })
        assertEquals(7, runBlocking { store.count(TxQuery(accounts = setOf(me), includeSpam = true)) })
    }

    @Test
    fun aSearchFindsTheHashTheCounterpartyTheMemoTheAssetAndTheComment() {
        seed()

        assertEquals(listOf(2), query(TxQuery(accounts = setOf(me), text = hashOf(2))).numbers())
        assertEquals(listOf(2, 3), query(TxQuery(accounts = setOf(me), text = carol)).numbers())
        assertEquals(listOf(1), query(TxQuery(accounts = setOf(me), text = "march")).numbers())
        assertEquals(listOf(3), query(TxQuery(accounts = setOf(me), text = "usdc")).numbers())
        assertEquals(listOf(1), query(TxQuery(accounts = setOf(me), text = "MARCH rent")).numbers())
        assertEquals(emptyList(), query(TxQuery(accounts = setOf(me), text = "rent deposit")).numbers())
        runBlocking { store.setComment(rows[1].id, "paid the deposit", 9_000L) }
        assertEquals(listOf(2), query(TxQuery(accounts = setOf(me), text = "deposit")).numbers())
    }

    @Test
    fun filtersNarrowByAccountNetworkAssetTimeDirectionStatusAndAmount() {
        seed()

        assertEquals(listOf(8), query(TxQuery(accounts = setOf(other))).numbers())
        assertEquals(listOf(3), query(TxQuery(accounts = setOf(me), assets = setOf(TxAssetRef(ETH, usdc)))).numbers())
        assertEquals(listOf(2, 3), query(TxQuery(accounts = setOf(me), fromMs = 2_000L, untilMs = 4_000L)).numbers())
        assertEquals(listOf(4, 2), query(TxQuery(accounts = setOf(me), directions = setOf(TxDirection.OUT))).numbers())
        assertEquals(listOf(4), query(TxQuery(accounts = setOf(me), statuses = setOf(TxStatus.FAILED))).numbers())
        assertEquals(listOf(7), query(TxQuery(accounts = setOf(me), statuses = setOf(TxStatus.PENDING))).numbers())
        assertEquals(listOf(2, 3, 1), query(TxQuery(accounts = setOf(me), amountAbove = BigDecimal("0.5"))).numbers())
        assertEquals(listOf(7, 4), query(TxQuery(accounts = setOf(me), amountBelow = BigDecimal("0.5"))).numbers())
    }

    @Test
    fun everySortableFieldSortsInBothDirections() {
        seed()
        fun ids(sort: TxSort, descending: Boolean) = query(TxQuery(accounts = setOf(me), sort = sort, descending = descending)).numbers()

        assertEquals(listOf(1, 3, 2, 4, 6, 7), ids(TxSort.TIMESTAMP, descending = false))
        assertEquals(listOf(3, 1, 2, 6, 7, 4), ids(TxSort.AMOUNT, descending = true))
        assertEquals(listOf(4, 7, 6, 2, 1, 3), ids(TxSort.AMOUNT, descending = false))
        assertEquals(listOf(2, 4), ids(TxSort.FEE, descending = true).take(2))
        assertEquals(3, ids(TxSort.ASSET, descending = false).last())
        assertEquals(6, ids(TxSort.DIRECTION, descending = false).last())
        assertEquals(7, ids(TxSort.STATUS, descending = true).first())
    }

    @Test
    fun pagesCoverTheWholeResultOnceInOrder() {
        seed()
        val q = TxQuery(accounts = setOf(me), sort = TxSort.AMOUNT)

        val all = query(q).numbers()
        val paged = listOf(0, 2, 4).flatMap { offset -> runBlocking { store.page(q, offset, 2) }.numbers() }

        assertEquals(all, paged)
        assertEquals(all.size, runBlocking { store.count(q) })
    }

    @Test
    fun aNetworkFilterKeepsTheTransactionsOfTheNetworksAsked() {
        seed()

        assertEquals(listOf(7, 6, 4, 2, 3, 1), query(TxQuery(accounts = setOf(me), networks = setOf(ETH))).numbers())
        assertEquals(emptyList(), query(TxQuery(accounts = setOf(me), networks = setOf(btc))).numbers())
    }

    @Test
    fun theTableNamesNoScalarOfATransactionAndTheFileHoldsNoPlaintextOfIt() = runBlocking {
        val asset = TxAsset(null, "PLAINSYM", "Plain Coin", 6)
        val amount = BigInteger.valueOf(123_456_789L)
        store.put(listOf(tx(1, 1_000L, amount, asset = asset)))
        val columns = database.openHelper.readableDatabase.query("SELECT * FROM tx").use { it.columnNames.toList() }
        assertEquals(listOf("txId", "accountKey", "assetKey", "spam", "settled", "payload"), columns)

        database.close()
        val bytes = File(tmp.root, "tx.db").readBytes()
        listOf("PLAINSYM", "Plain Coin", TxAmounts.key(amount, 6)).forEach { secret ->
            assertFalse(bytes.containsBytes(secret.toByteArray()), "$secret must not be in the file in clear")
        }
    }

    @Test
    fun aSettledTransactionIsNeverReplaced() {
        runBlocking { store.put(listOf(rows[1])) }

        runBlocking { store.put(listOf(rows[1].copy(amount = BigInteger.ONE))) }

        assertEquals(oneEth, query(TxQuery(accounts = setOf(me))).single().amount)
    }

    @Test
    fun aPendingTransactionIsReplacedByItsConfirmedForm() {
        runBlocking { store.put(listOf(rows[6])) }

        runBlocking { store.put(listOf(rows[6].copy(status = TxStatus.CONFIRMED, confirmations = 2L))) }

        assertEquals(TxStatus.CONFIRMED, query(TxQuery(accounts = setOf(me))).single().status)
    }

    @Test
    fun droppingPendingRemovesOnlyThePendingRowsTheNetworkNoLongerLists() = runBlocking {
        store.put(listOf(btcTx("aa", TxStatus.PENDING, 0L), btcTx("bb", TxStatus.PENDING, 0L), btcTx("cc", TxStatus.CONFIRMED, 10L)))

        store.dropPending(btcAccount, btc, keep = setOf("BTC:mainnet:bb"))

        assertEquals(setOf("bb", "cc"), store.page(TxQuery(accounts = setOf(btcAccount)), 0, 10).map { it.hash }.toSet())
    }

    @Test
    fun droppingPendingRemovesAPendingRowThatOpensButDoesNotDecode() = runBlocking {
        store.put(listOf(btcTx("aa", TxStatus.PENDING, 0L), btcTx("cc", TxStatus.CONFIRMED, 10L)))
        // Each payload is replaced by sealed text that is not a transaction. The rows keep their names and their settled flags.
        for (row in database.txs().rowsPage(10, 0)) {
            val aad = "lumio-tx-row-v1".toByteArray() + row.txId + row.accountKey
            database.txs().insertRow(TxRow(row.txId, row.accountKey, row.assetKey, row.spam, row.settled, keys().encKey.use { Aead.seal(it, aad, "{not a transaction".toByteArray()) }))
        }

        store.dropPending(btcAccount, btc, keep = emptySet())

        assertEquals(listOf(true), database.txs().rowsPage(10, 0).map { it.settled }, "the pending row is gone and the settled row stays")
    }

    @Test
    fun counterpartiesAreTheNonSpamAddressesTheAccountHasDealtWith() {
        seed()

        assertEquals(setOf(bob, carol), runBlocking { store.counterparties(me) })
    }

    @Test
    fun removingAnAccountDropsItsRowsAndTheCommentsNoOtherAccountLists() = runBlocking {
        seed()
        store.put(listOf(rows[1].copy(account = other)))
        store.setComment(rows[0].id, "Rent for March", 9_000L)
        store.setComment(rows[1].id, "paid the deposit", 9_000L)

        store.removeAccounts(listOf(me))

        assertEquals(0, store.count(TxQuery(accounts = setOf(me), includeSpam = true)))
        assertEquals(listOf(8, 2), query(TxQuery(accounts = setOf(other))).numbers())
        assertNull(store.comment(rows[0].id))
        assertEquals(listOf(rows[1].id), store.comments().map { it.txId })
        assertEquals(emptyList(), query(TxQuery(accounts = setOf(other), text = "march")).numbers())
    }

    @Test
    fun aCommentIsStoredSearchedAndClearedWithoutEviction() {
        seed()
        runBlocking { store.setComment(rows[1].id, "paid the deposit", 9_000L) }

        assertEquals(TxNote(rows[1].id, "paid the deposit", 9_000L), runBlocking { store.comment(rows[1].id) })
        assertEquals(1, runBlocking { store.comments() }.size)
        runBlocking { store.clearComment(rows[1].id) }

        assertNull(runBlocking { store.comment(rows[1].id) })
        assertEquals(emptyList(), query(TxQuery(accounts = setOf(me), text = "deposit")).numbers())
    }

    @Test
    fun theDatabaseFileHoldsNoHashAddressMemoOrCommentInTheClear() {
        seed()
        runBlocking { store.setComment(rows[0].id, "Paid the landlord", 9_000L) }
        database.close()

        val bytes = File(tmp.root, "tx.db").readBytes()
        listOf(hashOf(1), bob, carol, "Rent for March", "Paid the landlord").forEach { secret ->
            assertFalse(bytes.containsBytes(secret.toByteArray()), "$secret must not be in the file in clear")
        }
    }

    @Test
    fun anOversizedRowStoredByAnEarlierReleaseKeepsItsCommentAndTermsAndOnlyItsInputIsCut() = runBlocking {
        // An earlier release stored the whole input: this row is too large for a cursor window, so no read of the history worked (#3726).
        val huge = tx(1, 1_000L, oneEth).copy(inputData = "0x" + "41".repeat(2_000_000))
        val normal = tx(2, 2_000L, oneEth)
        store.put(listOf(huge, normal))
        store.setComment(huge.id, "paid the deposit", 9_000L)

        store.purgeUnreadable()

        // A settled row that a refresh may never list again (Prefer RPC, past the refresh window) stays, with its comment and its terms.
        assertEquals(listOf(normal.id, huge.id), store.page(TxQuery(), 0, 10).map { it.id })
        assertEquals(huge.copy(inputData = huge.inputData!!.take(8_002)), store.tx(me, huge.id))
        assertTrue(store.isSettled(me, huge.id))
        assertEquals("paid the deposit", store.comment(huge.id)?.text)
        assertEquals(listOf(huge.id), store.page(TxQuery(text = "deposit"), 0, 10).map { it.id })
        assertEquals(listOf(huge.id), store.page(TxQuery(text = hashOf(1)), 0, 10).map { it.id })
    }

    @Test
    fun aReadableRowOverThePayloadLimitAndAPendingOversizedRowKeepTheirStateAfterThePurge() = runBlocking {
        // A contract deployment an earlier release stored whole: about 80 KB, which a cursor window still reads.
        val deploy = tx(1, 1_000L, oneEth).copy(inputData = "0x" + "60".repeat(40_000))
        val pending = tx(7, 7_000L, oneEth, status = TxStatus.PENDING, confirmations = 0L).copy(inputData = "0x" + "41".repeat(2_000_000))
        store.put(listOf(deploy, pending))

        store.purgeUnreadable()

        assertEquals(deploy.copy(inputData = deploy.inputData!!.take(8_002)), store.tx(me, deploy.id))
        assertEquals(listOf(pending.copy(inputData = pending.inputData!!.take(8_002))), store.pendingOf(me, ETH))
    }

    @Test
    fun purgeUnreadableDeletesTheRowsCommentsAndTermsOfAnotherKeyAndKeepsItsOwn() = runBlocking {
        // Rows and a comment that an older vault key sealed, as a replaced vault leaves them in the shared database.
        val older = TxStore(database.txs(), keys(seed = 2))
        older.put(listOf(rows[0], rows[1]))
        older.setComment(rows[0].id, "old note", 1L)
        store.put(listOf(rows[2]))
        store.setComment(rows[2].id, "own note", 2L)
        assertEquals(3, rowsIn("tx"))

        store.purgeUnreadable()

        assertEquals(1, rowsIn("tx"), "only the open key's row is left")
        assertEquals(1, rowsIn("tx_comment"), "only the open key's comment is left")
        assertEquals(0, rowsIn("tx_term WHERE txId NOT IN (SELECT txId FROM tx UNION SELECT txId FROM tx_comment)"), "no term names a deleted row")
        assertEquals(listOf(3), store.page(TxQuery(), 0, 10).numbers())
        assertEquals(listOf(rows[2].id), store.comments().map { it.txId })
        assertEquals(true, rowsIn("tx_term") > 0, "the own row's terms are kept")
    }

    @Test
    fun purgeUnreadableWalksPastTheRowsItKeepsAndDeletesThoseBetween() = runBlocking {
        val older = TxStore(database.txs(), keys(seed = 2))
        // More rows than one page, of two keys.
        val many = (1..450).map { tx(it, it * 10L, BigInteger.ONE) }
        older.put(many.filter { it.timestampMs % 20L == 0L })
        store.put(many.filter { it.timestampMs % 20L != 0L })

        store.purgeUnreadable()

        assertEquals(225, rowsIn("tx"))
        assertEquals(225, store.count(TxQuery(includeSpam = true)))
    }

    @Test
    fun purgeUnreadableKeepsARowThatOpensButDoesNotDecode() = runBlocking {
        store.put(listOf(rows[0]))
        val row = database.txs().rowsPage(1, 0).single()
        // Sealed under the open key and the row's own name, but the payload is not a transaction.
        val damaged = TxRow(
            row.txId, row.accountKey, row.assetKey, row.spam, row.settled,
            keys().encKey.use { Aead.seal(it, "lumio-tx-row-v1".toByteArray() + row.txId + row.accountKey, "{not a transaction".toByteArray()) },
        )
        database.txs().insertRow(damaged)

        store.purgeUnreadable()

        assertEquals(1, rowsIn("tx"), "only a row that no session opens is the old vault's")
    }

    @Test
    fun purgeUnreadableLeavesNoPlainColumnOfADeletedRowInTheDatabaseOrItsLog() = runBlocking {
        val older = TxStore(database.txs(), keys(seed = 2))
        older.put(listOf(tx(1, 1_000L, oneEth, asset = TxAsset(null, "REMNANTSYM", "Remnant Coin", 18))))
        // The keyed hash that names the deleted row: it is a plain column, and it must not outlive the purge in the file or its log.
        val marker = database.txs().rowsPage(10, 0).single().txId
        store.put(listOf(rows[2]))
        val files = listOf(File(tmp.root, "tx.db"), File(tmp.root, "tx.db-wal"))
        assertEquals(true, files.any { it.exists() && it.readBytes().containsBytes(marker) }, "the name of the row is in the files before the purge")

        store.purgeUnreadable()

        files.filter { it.exists() }.forEach { assertFalse(it.readBytes().containsBytes(marker), "${it.name} still holds the deleted row") }
    }

    @Test
    fun theLogIsTruncatedAgainWhileAReaderKeepsItBusyAndGivesUpAfterThreeTries() = runBlocking {
        var runs = 0
        truncateLog { if (++runs < 3) 1 else 0 }
        assertEquals(3, runs, "a busy log is truncated again until it is free")

        runs = 0
        truncateLog { runs++; 1 }
        assertEquals(3, runs, "a log that stays busy is tried three times, no more")

        runs = 0
        truncateLog { runs++; 0 }
        assertEquals(1, runs, "a log that is free is truncated once")
    }

    /** The number of rows that the raw SQL [from] names, whatever key they are sealed under. */
    private fun rowsIn(from: String): Int = database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $from").use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    /** The database file and its log: what a copy of the database holds at this moment. */
    private fun databaseFiles(): List<File> = listOf(File(tmp.root, "tx.db"), File(tmp.root, "tx.db-wal")).filter { it.exists() }

    /** Truncates the log, so the writes so far are in the file, as they are after a checkpoint. */
    private fun checkpoint() {
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    /**
     * Issue #2938: a deleted row leaves none of its keyed transaction id in the database file or its log when the delete returns. The file is read while
     * the database is open, as a copy taken right after the delete would be.
     */
    @Test
    fun removeAccountsLeavesNoDeletedRowInTheDatabaseOrItsLog() = runBlocking {
        store.put(listOf(rows[0]))
        val txId = database.txs().rowsPage(10, 0).single().txId
        checkpoint()
        assertTrue(databaseFiles().any { it.readBytes().containsBytes(txId) }, "the fixture holds the row's id before the delete")

        store.removeAccounts(listOf(me))

        assertEquals(0, database.txs().rowsPage(10, 0).size)
        databaseFiles().forEach { assertFalse(it.readBytes().containsBytes(txId), "${it.name} holds a deleted row's id") }
    }

    /** Issue #2938, for the pending rows that the network no longer lists: see [removeAccountsLeavesNoDeletedRowInTheDatabaseOrItsLog]. */
    @Test
    fun dropPendingLeavesNoDeletedRowInTheDatabaseOrItsLog() = runBlocking {
        store.put(listOf(rows[6]))
        val txId = database.txs().rowsPage(10, 0).single().txId
        checkpoint()
        assertTrue(databaseFiles().any { it.readBytes().containsBytes(txId) }, "the fixture holds the row's id before the delete")

        store.dropPending(me, ETH, keep = emptySet())

        assertEquals(0, database.txs().rowsPage(10, 0).size)
        databaseFiles().forEach { assertFalse(it.readBytes().containsBytes(txId), "${it.name} holds a deleted row's id") }
    }


    /** Issue #2938: clearing a comment leaves none of its sealed text in the database file or its log when the clear returns. */
    @Test
    fun clearCommentLeavesNoClearedCommentInTheDatabaseOrItsLog() = runBlocking {
        store.put(listOf(rows[0]))
        store.setComment(rows[0].id, "Rent for March", 42L)
        val sealed = database.txs().comments().single().text
        checkpoint()
        assertTrue(databaseFiles().any { it.readBytes().containsBytes(sealed) }, "the fixture holds the comment before the clear")

        store.clearComment(rows[0].id)

        assertEquals(0, database.txs().comments().size)
        databaseFiles().forEach { assertFalse(it.readBytes().containsBytes(sealed), "${it.name} holds a cleared comment") }
    }

    /** Issue #2938: replacing a pending row leaves none of its old sealed payload in the database file or its log when the replacement returns. */
    @Test
    fun replacingAPendingRowLeavesNoOldPayloadInTheDatabaseOrItsLog() = runBlocking {
        store.put(listOf(rows[6]))
        val old = database.txs().rowsPage(10, 0).single().payload
        checkpoint()
        assertTrue(databaseFiles().any { it.readBytes().containsBytes(old) }, "the fixture holds the old payload before the replacement")

        store.put(listOf(tx(7, 7_000L, oneEth.divide(BigInteger.TEN), status = TxStatus.PENDING, confirmations = 2L)))

        val replaced = database.txs().rowsPage(10, 0)
        assertEquals(1, replaced.size)
        assertFalse(replaced.single().payload.contentEquals(old))
        databaseFiles().forEach { assertFalse(it.readBytes().containsBytes(old), "${it.name} holds an old payload") }
    }

}
