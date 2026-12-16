package app.lensly.ui.navigation

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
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
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A plain wallet deletion returns to Home with no notice, so its result is announced (#4118). The route and a real vault are used. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class DeleteWalletAnnouncementTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var nav: NavHostController

    @Test
    fun aDeletedWalletIsAnnounced() {
        val words = List(23) { "abandon" } + "art"
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val gate: VaultGate = testVaultGate(vault)
        val walletId = runBlocking {
            assertTrue(vault.create(APP.toCharArray()) == CreateResult.Created)
            val session = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
            val id = WalletStore(session).create(name = "Seed", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
            session.putRecord(id, WalletRecords.SECRET, WalletRecords.encodeSecret(words, null))
            gate.adopt(session, gate.unlockEpoch())
            id
        }
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).apply {
            setEnabled(true)
            setTouchExplorationEnabled(true)
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        }
        compose.setContent {
            LumenTheme {
                nav = rememberNavController()
                NavHost(navController = nav, startDestination = HiddenRoute.HOME) {
                    composable(HiddenRoute.HOME) {}
                    composable(DELETE) { DeleteWalletRoute(nav, gate, walletId) }
                }
            }
        }
        compose.runOnIdle { nav.navigate(DELETE) }
        APP.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText(WARNING).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Delete Wallet", ignoreCase = true) and hasClickAction()).performClick()
        awaitHome()

        val announced = shadowOf(manager).sentAccessibilityEvents.any {
            it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT && it.text.any { text -> text.toString() == "Wallet deleted" }
        }
        assertTrue(announced, "the deletion of the wallet is not announced")
    }

    /** Idles the UI until the route is Home: the erase runs off the main thread, and its outcome is routed on the main looper. */
    private fun awaitHome() {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (nav.currentDestination?.route != HiddenRoute.HOME && System.currentTimeMillis() < deadline) {
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            Thread.sleep(5)
        }
        assertEquals(HiddenRoute.HOME, nav.currentDestination?.route)
    }

    private companion object {
        const val DELETE = "delete"
        // Lower-case letters and digits only, so every key is on the keyboard's first page.
        const val APP = "q7zk2mxv9pw4tb"
        const val WARNING = "Cannot Be Recovered"
        const val WAIT_MS = 15_000L
    }
}
