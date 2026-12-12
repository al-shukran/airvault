package app.lumio

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.portfolio.PortfolioBoard
import app.lumio.ui.pair.REPAIR_TICK
import java.io.File
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A transaction page opened after a re-pair shows the names of the saved pairing (#2009). The page is read before the re-pair, as the row that opens it
 * does, then the owner re-pairs the wallet without that account, and opens the transaction again: the account is not named.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class TransactionAfterRepairTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: LumioApp get() = context.applicationContext as LumioApp
    private val rawVault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF) }
    private val database by lazy { LumioDatabase.open(context, File(tmp.root, "lumio.db")) }
    private val gate by lazy { testVaultGate(rawVault, attach = { LumioVault(it, database) }) }
    private val draft = PairDraft()
    private lateinit var nav: NavHostController

    @Test
    fun aRepairedWalletsTransactionDoesNotNameAnAccountTheRepairRemoved() {
        assertEquals(GateOutcome.Opened, runBlocking { createFirstVault(gate, PASSWORD.toCharArray()) })
        val session = checkNotNull(gate.openSession())
        PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Account 0"), PairFixtures.ethereumAccount(1, "Account 1"))), nowMs = 100L)
        val walletId = PairedWallets.list(session).single().id
        val attachment = checkNotNull(gate.sessionAttachment() as? LumioVault)
        val board = PortfolioBoard(app, attachment)
        attachment.portfolio = board
        val account = PairFixtures.address(PairFixtures.seed, 0)
        runBlocking {
            attachment.txs.put(listOf(transfer(account)))
            // The row that opens the page reads the transaction first.
            checkNotNull(board.readTransaction(walletId, account, TX_ID))
        }
        setGraph()

        openTransaction(walletId, account)
        assertTrue(compose.onAllNodesWithText("Account 0", substring = true).fetchSemanticsNodes().isNotEmpty(), "the page names the account before the re-pair")
        nav.popBackStack()
        compose.waitForIdle()

        // The owner re-pairs the same wallet without Account 0: the review saves it. Lensly numbers a chain's accounts from 0, so a pairing without
        // Account 0 leaves out the Ethereum App; one that gave account 1's key at account 0's place would be refused (#1901).
        compose.runOnUiThread {
            draft.pairing = PairFixtures.payloadOf(listOf(PairFixtures.solanaAccount(0, "Solana 0")))
            nav.navigate(LumioRoute.PAIR_REVIEW)
        }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Update").fetchSemanticsNodes().isNotEmpty() }
        // The re-pair adds a Solana account, so Update waits for the box (#3654).
        compose.onNodeWithText(REPAIR_TICK).performScrollTo().performClick()
        compose.onNodeWithText("Update").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { nav.currentBackStackEntry?.destination?.route == LumioRoute.FIRST_SYNC }

        openTransaction(walletId, account)
        // The re-pair dropped the page read before it, so the page reads the transaction again on Dispatchers.IO, which waitForIdle does not wait
        // for. Until that read lands the page is blank, so the check below would pass on an empty screen, and the test would end with the read still
        // running while TemporaryFolder deletes the vault under it (#3296). The Network row shows that the page has its transaction.
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Network").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(
            compose.onAllNodesWithText("Account 0", substring = true).fetchSemanticsNodes().isEmpty(),
            "the page after the re-pair still names Account 0, which the saved pairing no longer lists",
        )
    }

    private fun openTransaction(walletId: String, account: String) = compose.runOnUiThread {
        nav.navigate(LumioRoute.transaction(walletId, account, TX_ID))
    }

    private fun setGraph() {
        compose.setContent {
            ClearAirTheme {
                nav = rememberNavController()
                NavHost(navController = nav, startDestination = LumioRoute.WALLETS) {
                    composable(LumioRoute.WALLETS) { Text("Accounts root") }
                    composable(LumioRoute.PAIR_REVIEW) {
                        PairReviewRoute(navController = nav, gate = gate, draft = draft, onChanged = {}, onLock = {})
                    }
                    composable(
                        route = LumioRoute.FIRST_SYNC,
                        arguments = listOf(navArgument(LumioRoute.WALLET_ARG) { type = NavType.StringType }),
                    ) { Text("First sync") }
                    composable(
                        route = LumioRoute.TRANSACTION,
                        arguments = listOf(
                            navArgument(LumioRoute.WALLET_ARG) { type = NavType.StringType },
                            navArgument(LumioRoute.TX_ACCOUNT_ARG) { type = NavType.StringType },
                            navArgument(LumioRoute.TX_ID_ARG) { type = NavType.StringType },
                        ),
                    ) { entry ->
                        TransactionDetailRoute(
                            navController = nav,
                            gate = gate,
                            walletId = entry.arguments?.getString(LumioRoute.WALLET_ARG).orEmpty(),
                            account = entry.arguments?.getString(LumioRoute.TX_ACCOUNT_ARG).orEmpty(),
                            txId = entry.arguments?.getString(LumioRoute.TX_ID_ARG).orEmpty(),
                            onLock = {},
                        )
                    }
                }
            }
        }
    }

    private fun transfer(address: String) = LumioTx(
        id = TX_ID,
        network = NetworkId(Networks.evm(10143), testnet = true),
        account = address,
        hash = "0x01",
        timestampMs = 1_000L,
        asset = TxAsset(contract = null, symbol = "MON", name = "Monad", decimals = 18),
        amount = BigInteger.ONE,
        direction = TxDirection.IN,
        fee = null,
        counterparty = null,
        status = TxStatus.CONFIRMED,
        confirmations = 1L,
        inputData = null,
        memo = null,
    )

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val TX_ID = "EVM:10143:tx1"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
