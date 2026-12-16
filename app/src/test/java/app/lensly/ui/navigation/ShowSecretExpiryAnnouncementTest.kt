package app.lensly.ui.navigation

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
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
import java.time.Duration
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

/**
 * Show Secret left by its countdown: the secret hides after the timeout, and the expiry is announced before the route pops back (#4116).
 * The route, a real vault and the Robolectric clock are used, so the countdown runs as it does on a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class ShowSecretExpiryAnnouncementTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var nav: NavHostController

    @Test
    fun theExpiryIsAnnouncedWhenTheSecretHidesAtTheTimeout() {
        val words = List(23) { "abandon" } + "art"
        val layout = VaultLayout(File(tmp.root, "vault"))
        val vault = Vault(layout, MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val gate: VaultGate = testVaultGate(vault)
        val walletId = runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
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
                NavHost(navController = nav, startDestination = CAMERA) {
                    composable(CAMERA) {}
                    composable(SHOW) { ShowSecretRoute(nav, gate, walletId) }
                }
            }
        }
        compose.runOnIdle { nav.navigate(SHOW) }
        APP.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText(WARNING).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Show").performClick()
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText("Hides in", substring = true).fetchSemanticsNodes().isNotEmpty() }

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))
        awaitRoute(CAMERA)

        val announced = shadowOf(manager).sentAccessibilityEvents.any {
            it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT && it.text.any { text -> text.toString() == EXPIRY_ANNOUNCEMENT }
        }
        assertTrue(announced, "the expiry of the secret is not announced")
    }

    /**
     * Idles the UI until the route is [route]. The route's countdown runs on the main looper, which only a wait for idle runs here.
     */
    private fun awaitRoute(route: String) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (nav.currentDestination?.route != route && System.currentTimeMillis() < deadline) {
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            Thread.sleep(5)
        }
        assertEquals(route, nav.currentDestination?.route)
    }

    private companion object {
        const val CAMERA = "camera"
        const val SHOW = "show"
        // Lower-case letters and digits only, so every key is on the keyboard's first page.
        const val APP = "q7zk2mxv9pw4tb"
        const val WARNING = "Keep It Private"
        const val EXPIRY_ANNOUNCEMENT = "Secret hidden"
        const val WAIT_MS = 15_000L
    }
}
