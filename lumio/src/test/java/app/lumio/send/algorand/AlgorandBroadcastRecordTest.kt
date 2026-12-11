package app.lumio.send.algorand

import app.airvault.chains.algorand.AlgoAddress
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import java.io.File
import java.io.IOException
import java.math.BigInteger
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
 * #3422: an Algorand send whose broadcast had an unknown outcome may be on the network, so it is stored with its signed bytes, under the ID of those
 * bytes, as an EVM send is, and Try Again of the same bytes keeps that one attempt. A refusal stores nothing, and neither does a broadcast that never
 * left, such as one whose round read failed before the send.
 */
@RunWith(RobolectricTestRunner::class)
class AlgorandBroadcastRecordTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var database: LumioDatabase
    private lateinit var store: TxAttemptStore

    private val signer = ByteArray(32) { 7 }
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = ByteArray(32) { 1 },
        lastRound = 50_000_000L,
        feePerByte = 0L,
        minFee = 1_000L,
    )
    private val plan = AlgorandSend.plan(
        ALGORAND_TESTNET, AlgorandFunds(BigInteger.valueOf(100_000_000L), params), 1L, 0, signer, ByteArray(32) { 0x42 }, BigInteger.valueOf(5_000_000L),
    )

    // The bytes are stored as they are; the signature need not verify for the record.
    private val sent = AlgorandSignedSend(plan, ByteArray(64) { 9 })
    private val txid = AlgoSignedTxn.txid(plan.txnBytes)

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
        assertFailsWith<ProviderError.Transient> {
            store.recordingAlgorandBroadcast(sent, AlgorandAssets.native) { throw ProviderError.Transient(IOException("timeout")) }
        }
        val unknown = store.attempts(plan.sendId)
        assertEquals(listOf(AttemptKind.SEND), unknown.map { it.kind })
        assertEquals(txid, unknown.single().txid)
        assertEquals(AlgoSignedTxn.assemble(plan.txnBytes, sent.signature).toHex(), unknown.single().raw)
        assertEquals(AlgoAddress.encode(signer), unknown.single().account)

        assertEquals(txid, store.recordingAlgorandBroadcast(sent, AlgorandAssets.native) { txid })
        assertEquals(1, store.attempts(plan.sendId).size)
    }

    @Test
    fun aSentSendIsStoredWithItsBytes() = runBlocking {
        store.recordingAlgorandBroadcast(sent, AlgorandAssets.native, AttemptKind.SEND) { txid }
        val stored = store.attempts(plan.sendId).single()
        assertEquals(txid, stored.txid)
        assertEquals(AlgoSignedTxn.assemble(plan.txnBytes, sent.signature).toHex(), stored.raw)
    }

    @Test
    fun aRefusedSendIsNotStored() = runBlocking {
        assertFailsWith<ProviderError.Fatal> {
            store.recordingAlgorandBroadcast(sent, AlgorandAssets.native) { throw ProviderError.Fatal("overspend") }
        }
        assertEquals(emptyList(), store.attempts(plan.sendId))
    }

    @Test
    fun aSendThatNeverLeftIsNotStored() = runBlocking {
        assertFailsWith<ProviderError.Transient> {
            store.recordingAlgorandBroadcast(sent, AlgorandAssets.native) { throw ProviderError.Transient(NotSent("The round was not read.")) }
        }
        assertFailsWith<AlgorandSendExpired> {
            store.recordingAlgorandBroadcast(sent, AlgorandAssets.native) { throw AlgorandSendExpired() }
        }
        assertEquals(emptyList(), store.attempts(plan.sendId))
    }
}
