package app.lumio.market.positions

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
import app.lumio.evm.BalanceCache
import app.lumio.evm.CachedBalance
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.market.positions.tokens.TokenPositions
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.portfolio.ChainFamily
import app.lumio.portfolio.PortfolioReads
import app.lumio.portfolio.PortfolioView
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Positions do not count in any Portfolio total: reading them leaves the Portfolio's holdings and total as they were. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class PositionPortfolioTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: LumioApp get() = context.applicationContext as LumioApp

    @Test
    fun aPositionReadLeavesThePortfolioAsItWas() = runBlocking {
        val rawVault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val database = LumioDatabase.open(context, File(tmp.root, "lumio.db"))
        val gate = testVaultGate(rawVault, attach = { LumioVault(it, database) })
        assertEquals(GateOutcome.Opened, createFirstVault(gate, "q7Vn!2Lx#Rb9Tm4Wc8Zp".toCharArray()))
        val session = checkNotNull(gate.openSession())
        PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Account 0"))), nowMs = 100L)
        val account = PairFixtures.address(PairFixtures.seed, 0)
        BalanceCache.write(session, listOf(CachedBalance(PairedWallets.list(session).single().id, 1L, account, "5", 1_000L)))
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        suspend fun portfolio() = PortfolioReads.holdings(app, vault, NetworkMode.MAINNET, walletId = null, live = false)
        val before = portfolio()
        assertEquals(listOf("ETH"), before.filter { it.amount.signum() > 0 }.map { it.coin })

        val board = PositionBoard(TokenPositions.readers(lidoReplies(), { EvmSettings(enabled = setOf(1L)) }, { emptyList() }, { emptyMap() }))
        board.read(mapOf(ChainFamily.EVM to listOf(PositionAccount("Account 0", account))))
        assertEquals(true, board.positions.value.of("Lido") is PositionState.Has)

        val after = portfolio()
        assertEquals(before, after)
        assertEquals(PortfolioView.total(before), PortfolioView.total(after))
    }

    /** The reply recorded for a wallet with stETH and wstETH, given for Lido's contracts and any account. */
    private fun lidoReplies(): ContractReads {
        val recorded = Json.parseToJsonElement(checkNotNull(javaClass.classLoader?.getResource("positions/lido.json")).readText()).jsonObject
        val result = recorded.getValue("result").jsonPrimitive.content
        return object : ContractReads {
            override suspend fun call(chain: EvmChain, to: String, data: String): String = result
        }
    }
}
