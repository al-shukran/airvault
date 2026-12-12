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
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SpamReason
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import java.io.File
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #3711: the transaction page reads the opt-in of an Algorand asset from the stored verdict of the history, which judged it with the account's opt-ins. A
 * row the history did not flag lists no value or name reason, and a row it flagged, as when the opt-ins could not be read, lists them. The page reads no
 * network, so it opens at once and cannot disagree with the history (#3714 review).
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
    fun aRowTheHistoryDidNotFlagListsNoValueOrNameReason() = runBlocking {
        val vault = open()
        vault.txs.put(listOf(received().copy(spam = false)))
        assertEquals(emptyList(), checkNotNull(txDetailOf(app, vault, me, ROW_ID)).flags, "the history judged the asset as added")
    }

    @Test
    fun aRowTheHistoryFlaggedListsItsValueAndNameReasons() = runBlocking {
        val vault = open()
        vault.txs.put(listOf(received().copy(spam = true)))
        val reasons = listOf(flagLabel(SpamReason.ZERO_VALUE), flagLabel(SpamReason.NAME)).sorted()
        assertEquals(reasons, checkNotNull(txDetailOf(app, vault, me, ROW_ID)).flags, "the history judged the asset as not added")
    }

    private suspend fun open(): LumioVault {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, PASSWORD.toCharArray()))
        checkNotNull(gate.openSession())
        return checkNotNull(gate.sessionAttachment() as? LumioVault)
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
