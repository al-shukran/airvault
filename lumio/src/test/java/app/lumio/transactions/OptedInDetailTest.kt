package app.lumio.transactions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.lensly.app.testVaultGate
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.navigation.GateOutcome
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.createFirstVault
import app.lumio.data.FakeProvider
import app.lumio.data.FakeClock as SchedulerClock
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.AsaHolding
import app.lumio.data.provider.Http
import app.lumio.data.provider.Ops
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SpamReason
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import java.io.File
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #3711: the transaction page judges an Algorand asset that the account has opted in to as added, as the history does, so it lists no value or name
 * reason for it; when the opt-ins cannot be read, it lists them as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class OptedInDetailTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: LumioApp get() = context.applicationContext as LumioApp
    private val rawVault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF) }
    private val database by lazy { LumioDatabase.open(context, File(tmp.root, "lumio.db")) }
    private val gate by lazy { testVaultGate(rawVault, attach = { LumioVault(it, database) }) }
    private val me = AlgorandAccount.addressOf(ByteArray(32) { 1 })
    private val friend = AlgorandAccount.addressOf(ByteArray(32) { 2 })

    @Test
    fun anOptedInAssetsPageListsNoValueOrNameReason() = runBlocking {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, PASSWORD.toCharArray()))
        checkNotNull(gate.openSession())
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        vault.txs.put(listOf(received()))
        val provider = FakeProvider("algorand", networks = setOf(ALGORAND_MAINNET), ops = setOf(Ops.ALGO_TOKEN_BALANCES))
        val scheduler = Scheduler(listOf(provider), { emptyMap() }, Http(OkHttpClient()), SchedulerClock(0L), Random(7), this)

        provider.outcomes.add(listOf(AsaHolding(ASSET_ID, BigInteger.ZERO, frozen = false)))
        assertTrue(checkNotNull(txDetailOf(app, vault, me, ROW_ID, scheduler)).flags.isEmpty(), "the account has opted in")

        provider.outcomes.add(ProviderError.Fatal("down"))
        val unread = listOf(flagLabel(SpamReason.ZERO_VALUE), flagLabel(SpamReason.NAME)).sorted()
        assertEquals(unread, checkNotNull(txDetailOf(app, vault, me, ROW_ID, scheduler)).flags, "the opt-ins could not be read")
    }

    private fun received() = LumioTx(
        id = ROW_ID,
        network = ALGORAND_MAINNET,
        account = me,
        hash = "A".repeat(52),
        timestampMs = 1_000L,
        asset = TxAsset(contract = ASSET_ID.toString(), symbol = "CLAIM", name = "Visit claim", decimals = 0),
        amount = BigInteger.ZERO,
        direction = TxDirection.IN,
        fee = null,
        counterparty = friend,
        status = TxStatus.CONFIRMED,
        confirmations = 100L,
        inputData = null,
        memo = null,
    )

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val ROW_ID = "ALGO:mainnet:row-01"
        const val ASSET_ID = 777UL
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
