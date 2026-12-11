package app.lumio

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.btc.BtcReadException
import app.lumio.btc.BtcReadStep
import app.lumio.btc.BtcSend
import app.lumio.btc.BtcSpendable
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.ProviderError
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.pair.PairFixtures
import fr.acinq.bitcoin.Transaction
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
 * A Bitcoin send whose broadcast had an unknown outcome may be on the network, so it is stored with its bytes, as an EVM send is (#3422): a later cancel
 * or replacement then pays more than it, and Pending Send can send it again. A retry of the same bytes keeps that one attempt; a refusal stores nothing.
 */
@RunWith(RobolectricTestRunner::class)
class BtcBroadcastRecordTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val account = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val recipient = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, accountIndex = 2).receiveAddress(5)
    private val coin = BtcCoin(BtcFixtures.funding(account, 0, 0, 40_000_000, 1), 0, 0, 0)
    private val send = BtcSend.plan(account.watchOnly(), BtcSpendable(listOf(coin), nextChangeIndex = 0), recipient, 30_000_000, 3.0)
    private lateinit var database: LumioDatabase
    private lateinit var store: TxAttemptStore

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "tx.db"))
        store = TxAttemptStore(database.attempts(), TxKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { 1 })))
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun aSendWithAnUnknownOutcomeIsStoredOnceWithItsBytes() = runBlocking {
        val txid = send.tx.txid.toString()
        assertFailsWith<BtcReadException> {
            store.recordingBtcBroadcast(send, send.tx) { throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.Transient(IOException("timeout"))) }
        }
        val unknown = store.attempts(send.sendId)
        assertEquals(listOf(AttemptKind.SEND), unknown.map { it.kind })
        assertEquals(txid, unknown.single().txid)
        assertEquals(Transaction.write(send.tx).toHex(), unknown.single().raw)

        assertEquals(txid, store.recordingBtcBroadcast(send, send.tx) { txid })
        assertEquals(1, store.attempts(send.sendId).size)
    }

    @Test
    fun aRefusedSendIsNotStored() = runBlocking {
        assertFailsWith<BtcReadException> {
            store.recordingBtcBroadcast(send, send.tx) { throw BtcReadException(BtcReadStep.BROADCAST, ProviderError.BroadcastRefused()) }
        }
        assertEquals(0, store.attempts(send.sendId).size)
    }
}
