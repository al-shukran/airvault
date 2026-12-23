package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.evm.ChainRpcs
import app.lumio.evm.EvmSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * A settings page whose read fails keeps its frame: the title and the back label stay, the page says that it could not be read, and Retry reads it
 * again. Each route is given a read that always throws, so the page is shown with no value.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class SettingsReadFailureRetryTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp by lazy { ApplicationProvider.getApplicationContext<LumioApp>() }
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF) }
    private val gate: VaultGate by lazy { openedGate(testVaultGate(vault)) }

    /** The app's own gate, opened: the Network route reads the vault that the app holds. */
    private val appGate: VaultGate by lazy { openedGate(app.vaultGate) }

    @Test
    fun theTokenListPageKeepsItsFrameWhenTheReadFails() {
        val reads = AtomicInteger()
        showPage {
            AddTokenRoute(
                navController = rememberNavController(),
                gate = gate,
                chainId = 1L,
                selection = NetworkSelection(),
                onLock = {},
                readList = { reads.incrementAndGet(); throw IllegalStateException("unreadable") },
            )
        }

        compose.waitUntil(TIMEOUT_MS) { shown(TOKEN_MESSAGE) }
        assertTrue(shown("Add Token"))
        compose.onNodeWithContentDescription("Back to Networks").assertExists()
        assertTrue(shown("Retry"))

        compose.onNodeWithText("Retry").performClick()
        compose.waitUntil(TIMEOUT_MS) { reads.get() == 2 }
        assertEquals(2, reads.get())
    }

    @Test
    fun theNetworksPageShowsItsMessageAndRetryWhenTheReadFails() {
        val reads = AtomicInteger()
        showPage {
            EvmSettingsRoute(
                navController = rememberNavController(),
                gate = gate,
                readSettings = { reads.incrementAndGet(); throw IllegalStateException("unreadable") },
            )
        }

        compose.waitUntil(TIMEOUT_MS) { shown(NETWORKS_MESSAGE) }
        assertTrue(shown("Retry"))

        compose.onNodeWithText("Retry").performClick()
        compose.waitUntil(TIMEOUT_MS) { reads.get() == 2 }
        assertEquals(2, reads.get())
    }

    @Test
    fun theNetworkPageKeepsItsFrameWhenTheReadFails() {
        val reads = AtomicInteger()
        showPage {
            EvmNetworkRoute(
                navController = rememberNavController(),
                gate = appGate,
                chainId = 1L,
                onLock = {},
                readSettings = { reads.incrementAndGet(); throw IllegalStateException("unreadable") },
            )
        }

        compose.waitUntil(TIMEOUT_MS) { shown(NETWORK_MESSAGE) }
        assertTrue(shown("Network"))
        compose.onNodeWithContentDescription("Back to Networks").assertExists()
        assertTrue(shown("Retry"))

        compose.onNodeWithText("Retry").performClick()
        compose.waitUntil(TIMEOUT_MS) { reads.get() == 2 }
        assertEquals(2, reads.get())
    }

    @Test
    fun theNetworkPageSaysTheStatusCouldNotBeReadWhenTheStatusReadFails() {
        val reads = AtomicInteger()
        showPage {
            EvmNetworkRoute(
                navController = rememberNavController(),
                gate = appGate,
                chainId = 1L,
                onLock = {},
                readSettings = { customRpcSettings(active = RPC_URL) },
                readStatus = { reads.incrementAndGet(); throw IllegalStateException("unreadable") },
            )
        }

        compose.waitUntil(TIMEOUT_MS) { shown(STATUS_MESSAGE) }
        assertTrue(shown(RPC_URL))
        assertFalse(compose.onAllNodesWithText("in use", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse(shown("Retry"))
        assertTrue(reads.get() >= 1)
    }

    @Test
    fun theNetworkPageSaysNothingAboutTheStatusWhenTheBuiltInRpcIsInUse() {
        showPage {
            EvmNetworkRoute(
                navController = rememberNavController(),
                gate = appGate,
                chainId = 1L,
                onLock = {},
                readSettings = { customRpcSettings(active = null) },
                readStatus = { throw IllegalStateException("unreadable") },
            )
        }

        compose.waitUntil(TIMEOUT_MS) { shown(RPC_URL) }
        assertFalse(shown(STATUS_MESSAGE))
    }

    private fun customRpcSettings(active: String?) = EvmSettings(
        enabled = setOf(1L),
        rpc = mapOf(1L to ChainRpcs(custom = listOf(RPC_URL), active = active)),
    )

    private fun showPage(content: @Composable () -> Unit) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    content()
                }
            }
        }
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** The gate with an opened vault: the routes read the session the gate holds. */
    private fun openedGate(gate: VaultGate): VaultGate = runBlocking {
        assertEquals(CreateResult.Created, vault.create(OPENER.toCharArray()))
        val result = vault.unlock(OPENER.toCharArray())
        assertTrue(result is UnlockResult.Unlocked)
        gate.adopt((result as UnlockResult.Unlocked).session, gate.unlockEpoch())
        gate
    }

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val TIMEOUT_MS = 10_000L
        const val TOKEN_MESSAGE = "The token list could not be read. Try again."
        const val NETWORKS_MESSAGE = "The network settings could not be read. Try again."
        const val NETWORK_MESSAGE = "This network's settings could not be read. Try again."
        const val STATUS_MESSAGE = "The network's status could not be read."
        const val RPC_URL = "https://status.example.org"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
