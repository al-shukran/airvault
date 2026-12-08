package app.lumio.data.tx

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.data.ETH
import app.lumio.data.containsBytes
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.send.solana.SolanaSendAccount
import app.lumio.send.solana.SolanaSendPlan
import app.lumio.send.solana.recordSolanaBroadcast
import java.io.File
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
 * The broadcast attempts of a send on Robolectric, with a real Room database file and keys derived from a vault session. Each chain's slot is stored and
 * read back in broadcast order, a Solana setup stores no attempt, and the payload is sealed.
 */
@RunWith(RobolectricTestRunner::class)
class TxAttemptStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()
    private val dbFile get() = File(tmp.root, "tx.db")
    private lateinit var database: LumioDatabase
    private lateinit var store: TxAttemptStore
    private val fee = BigInteger.valueOf(21_000L) * BigInteger.valueOf(20_000_000_000L)
    private val bitcoin = NetworkId(Networks.BTC_MAINNET, testnet = false)
    private val algorand = NetworkId(Networks.ALGO_MAINNET, testnet = false)

    @Before
    fun open() {
        database = LumioDatabase.open(context, dbFile)
        store = TxAttemptStore(database.attempts(), keys())
    }

    @After
    fun close() {
        database.close()
    }

    private fun keys(seed: Int = 1): TxKeys =
        TxKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + seed).toByte() }))

    private fun hashOf(n: Int): String = "0x" + n.toString(16).padStart(64, '0')

    private fun solanaPlan(send: String = SEND): SolanaSendPlan = SolanaSendPlan(
        network = SOLANA_MAINNET,
        account = SolanaSendAccount(index = 0, key = ByteArray(32) { 3 }, sourceFingerprint = null),
        recipient = ByteArray(32) { 4 },
        lamports = 1_000_000L,
        feeLamports = 5_000L,
        blockhash = ByteArray(32) { 9 },
        requestId = ByteArray(16) { 1 },
        message = ByteArray(0),
        sendId = send,
    )

    @Test
    fun countsByTxidGiveEachBroadcastTheAttemptsOfItsSend() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(7), 1_000L)
        store.record(SEND, ACCOUNT, ETH, hashOf(2), fee, AttemptSlot.Evm(7), 2_000L)
        store.record(OTHER, ACCOUNT, ETH, hashOf(3), fee, AttemptSlot.Evm(4), 3_000L)

        assertEquals(mapOf(hashOf(1) to 2, hashOf(2) to 2, hashOf(3) to 1), store.countsByTxid())
    }

    @Test
    fun attemptOfGivesTheAttemptOfATransactionWithTheAttemptsOfItsSendAndItsMaxFee() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(7), 1_000L, maxFeePerGas = BigInteger.valueOf(2_400_000_000L))
        store.record(SEND, ACCOUNT, ETH, hashOf(2), fee * BigInteger.valueOf(2), AttemptSlot.Evm(7), 2_000L, maxFeePerGas = BigInteger.valueOf(4_800_000_000L))
        store.record(OTHER, ACCOUNT, ETH, hashOf(3), fee, AttemptSlot.Evm(4), 3_000L)

        val second = assertNotNull(store.attemptOf(hashOf(2)))
        assertEquals(1, second.attempt.index)
        assertEquals(2, second.attempts)
        assertEquals(fee * BigInteger.valueOf(2), second.attempt.plannedFee)
        assertEquals(BigInteger.valueOf(4_800_000_000L), second.attempt.maxFeePerGas)
        assertEquals(1, assertNotNull(store.attemptOf(hashOf(3))).attempts)
        assertNull(store.attemptOf(hashOf(9)))
    }

    @Test
    fun evmBroadcastsOfOneSendAreTwoAttemptsInOrderWithTheirNonce() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(7), 1_000L)
        store.record(SEND, ACCOUNT, ETH, hashOf(2), fee * BigInteger.valueOf(2), AttemptSlot.Evm(7), 2_000L)

        val attempts = store.attempts(SEND)
        assertEquals(listOf(0, 1), attempts.map { it.index })
        assertEquals(listOf(hashOf(1), hashOf(2)), attempts.map { it.txid })
        assertEquals(listOf(AttemptSlot.Evm(7), AttemptSlot.Evm(7)), attempts.map { it.slot })
        assertEquals(listOf(1_000L, 2_000L), attempts.map { it.sentAtMs })
    }

    @Test
    fun bitcoinBroadcastsOfOneSendAreTwoAttemptsInOrderWithTheInputsTheySpend() = runBlocking {
        val inputs = listOf(hashOf(3) + ":0", hashOf(3) + ":2")
        store.record(SEND, ACCOUNT, bitcoin, hashOf(1), fee, AttemptSlot.Bitcoin(inputs), 1_000L)
        store.record(SEND, ACCOUNT, bitcoin, hashOf(2), fee, AttemptSlot.Bitcoin(inputs), 2_000L)

        val attempts = store.attempts(SEND)
        assertEquals(listOf(0, 1), attempts.map { it.index })
        assertEquals(listOf(AttemptSlot.Bitcoin(inputs), AttemptSlot.Bitcoin(inputs)), attempts.map { it.slot })
    }

    @Test
    fun solanaBroadcastsOfOneSendAreTwoAttemptsInOrderWithTheDurableNonceValue() = runBlocking {
        val plan = solanaPlan()
        store.recordSolanaBroadcast(plan, setup = false, txid = hashOf(1))
        store.recordSolanaBroadcast(plan, setup = false, txid = hashOf(2))

        val nonce = AttemptSlot.Solana(ByteArray(32) { 9 }.toHex())
        val attempts = store.attempts(SEND)
        assertEquals(listOf(0, 1), attempts.map { it.index })
        assertEquals(listOf(nonce, nonce), attempts.map { it.slot })
    }

    @Test
    fun aSolanaSetupBroadcastIsNotASendAttempt() = runBlocking {
        store.recordSolanaBroadcast(solanaPlan(), setup = true, txid = hashOf(1))

        assertEquals(0, store.countOf(SEND))
        assertEquals(emptyList<SendAttempt>(), store.attempts(SEND))
    }

    @Test
    fun aSolanaSendBroadcastIsAnAttempt() = runBlocking {
        store.recordSolanaBroadcast(solanaPlan(), setup = false, txid = hashOf(1))

        assertEquals(1, store.countOf(SEND))
    }

    @Test
    fun algorandBroadcastsOfOneSendAreTwoAttemptsInOrderWithTheLeaseAndRounds() = runBlocking {
        val lease = "ab".repeat(32)
        store.record(SEND, ACCOUNT, algorand, hashOf(1), fee, AttemptSlot.Algorand(lease, 40_000L, 41_000L), 1_000L)
        store.record(SEND, ACCOUNT, algorand, hashOf(2), fee, AttemptSlot.Algorand(null, 40_500L, 41_500L), 2_000L)

        val attempts = store.attempts(SEND)
        assertEquals(listOf(0, 1), attempts.map { it.index })
        assertEquals(
            listOf(AttemptSlot.Algorand(lease, 40_000L, 41_000L), AttemptSlot.Algorand(null, 40_500L, 41_500L)),
            attempts.map { it.slot },
        )
    }

    @Test
    fun theAttemptIsSealedAndReadsBackWhole() = runBlocking {
        val marker = "TXID-MARKER-2804"
        val plannedFee = BigInteger("1234567890123")
        store.record(SEND, ACCOUNT, ETH, marker, plannedFee, AttemptSlot.Evm(9), 555L)

        for (file in listOf(dbFile, File(tmp.root, "tx.db-wal")).filter { it.exists() }) {
            assertFalse(file.readBytes().containsBytes(marker.toByteArray()), file.name + " holds the transaction id in the clear")
        }
        val attempt = store.attempts(SEND).single()
        assertEquals(marker, attempt.txid)
        assertEquals(plannedFee, attempt.plannedFee)
        assertEquals(555L, attempt.sentAtMs)
        assertEquals(AttemptKind.SEND, attempt.kind)
        assertEquals(AttemptStatus.PENDING, attempt.status)
        assertEquals(TxStore.networkKey(ETH), attempt.chain)
        assertEquals(AttemptSlot.Evm(9), attempt.slot)
    }

    @Test
    fun countOfCountsEachSendOnItsOwn() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(1), 1L)
        store.record(SEND, ACCOUNT, ETH, hashOf(2), fee, AttemptSlot.Evm(1), 2L)
        store.record(OTHER, ACCOUNT, ETH, hashOf(3), fee, AttemptSlot.Evm(4), 3L)

        assertEquals(2, store.countOf(SEND))
        assertEquals(1, store.countOf(OTHER))
        assertEquals(0, store.countOf("never-sent"))
    }

    @Test
    fun purgeRemovesOnlyTheAttemptsOfAnotherVault() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(1), 1L)

        store.purgeUnreadable()
        assertEquals(1, database.attempts().all().size)

        TxAttemptStore(database.attempts(), keys(seed = 2)).purgeUnreadable()
        assertEquals(0, database.attempts().all().size)
    }

    private companion object {
        const val SEND = "5b2e8f10-7c3a-4d9e-9a61-2f0c4e8b7d13"
        const val OTHER = "0a0b0c0d-0000-4000-8000-00000000beef"
        const val ACCOUNT = "0x00000000000000000000000000000000000000aa"
    }
}
