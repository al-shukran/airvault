package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #4239: while Home's Receive sheet is open, the Home page is hidden from accessibility, and not once the sheet closes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h4000dp")
class HomeReceiveHidesPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    @After
    fun lock() {
        app.vaultGate.lock()
    }

    @Test
    fun theHomePageIsHiddenWhileTheReceiveSheetIsOpen() {
        openVault()
        compose.setContent {
            ClearAirTheme {
                val nav = rememberNavController()
                NavHost(navController = nav, startDestination = LumioRoute.HOME) {
                    composable(LumioRoute.HOME) {
                        HomeRoute(navController = nav, gate = app.vaultGate, selection = NetworkSelection(), listVersion = 0, onLock = {})
                    }
                }
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Add to Watchlist").fetchSemanticsNodes().isNotEmpty() }
        assertFalse(pageHidden("Add to Watchlist"))

        compose.onNodeWithText("Receive").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { pageHidden("Add to Watchlist") }

        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertFalse(pageHidden("Add to Watchlist"))
    }

    private fun openVault() = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val opened = vault.unlock(PASSWORD.toCharArray())
        assertIs<UnlockResult.Unlocked>(opened)
        val gate = app.vaultGate
        assertEquals(true, gate.adopt(opened.session, gate.unlockEpoch()))
    }

    /** Whether a node with this text, or one of its parents, is hidden from accessibility. */
    private fun pageHidden(text: String): Boolean =
        compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().any { hiddenFromAccessibility(it) }

    private fun hiddenFromAccessibility(node: SemanticsNode): Boolean {
        var current: SemanticsNode? = node
        while (current != null) {
            if (current.config.contains(SemanticsProperties.HideFromAccessibility)) return true
            current = current.parent
        }
        return false
    }

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
