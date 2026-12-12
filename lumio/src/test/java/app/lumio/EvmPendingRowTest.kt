package app.lumio

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.explorer.ExplorerTx
import app.lumio.data.tx.Inclusion
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxKeys
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.TxStore
import app.lumio.data.tx.toLumioTxs
import app.lumio.data.tx.txIdOf
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.tokens.Token
import app.lumio.transactions.evmNetwork
import java.io.File
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.web3j.crypto.Keys

/**
 * An EVM send is pending in its account's history from the moment the network accepts it (the hash is returned) until a receipt is seen (#2945, owner
 * 2026-12-09). On Robolectric, with a real Room database file and keys derived from a vault session.
 */
@RunWith(RobolectricTestRunner::class)
class EvmPendingRowTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var database: LumioDatabase
    private lateinit var store: TxStore

    private val chain = EvmChain(chainId = 11_155_111L, name = "Sepolia", symbol = "ETH", decimals = 18, testnet = true, explorerUrl = null)
    private val network = evmNetwork(chain)
    private val from = Keys.toChecksumAddress("0x" + "ab".repeat(20))
    private val to = Keys.toChecksumAddress("0x" + "cd".repeat(20))
    private val hash = "0x" + "12".repeat(32)
    private val txId get() = txIdOf(network, hash)

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "tx.db"))
        store = TxStore(database.txs(), TxKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })))
    }

    @After
    fun close() {
        database.close()
    }

    private fun send(token: Token? = null, recipient: String = to): PreparedSend = PreparedSend(
        chain = chain,
        index = 0,
        from = from,
        to = recipient,
        valueWei = BigInteger.valueOf(4_850_000L),
        nonce = 41,
        gasLimit = BigInteger.valueOf(65_000L),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
        token = token,
        tokenBalance = token?.let { BigInteger.TEN.pow(12) },
    )

    private fun stored(): LumioTx? = runBlocking { store.tx(from, txId) }

    @Test
    fun anEvmSendIsPendingOnceTheNetworkAcceptsIt() = runBlocking {
        store.recordEvmPending(send(), hash, nowMs = 7_000L)

        val tx = assertNotNull(stored())
        assertEquals(TxStatus.PENDING, tx.status)
        assertEquals(network, tx.network)
        assertEquals(hash, tx.hash)
        assertEquals(TxDirection.OUT, tx.direction)
        assertEquals(to.lowercase(), tx.counterparty)
        assertEquals(TxAsset(contract = null, symbol = "ETH", name = "Sepolia", decimals = 18), tx.asset)
        assertEquals(BigInteger.valueOf(4_850_000L), tx.amount)
        assertEquals(0L, tx.confirmations)
        assertEquals(7_000L, tx.timestampMs)
    }

    @Test
    fun aTokenSendIsPendingWithItsTokenAndASendToItselfIsSelf() = runBlocking {
        val usdc = Token(chainId = chain.chainId, contract = "0x" + "Ee".repeat(20), symbol = "USDC", name = "USD Coin", decimals = 6)
        store.recordEvmPending(send(usdc, recipient = from), hash)

        val tx = assertNotNull(stored())
        assertEquals(TxStatus.PENDING, tx.status)
        assertEquals(TxAsset(contract = usdc.contract.lowercase(), symbol = "USDC", name = "USD Coin", decimals = 6), tx.asset)
        assertEquals(TxDirection.SELF, tx.direction)
        assertNull(tx.counterparty)
    }

    @Test
    fun aReceiptEndsPending() = runBlocking {
        store.recordEvmPending(send(), hash)

        store.recordEvmReceipt(send(), hash, EvmReceipt(success = true))
        assertEquals(TxStatus.CONFIRMED, stored()?.status)
    }

    @Test
    fun aRevertedReceiptEndsPendingAsFailed() = runBlocking {
        store.recordEvmPending(send(), hash)

        store.recordEvmReceipt(send(), hash, EvmReceipt(success = false))
        assertEquals(TxStatus.FAILED, stored()?.status)
    }

    @Test
    fun theExplorerRowOfTheMinedSendReplacesThePendingRow() = runBlocking {
        store.recordEvmPending(send(), hash)
        val mined = ExplorerTx.Normal(
            hash = hash, timestampSec = 9L, blockNumber = 100L, confirmations = 3L, from = from.lowercase(), to = to.lowercase(),
            valueWei = BigInteger.valueOf(4_850_000L), gasUsed = BigInteger.valueOf(21_000L), gasPrice = BigInteger.ONE, failed = false,
            input = "0x", createdContract = null,
        )
        val native = TxAsset(contract = null, symbol = "ETH", name = "Sepolia", decimals = 18)
        store.put(listOf(mined).toLumioTxs(from, network, native, 0L) { Inclusion(it.confirmations, failed = false) })

        val tx = assertNotNull(stored())
        assertEquals(TxStatus.CONFIRMED, tx.status)
        assertEquals(100L, tx.blockNumber)
        // A receipt read after the explorer's row landed leaves that row as it is.
        store.recordEvmReceipt(send(), hash, EvmReceipt(success = false))
        assertEquals(TxStatus.CONFIRMED, stored()?.status)
        assertEquals(100L, stored()?.blockNumber)
    }

    /**
     * #3108: the send's watch ends only the send's own row. A pending explorer row of the hash that names another amount (the history's check of the
     * endpoint's transaction left it pending) is not confirmed by the watch's receipt.
     */
    @Test
    fun aReceiptLeavesAPendingExplorerRowThatNamesAnotherAmount() = runBlocking {
        store.recordEvmPending(send(), hash)
        val listed = ExplorerTx.Normal(
            hash = hash, timestampSec = 9L, blockNumber = 100L, confirmations = 3L, from = from.lowercase(), to = to.lowercase(),
            valueWei = BigInteger.valueOf(9_999_999L), gasUsed = BigInteger.valueOf(21_000L), gasPrice = BigInteger.ONE, failed = false,
            input = "0x", createdContract = null,
        )
        store.put(listOf(listed).toLumioTxs(from, network, TxAsset(contract = null, symbol = "ETH", name = "Sepolia", decimals = 18), 0L) { null })
        assertEquals(TxStatus.PENDING, stored()?.status)

        store.recordEvmReceipt(send(), hash, EvmReceipt(success = true))
        assertEquals(TxStatus.PENDING, stored()?.status)
        assertEquals(BigInteger.valueOf(9_999_999L), stored()?.amount)
    }

    @Test
    fun aDroppedSendLosesItsPendingRow() = runBlocking {
        store.recordEvmPending(send(), hash)

        store.recordEvmDropped(send(), hash)
        assertNull(stored())
    }

    @Test
    fun aSendWronglyFoundDroppedComesBackWithTheExplorersRow() = runBlocking {
        // A lagging receipt read can make the watch find a mined send dropped: the explorer's row of it is stored again on the next refresh.
        store.recordEvmPending(send(), hash)
        store.recordEvmDropped(send(), hash)
        val mined = ExplorerTx.Normal(
            hash = hash, timestampSec = 9L, blockNumber = 100L, confirmations = 3L, from = from.lowercase(), to = to.lowercase(),
            valueWei = BigInteger.valueOf(4_850_000L), gasUsed = BigInteger.valueOf(21_000L), gasPrice = BigInteger.ONE, failed = false,
            input = "0x", createdContract = null,
        )
        store.put(listOf(mined).toLumioTxs(from, network, TxAsset(contract = null, symbol = "ETH", name = "Sepolia", decimals = 18), 0L) { Inclusion(it.confirmations, failed = false) })

        assertEquals(TxStatus.CONFIRMED, stored()?.status)
        assertEquals(100L, stored()?.blockNumber)
    }

    @Test
    fun aDroppedReportLeavesARowThatIsNoLongerPending() = runBlocking {
        store.recordEvmPending(send(), hash)
        store.recordEvmReceipt(send(), hash, EvmReceipt(success = true))

        store.recordEvmDropped(send(), hash)
        assertEquals(TxStatus.CONFIRMED, stored()?.status)
    }

    @Test
    fun noOpenVaultStoresNothing() = runBlocking {
        val none: TxStore? = null
        none.recordEvmPending(send(), hash)
        none.recordEvmReceipt(send(), hash, EvmReceipt(success = true))
        none.recordEvmDropped(send(), hash)
        assertNull(stored())
    }
    @Test
    fun aPendingWriteLeavesTheExplorersMinedRow() = runBlocking {
        // A retried broadcast of a send that was already mined answers with its hash, after a refresh stored the explorer's row of it.
        val mined = ExplorerTx.Normal(
            hash = hash, timestampSec = 9L, blockNumber = 100L, confirmations = 3L, from = from.lowercase(), to = to.lowercase(),
            valueWei = BigInteger.valueOf(4_850_000L), gasUsed = BigInteger.valueOf(21_000L), gasPrice = BigInteger.ONE, failed = false,
            input = "0x", createdContract = null,
        )
        store.put(listOf(mined).toLumioTxs(from, network, TxAsset(contract = null, symbol = "ETH", name = "Sepolia", decimals = 18), 0L) { Inclusion(it.confirmations, failed = false) })

        store.recordEvmPending(send(), hash)
        assertEquals(TxStatus.CONFIRMED, stored()?.status)
        assertEquals(100L, stored()?.blockNumber)
        assertEquals(BigInteger.valueOf(21_000L), stored()?.fee)
    }

    @Test
    fun aReceiptEndsPendingWithTheFeeItPaidAndItsBlock() = runBlocking {
        store.recordEvmPending(send(), hash)

        store.recordEvmReceipt(send(), hash, EvmReceipt(success = true, feeWei = BigInteger.valueOf(52_500_000_000_000L), blockNumber = 7_001L))
        val tx = assertNotNull(stored())
        assertEquals(TxStatus.CONFIRMED, tx.status)
        assertEquals(BigInteger.valueOf(52_500_000_000_000L), tx.fee)
        assertEquals(7_001L, tx.blockNumber)
    }

    @Test
    fun theSendRouteWritesEndsAndRemovesThePendingRow() {
        // The helpers above are what the send route and the history refresh call: these are the calls that make a real send pending and end it.
        val routes = File("src/main/java/app/lumio/SendRoutes.kt").readText()
        val app = File("src/main/java/app/lumio/LumioApp.kt").readText()

        assertTrue("vault?.txs.recordEvmPending(send, txid)" in routes, "the broadcast writes the pending row")
        assertTrue(Regex("""onReceipt = \{ hash, receipt -> .*\.recordEvmReceipt\(now\.send, hash, receipt\)""").containsMatchIn(routes), "the watch ends the row by its receipt")
        assertTrue(Regex("""onDropped = \{ hash -> .*\.recordEvmDropped\(now\.send, hash\)""").containsMatchIn(routes), "the watch removes a dropped row")
        assertTrue("pendingReads = evmPendingReads(vault, chains)" in app, "each history refresh settles the pending rows")
    }
}