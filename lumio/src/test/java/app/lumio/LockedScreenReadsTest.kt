package app.lumio

import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.airvault.core.model.AccountId
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnly
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.market.MarketApps
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChip
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.ui.kit.LumioTab
import app.lumio.wallets.AccountReads
import app.lumio.wallets.WalletAccount
import app.lumio.wallets.WalletsLoader
import java.io.File
import java.math.BigInteger
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A screen read that the app's lock overtakes reaches a closed session. It ends quietly: nothing fails. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h1400dp-xhdpi")
class LockedScreenReadsTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun lock() {
        app.vaultGate.lock()
    }

    @Test
    fun providerPage() {
        openVault()
        showOverClosedSession { ProviderRoute(it, app.vaultGate, "coingecko", onLock = {}) }
    }

    @Test
    fun dataProvidersPage() {
        openVault()
        showOverClosedSession { DataProvidersRoute(it, app.vaultGate, onLock = {}) }
    }

    @Test
    fun ethereumAccountActivity() = accountActivity(Networks.EIP155)

    @Test
    fun bitcoinAccountActivity() = accountActivity(Networks.BIP122)

    @Test
    fun tabRoot() {
        openVault()
        showOverClosedSession { TabRoute(LumioTab.HOME, it, app.vaultGate, NetworkSelection(), listVersion = 0, onLock = {}) {} }
    }

    @Test
    fun activityPage() {
        openVault()
        showOverClosedSession { ActivityRoute(it, app.vaultGate, NetworkSelection(), listVersion = 0, coin = null, onLock = {}) }
    }

    @Test
    fun transactionPage() {
        val wallet = openVault()
        // A stored row, so the read gets as far as the wallets it names the row's parties from.
        runBlocking { checkNotNull(app.lumioVault()).txs.put(listOf(row(wallet.ethereum))) }
        showOverClosedSession { TransactionDetailRoute(it, app.vaultGate, wallet.id, wallet.ethereum, TX_ID, onLock = {}) }
    }

    /**
     * A row of the activity opens its transaction through openTransaction, which reads the transaction before it pushes the page. The lock lands
     * while that read is about to run: the read reaches a closed session, and the screen stays on the activity.
     */
    @Test
    fun activityRowOpenedAsTheLockLands() {
        val wallet = openVault()
        runBlocking { checkNotNull(app.lumioVault()).txs.put(listOf(row(wallet.ethereum))) }
        compose.setContent {
            ClearAirTheme {
                val nav = rememberNavController()
                navigator = nav
                NavHost(navController = nav, startDestination = START) {
                    composable(START) { ActivityRoute(nav, app.vaultGate, NetworkSelection(), listVersion = 0, coin = null, onLock = {}) }
                    composable(
                        route = LumioRoute.TRANSACTION,
                        arguments = listOf(
                            navArgument(LumioRoute.WALLET_ARG) { type = NavType.StringType },
                            navArgument(LumioRoute.TX_ACCOUNT_ARG) { type = NavType.StringType },
                            navArgument(LumioRoute.TX_ID_ARG) { type = NavType.StringType },
                        ),
                    ) { Text("Transaction page") }
                }
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Sent", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // The lock cancels the vault's work and closes the session before the owner's tap reaches the read.
        checkNotNull(app.lumioVault()).scans.cancel()
        checkNotNull(app.vaultGate.openSession()).close()
        compose.onAllNodesWithText("Sent", substring = true).onFirst().performClick()
        try {
            compose.waitUntil(timeoutMillis = 2_000) { false }
        } catch (expected: ComposeTimeoutException) {
            // The read had its time: the page is not pushed for a vault that is closed.
        }
        assertEquals(START, checkNotNull(navigator).currentBackStackEntry?.destination?.route)
    }

    @Test
    fun btcSendPage() {
        val wallet = openVault()
        showOverClosedSession {
            BtcSendRoute(it, app.vaultGate, wallet.id, AccountId.of(Networks.BTC_MAINNET, wallet.bitcoin), NetworkMode.MAINNET, onLock = {})
        }
    }

    @Test
    fun portfolioTab() {
        openVault()
        showOverClosedSession { PortfolioTab(it, app.vaultGate, NetworkSelection(), listVersion = 0, onLock = {}) }
    }

    @Test
    fun testNetworksPage() {
        openVault()
        showOverClosedSession { TestNetworksRoute(it, app.vaultGate, onLock = {}) }
    }

    /** An open session fills the list: the read runs, so removing it fails this test. */
    @Test
    fun testNetworksPageListsTheNetworksOfAnOpenSession() {
        openVault()
        compose.setContent { ClearAirTheme { TestNetworksRoute(rememberNavController(), app.vaultGate, onLock = {}) } }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Monad", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    /** A switch tapped as the vault locks ends quietly: the write finds a closed session. */
    @Test
    fun testNetworksSwitchTappedOverAClosedSession() {
        openVault()
        compose.setContent { ClearAirTheme { TestNetworksRoute(rememberNavController(), app.vaultGate, onLock = {}) } }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Monad", substring = true).fetchSemanticsNodes().isNotEmpty() }
        checkNotNull(app.lumioVault()).scans.cancel()
        checkNotNull(app.vaultGate.openSession()).close()
        compose.onAllNodesWithText("Monad", substring = true).onFirst().performClick()
        try {
            compose.waitUntil(timeoutMillis = 2_000) { false }
        } catch (expected: ComposeTimeoutException) {
            // The write had its time and nothing failed.
        }
    }

    /** The Security page reads the finish-setup record off the main thread, so a lock during the read ends it quietly. */
    @Test
    fun securityPage() {
        openVault()
        showOverClosedSession { SecuritySettingsRoute(it, app.vaultGate, LockSettingsState(app.lockSettings), onLock = {}) }
    }

    /** The Network page of a locked vault goes to the gate, as the other pushed pages do. Closing the session alone leaves the gate open. */
    @Test
    fun networkPageGoesToTheGateWhenTheVaultIsLocked() {
        openVault()
        app.vaultGate.lock()
        var nav: NavHostController? = null
        compose.setContent {
            ClearAirTheme {
                val controller = rememberNavController()
                nav = controller
                NavHost(navController = controller, startDestination = START) {
                    composable(START) { NetworkRoute(controller, app.vaultGate, NetworkSelection(), listVersion = 0, onLock = {}) }
                    composable(GateRoutes.GATE) {}
                }
            }
        }
        compose.waitUntil(timeoutMillis = 2_000) { nav?.currentBackStackEntry?.destination?.route == GateRoutes.GATE }
    }

    /** The marketplace pages and the search sheet of a locked vault go to the gate, as the Network page does. */
    @Test
    fun categoryPageGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        CategoryRoute(it, app.vaultGate, NetworkSelection(), listVersion = 0, category = MarketCategory.values().first(), chip = MarketChip.values().first(), onLock = {})
    }

    @Test
    fun positionPageGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        PositionRoute(it, app.vaultGate, NetworkSelection(), listVersion = 0, name = MarketApps.listed(BuildConfig.DEBUG).first().name, onLock = {})
    }

    @Test
    fun marketExplorePageGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        ExploreRoute(navController = it, gate = app.vaultGate, selection = NetworkSelection(), listVersion = 0, onLock = {}, market = true)
    }

    @Test
    fun searchSheetGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        SearchRoute(navController = it, gate = app.vaultGate, selection = NetworkSelection(), listVersion = 0, onClose = {})
    }

    @Test
    fun watchlistAddPageGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        WatchlistAddRoute(navController = it, gate = app.vaultGate, selection = NetworkSelection(), listVersion = 0, onLock = {})
    }

    @Test
    fun morePageGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        MoreRoute(it, app.vaultGate, MarketChip.values().first(), onLock = {})
    }

    @Test
    fun unlistedPositionPageGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        PositionRoute(it, app.vaultGate, NetworkSelection(), listVersion = 0, name = "not-a-listed-app", onLock = {})
    }

    @Test
    fun securityPageGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        SecuritySettingsRoute(it, app.vaultGate, LockSettingsState(app.lockSettings), onLock = {})
    }

    @Test
    fun pairReviewGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        PairReviewRoute(it, app.vaultGate, PairDraft(), onChanged = {}, onLock = {})
    }

    @Test
    fun firstSyncGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        FirstSyncRoute(it, app.vaultGate, walletId = "w", mode = NetworkMode.MAINNET, onLock = {})
    }

    @Test
    fun browserGoesToTheGateWhenTheVaultIsLocked() = goesToGateWhenLocked {
        BrowserRoute("https://example.com", NetworkSelection(), onClose = {}, onLock = {}, onLocked = { it.openHidden(GateRoutes.GATE) })
    }

    /** A locked vault draws no page content, not even for the frame before the gate opens. */
    @Test
    fun categoryPageDrawsNothingWhenTheVaultIsLocked() {
        val category = MarketCategory.values().first()
        drawsNothingWhenLocked(category.label) {
            CategoryRoute(it, app.vaultGate, NetworkSelection(), 0, category, MarketChip.values().first(), onLock = {})
        }
    }

    @Test
    fun positionPageDrawsNothingWhenTheVaultIsLocked() {
        val listed = MarketApps.listed(BuildConfig.DEBUG).first()
        drawsNothingWhenLocked(listed.name) { PositionRoute(it, app.vaultGate, NetworkSelection(), 0, listed.name, onLock = {}) }
    }

    private fun drawsNothingWhenLocked(title: String, screen: @Composable (NavHostController) -> Unit) {
        openVault()
        app.vaultGate.lock()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ClearAirTheme {
                val controller = rememberNavController()
                NavHost(navController = controller, startDestination = START) {
                    composable(START) { screen(controller) }
                    composable(GateRoutes.GATE) {}
                }
            }
        }
        assertEquals("$title drew while locked", 0, compose.onAllNodesWithText(title).fetchSemanticsNodes().size)
    }

    /** Composes [screen] as the start page of a vault that is locked, and waits for the gate. */
    private fun goesToGateWhenLocked(screen: @Composable (NavHostController) -> Unit) {
        openVault()
        app.vaultGate.lock()
        var nav: NavHostController? = null
        compose.setContent {
            ClearAirTheme {
                val controller = rememberNavController()
                nav = controller
                NavHost(navController = controller, startDestination = START) {
                    composable(START) { screen(controller) }
                    composable(GateRoutes.GATE) {}
                }
            }
        }
        compose.waitUntil(timeoutMillis = 2_000) { nav?.currentBackStackEntry?.destination?.route == GateRoutes.GATE }
    }

    private fun row(account: String) = LumioTx(
        id = TX_ID, network = NetworkId(Networks.evm(1), testnet = false), account = account, hash = TX_ID, timestampMs = 0L,
        asset = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18), amount = BigInteger.ONE, direction = TxDirection.OUT,
        fee = null, counterparty = null, status = TxStatus.CONFIRMED, confirmations = 1L, inputData = null, memo = null,
    )

    private fun accountActivity(namespace: String) {
        val wallet = openVault()
        val session = checkNotNull(app.vaultGate.openSession())
        val account = runBlocking { WalletsLoader.read(app, session, NetworkMode.MAINNET) }.accountsOf(wallet.id)
            .first { it.namespace == namespace }
        val reads = AccountReads(namespace)
        showOverClosedSession { rememberAccountActivity(app, session, NetworkMode.MAINNET, account, reads) }
    }

    /**
     * Composes [screen] over a session that has closed under it, as the reads of a screen find it when the app locks while they are in flight. Every read
     * then reaches a closed session, whatever thread gets there first.
     */
    private fun showOverClosedSession(screen: @Composable (NavHostController) -> Unit) {
        // A lock cancels the vault's own work and then closes the session. The reads of the screen are not part of that work.
        checkNotNull(app.lumioVault()).scans.cancel()
        checkNotNull(app.vaultGate.openSession()).close()
        compose.setContent {
            ClearAirTheme {
                val nav = rememberNavController()
                NavHost(navController = nav, startDestination = START) {
                    composable(START) { screen(nav) }
                    composable(GateRoutes.GATE) {}
                }
            }
        }

        try {
            compose.waitUntil(timeoutMillis = 2_000) { false }
        } catch (expected: ComposeTimeoutException) {
            // The reads had their time and nothing failed.
        }
    }

    private var navigator: NavHostController? = null

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    private class Paired(val id: String, val ethereum: String, val bitcoin: String)

    /** Opens a vault with a wallet that has one Ethereum account and one Bitcoin account. */
    private fun openVault(): Paired = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val opened = vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked
        val bitcoin = BtcWatchOnly.accounts(PairFixtures.seed, BtcNetwork.MAINNET).first()
        val accounts = listOf(PairFixtures.ethereumAccount(0, "Main"), PairFixtures.bitcoinAccount(bitcoin, "Bitcoin"))
        PairedWallets.save(opened.session, PairFixtures.payloadOf(accounts), nowMs = 100L)
        val wallet = PairedWallets.list(opened.session).single()
        assertTrue(app.vaultGate.adopt(opened.session, app.vaultGate.unlockEpoch()))
        Paired(wallet.id, wallet.evmAddresses.first(), bitcoin.receiveAddress(0))
    }

    private companion object {
        const val START = "start"
        val TX_ID = "0x" + "a".repeat(64)
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
