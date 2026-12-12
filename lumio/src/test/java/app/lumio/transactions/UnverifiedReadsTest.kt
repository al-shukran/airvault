package app.lumio.transactions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.lensly.app.testVaultGate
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
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.portfolio.PortfolioReads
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
 * #3659: the reads that draw a transaction mark a token that the registry does not list as unverified, and a listed one not: the activity, an
 * account's page and the transaction page, each read from a real vault and store.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class UnverifiedReadsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: LumioApp get() = context.applicationContext as LumioApp
    private val rawVault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF) }
    private val database by lazy { LumioDatabase.open(context, File(tmp.root, "lumio.db")) }
    private val gate by lazy { testVaultGate(rawVault, attach = { LumioVault(it, database) }) }
    private val ethereum = NetworkId(Networks.evm(1), testnet = false)

    @Test
    fun anUnlistedTokenIsMarkedUnverifiedOnEveryReadAndAListedOneIsNot() = runBlocking {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, PASSWORD.toCharArray()))
        val session = checkNotNull(gate.openSession())
        PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Account 0"))), nowMs = 100L)
        val account = PairedWallets.list(session).single().evmAddresses.first()
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        vault.txs.put(listOf(transfer(account, LISTED_ID, USDC, "USDC"), transfer(account, UNLISTED_ID, UNLISTED, "FAKE")))
        val expected = mapOf(LISTED_ID to false, UNLISTED_ID to true)

        val activity = PortfolioReads.activity(app, vault, NetworkMode.MAINNET, null, ActivityFilter(), includeSpam = true, live = false)
        assertEquals(expected, activity.items.associate { it.tx.id to it.unverified }, "the activity")
        val page = accountPage(app, vault, setOf(account), setOf(ethereum), limit = 10)
        assertEquals(expected, page.items.associate { it.tx.id to it.unverified }, "the account's page")
        assertEquals(expected, expected.keys.associateWith { checkNotNull(txDetailOf(app, vault, account, it)).unverified }, "the transaction page")
    }

    private fun transfer(account: String, id: String, contract: String, symbol: String) = LumioTx(
        id = id,
        network = ethereum,
        account = account,
        hash = "0x" + id.takeLast(2).repeat(32),
        timestampMs = 1_000L,
        asset = TxAsset(contract = contract, symbol = symbol, name = symbol, decimals = 6),
        amount = BigInteger.valueOf(1_500_000L),
        direction = TxDirection.IN,
        fee = null,
        counterparty = "0x" + "12".repeat(20),
        status = TxStatus.CONFIRMED,
        confirmations = 100L,
        inputData = null,
        memo = null,
    )

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val LISTED_ID = "EVM:1:tx-01"
        const val UNLISTED_ID = "EVM:1:tx-02"

        /** USDC on Ethereum, which the registry lists. */
        const val USDC = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
        const val UNLISTED = "0x00000000000000000000000000000000000dead1"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
