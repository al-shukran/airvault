package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.market.ConnectionStore
import app.lumio.market.provider.SiteOrigin
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Connected Sites route of Settings with the app's own vault: Disconnect removes the stored permission and the list is read again. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h780dp-xhdpi")
class ConnectedSitesRouteTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp by lazy { ApplicationProvider.getApplicationContext<LumioApp>() }
    private val origin = SiteOrigin.of("https://app.aave.com")!!

    @Test
    fun disconnectRemovesTheStoredPermissionAndTheRowLeaves() {
        val (walletId, connections) = connectedWallet()
        show()
        compose.waitUntil(TIMEOUT_MS) { shows("app.aave.com") }

        compose.onNodeWithText("app.aave.com").performClick()
        compose.onNodeWithText("Disconnect").performClick()

        compose.waitUntil(TIMEOUT_MS) { shows("No Connected Sites") }
        assertNull(runBlocking { connections.get(walletId, origin) })
    }

    /** The app locks before the page's read runs, so it reaches a closed session. A lock ends it quietly: nothing fails. */
    @Test
    fun aLockBeforeTheReadEndsItQuietly() {
        connectedWallet()
        compose.mainClock.autoAdvance = false
        show()
        app.vaultGate.lock()
        compose.mainClock.autoAdvance = true

        try {
            compose.waitUntil(timeoutMillis = 3_000) { false }
        } catch (expected: ComposeTimeoutException) {
            // The read had its time and nothing failed.
        }
    }

    /** The app's gate with a paired wallet whose account app.aave.com is connected to. */
    private fun connectedWallet(): Pair<String, ConnectionStore> = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val session = (vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked).session
        app.vaultGate.adopt(session, app.vaultGate.unlockEpoch())
        val accounts = listOf(PairFixtures.ethereumAccount(0, "Account 0"))
        val walletId = PairedWallets.save(session, PairFixtures.payloadOf(accounts), nowMs = 100L).id
        val connections = ConnectionStore(checkNotNull(app.lumioVault()).cache)
        connections.connect(walletId, origin, PairFixtures.address(PairFixtures.seed, 0))
        walletId to connections
    }

    private fun show() = compose.setContent {
        val nav = rememberNavController()
        ClearAirTheme {
            NavHost(nav, startDestination = SITES) {
                composable(SITES) { ConnectedSitesRoute(navController = nav, gate = app.vaultGate, selection = NetworkSelection(), onLock = {}) }
                composable(GateRoutes.GATE) {}
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val TIMEOUT_MS = 10_000L
        const val SITES = "sites"
    }
}
