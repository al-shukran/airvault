package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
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
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.theme.CoverTheme
import app.lumio.data.net.Networks
import app.lumio.network.NetworkMode
import app.lumio.network.NetworkModeStore
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.ui.kit.TESTNET_HATCH_TAG
import java.io.File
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

/**
 * The side the owner stored is the side every Lumio screen shows and acts on, also after the activity is made anew (a turn of the phone): the side in
 * memory starts as mainnet then, and a screen must not read it before the stored side is in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h1400dp-xhdpi")
class SideAfterRecreateTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var nav: NavHostController

    @After
    fun lock() {
        app.vaultGate.lock()
    }

    /** A screen that is composed with the open vault never sees the default side while the vault stores testnet: it waits for the read. */
    @Test
    fun aScreenWaitsForTheStoredSide() {
        val session = openVault(NetworkMode.TESTNET).first
        val selection = NetworkSelection(session = { session })
        val seen = mutableListOf<NetworkMode>()
        compose.setContent {
            CoverTheme {
                LumioBackdrop(selection) {
                    seen += selection.mode
                    Text("Screen body")
                }
            }
        }

        compose.waitUntil(timeoutMillis = 5_000) { seen.isNotEmpty() }
        assertEquals(setOf(NetworkMode.TESTNET), seen.toSet())
        compose.onNodeWithTag(TESTNET_HATCH_TAG).assertExists()
    }

    /** A vault that stores mainnet keeps showing mainnet. */
    @Test
    fun aMainnetVaultShowsNoBand() {
        val session = openVault(NetworkMode.MAINNET).first
        val selection = NetworkSelection(session = { session })
        compose.setContent { CoverTheme { LumioBackdrop(selection) { Text("Screen body") } } }

        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("Screen body").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(TESTNET_HATCH_TAG).assertDoesNotExist()
    }

    /** The side in memory can still be testnet from an earlier session: a session that stores mainnet shows no testnet band, not even before its side is read. */
    @Test
    fun noBandOfAnEarlierSessionShowsBeforeTheStoredSide() {
        val session = openVault(NetworkMode.MAINNET).first
        val selection = NetworkSelection(session = { session })
        selection.mode = NetworkMode.TESTNET
        compose.mainClock.autoAdvance = false
        compose.setContent { CoverTheme { LumioBackdrop(selection) { Text("Screen body") } } }
        compose.onNodeWithTag(TESTNET_HATCH_TAG).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("Screen body").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(TESTNET_HATCH_TAG).assertDoesNotExist()
    }

    /** A new session (after a lock and an unlock) reads its own side: the side of the session before does not stay. */
    @Test
    fun aNewSessionReadsItsOwnSide() {
        val first = plainSession(NetworkMode.TESTNET, "first")
        val second = plainSession(NetworkMode.MAINNET, "second")
        assertTrue(app.vaultGate.adopt(first, app.vaultGate.unlockEpoch()))
        val selection = NetworkSelection(session = { app.vaultGate.openSession() })
        var switched = false
        val seenAfter = mutableListOf<NetworkMode>()
        compose.setContent {
            CoverTheme {
                LumioBackdrop(selection) {
                    if (switched) seenAfter += selection.mode
                    Text("Screen body")
                }
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(TESTNET_HATCH_TAG).fetchSemanticsNodes().isNotEmpty() }

        switched = true
        compose.runOnIdle {
            app.vaultGate.lock()
            assertTrue(app.vaultGate.adopt(second, app.vaultGate.unlockEpoch()))
        }
        Snapshot.sendApplyNotifications()
        compose.waitUntil(timeoutMillis = 5_000) { selection.sideReadFor === second }
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("Screen body").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(NetworkMode.MAINNET, selection.mode)
        assertEquals(setOf(NetworkMode.MAINNET), seenAfter.toSet())
        compose.onNodeWithTag(TESTNET_HATCH_TAG).assertDoesNotExist()
    }

    /** A screen that comes after the first reads nothing: a side chosen since, whose write may not have landed, is not put back. */
    @Test
    fun aLaterScreenDoesNotReadTheSideAgain() {
        val session = plainSession(NetworkMode.MAINNET, "once")
        val selection = NetworkSelection(session = { session })
        var screen by mutableStateOf("first")
        compose.setContent { CoverTheme { key(screen) { LumioBackdrop(selection) { Text(screen) } } } }
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("first").fetchSemanticsNodes().isNotEmpty() }

        compose.runOnUiThread { selection.mode = NetworkMode.TESTNET }
        compose.runOnUiThread { screen = "second" }
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("second").fetchSemanticsNodes().isNotEmpty() }
        val putBack = try {
            compose.waitUntil(timeoutMillis = 2_000) { selection.mode == NetworkMode.MAINNET }
            true
        } catch (none: ComposeTimeoutException) {
            false
        }
        assertEquals(false, putBack)
        assertEquals(NetworkMode.TESTNET, selection.mode)
    }

    @Test
    fun homeShowsTheStoredSideAfterARotation() = shownAfterRotation { LumioRoute.HOME }

    @Test
    fun portfolioShowsTheStoredSideAfterARotation() = shownAfterRotation { LumioRoute.PORTFOLIO }

    @Test
    fun settingsShowTheStoredSideAfterARotation() = shownAfterRotation { LumioRoute.SETTINGS }

    @Test
    fun aSettingsPageShowsTheStoredSideAfterARotation() = shownAfterRotation { LumioRoute.SETTINGS_SECURITY }

    @Test
    fun aWalletShowsTheStoredSideAfterARotation() = shownAfterRotation { LumioRoute.wallet(it.walletId) }

    @Test
    fun aSendShowsTheStoredSideAfterARotation() = shownAfterRotation { LumioRoute.send(it.walletId, it.ethereum, 11155111L) }

    /**
     * Opens [route] over an open vault that stores testnet, turns the phone, and wants the testnet band on the screen that comes back. No screen
     * content composes before the stored side is read, so every composition of it sees testnet.
     */
    private fun shownAfterRotation(route: (Opened) -> String) {
        val (_, opened) = openVault(NetworkMode.TESTNET)
        val restoration = StateRestorationTester(compose)
        val composedSides = mutableListOf<NetworkMode>()
        restoration.setContent {
            CompositionLocalProvider(LocalContentSideProbe provides { composedSides += it }) {
                nav = rememberNavController()
                LumioNavHost(navController = nav)
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread {
            nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true }
            nav.navigate(route(opened))
        }
        val shown = nav.currentBackStackEntry?.destination?.route
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(TESTNET_HATCH_TAG).fetchSemanticsNodes().isNotEmpty() }

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertEquals(shown, nav.currentBackStackEntry?.destination?.route)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(TESTNET_HATCH_TAG).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithTag(TESTNET_HATCH_TAG).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composedSides.isNotEmpty())
        assertEquals(setOf(NetworkMode.TESTNET), composedSides.toSet())
    }

    /** An open session of a vault of its own that stores [side]. */
    private fun plainSession(side: NetworkMode, name: String): VaultSession = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, name)), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val unlocked = vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked
        NetworkModeStore.write(unlocked.session, side)
        unlocked.session
    }

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    private class Opened(val walletId: String, val ethereum: AccountId)

    /** Opens a vault with one paired wallet that stores [side], and hands it to the app as the open vault. */
    private fun openVault(side: NetworkMode): Pair<VaultSession, Opened> = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val unlocked = vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked
        val bitcoin = BtcWatchOnly.accounts(PairFixtures.seed, BtcNetwork.MAINNET).first()
        val accounts = listOf(PairFixtures.ethereumAccount(0, "Main"), PairFixtures.bitcoinAccount(bitcoin, "Bitcoin"))
        PairedWallets.save(unlocked.session, PairFixtures.payloadOf(accounts), nowMs = 100L)
        NetworkModeStore.write(unlocked.session, side)
        val wallet = PairedWallets.list(unlocked.session).single()
        assertTrue(app.vaultGate.adopt(unlocked.session, app.vaultGate.unlockEpoch()))
        unlocked.session to Opened(wallet.id, AccountId.of(Networks.evm(1L), wallet.evmAddresses.first()))
    }

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
