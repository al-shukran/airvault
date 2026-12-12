package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.WalletRecords
import app.lensly.app.WalletStore
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.LumenTheme
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Show Secret through the real route and a real vault, for a wallet whose stored secret cannot be read. The route leaves for the notice that
 * the wallet could not be read, not for the notice that the vault cannot open on this device (#2996).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class ShowSecretUnreadableTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var nav: NavHostController

    @Test
    fun aWalletWhoseSecretMakesNoSeedLeavesForTheUnreadableWalletNotice() {
        val words = List(23) { "abandon" } + "art"
        val layout = VaultLayout(File(tmp.root, "vault"))
        val vault = Vault(layout, MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val gate: VaultGate = testVaultGate(vault)
        val walletId = runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            val session = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
            val id = WalletStore(session).create(name = "Seed", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
            session.putRecord(id, WalletRecords.SECRET, WalletRecords.encodeSecret(words.take(12), null))
            gate.adopt(session, gate.unlockEpoch())
            id
        }
        compose.setContent {
            LumenTheme {
                nav = rememberNavController()
                NavHost(navController = nav, startDestination = "show") {
                    composable("show") { ShowSecretRoute(nav, gate, walletId) }
                    composable(HiddenRoute.GATE) {}
                    composable(HiddenRoute.UNAVAILABLE) {}
                    composable(HiddenRoute.UNREADABLE_WALLET) {}
                }
            }
        }
        APP.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText(WARNING).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Show").performClick()

        awaitRoute(HiddenRoute.UNREADABLE_WALLET)
        gate.lock()
    }

    /**
     * Idles the UI until the route is [route]. The screen's work runs in its view model, on the main looper, which only a wait for idle runs
     * here; a wait that only reads the route would not.
     */
    private fun awaitRoute(route: String) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (nav.currentDestination?.route != route && System.currentTimeMillis() < deadline) {
            compose.waitForIdle()
            Thread.sleep(5)
        }
        assertEquals(route, nav.currentDestination?.route)
    }

    private companion object {
        // Lower-case letters and digits only, so every key is on the keyboard's first page.
        const val APP = "q7zk2mxv9pw4tb"
        const val WARNING = "Keep It Private"
        const val WAIT_MS = 15_000L
    }
}
