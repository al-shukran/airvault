package app.lumio.send.solana

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.ProviderError
import app.lumio.data.tx.AttemptKind
import java.io.IOException
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/**
 * A Solana send that the network accepted reads as sent, whatever storing its attempt does: the record helper runs inside the broadcast step, so a
 * throw there would show Failed with Retry for a transaction that went out, and a second send would pay twice (#2834).
 */
@RunWith(RobolectricTestRunner::class)
class SolanaBroadcastRecordTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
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

    private fun plan(decimals: Int) = SolanaSendPlan(
        network = SOLANA_MAINNET,
        account = SolanaSendAccount(index = 0, key = ByteArray(32) { 3 }, sourceFingerprint = null),
        recipient = ByteArray(32) { 4 },
        lamports = 0L,
        feeLamports = 5_000L,
        blockhash = ByteArray(32) { 9 },
        requestId = ByteArray(16) { 1 },
        message = ByteArray(0),
        token = SplSendToken(mint, decimals, 1uL),
    )

    /** The submit page's state after a broadcast that returns a signature and then records the attempt, as SolanaSendRoute does. */
    private fun outcome(decimals: Int): SubmitState<String> = runBlocking {
        val plan = plan(decimals)
        val shown = SolanaSendAsset(token = null, symbol = "X", decimals = decimals)
        val machine = SubmitMachine<Unit, String>(
            signed = Unit,
            broadcast = { _ -> "sig".also { txid -> store.recordSolanaBroadcast(plan, setup = false, txid = txid, shown = shown) } },
            describe = { e, unknown -> solanaFailure(e, setup = false, unknown = unknown) },
        )
        machine.submit()
        machine.state.value
    }

    /**
     * #3422: a send whose broadcast had an unknown outcome may be on the network, so it is stored with its bytes, as an EVM send is, and a retry of the
     * same bytes keeps that one attempt. A refusal stores nothing.
     */
    @Test
    fun aSendWithAnUnknownOutcomeIsStoredOnceWithItsBytes() = runBlocking {
        val sent = SolanaSignedSend(plan(6), raw = ByteArray(80) { 5 }, signature = "S".repeat(87))
        val shown = assetOf(6)
        assertFailsWith<ProviderError.Transient> {
            store.recordingSolanaBroadcast(sent, setup = false, shown = shown) { throw ProviderError.Transient(IOException("timeout")) }
        }
        val unknown = store.attempts(sent.plan.sendId)
        assertEquals(listOf(AttemptKind.SEND), unknown.map { it.kind })
        assertEquals(sent.signature, unknown.single().txid)
        assertEquals(sent.raw.toHex(), unknown.single().raw)

        assertEquals(sent.signature, store.recordingSolanaBroadcast(sent, setup = false, shown = shown) { sent.signature })
        assertEquals(1, store.attempts(sent.plan.sendId).size)
    }

    @Test
    fun aRefusedSendIsNotStored() = runBlocking {
        val sent = SolanaSignedSend(plan(6), raw = ByteArray(80) { 5 }, signature = "S".repeat(87))
        assertFailsWith<ProviderError.JsonRpcError> {
            store.recordingSolanaBroadcast(sent, setup = false, shown = assetOf(6)) { throw ProviderError.JsonRpcError("refused") }
        }
        assertEquals(emptyList(), store.attempts(sent.plan.sendId))
    }

    private fun assetOf(decimals: Int) = SolanaSendAsset(token = null, symbol = "X", decimals = decimals)

    @Test
    fun aSentTokenReadsAsSentAt77DecimalPlaces() {
        assertIs<SubmitState.Sent<*>>(outcome(77))
    }

    @Test
    fun aSentTokenReadsAsSentEvenWhenItsAttemptCannotBeBuilt() {
        for (decimals in listOf(78, 255)) {
            val state = outcome(decimals)
            assertIs<SubmitState.Sent<*>>(state, "$decimals decimals: " + ((state as? SubmitState.Failed)?.message ?: state.toString()))
        }
    }
}
