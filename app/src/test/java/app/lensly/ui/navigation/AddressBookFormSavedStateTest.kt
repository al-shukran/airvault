package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.LumenTheme
import java.io.File
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Address Book form keeps what the owner types in plain remembered state, not in saved instance state, so the entry is not written
 * to the system's Bundle when the activity is recreated (#1959).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port-mdpi")
class AddressBookFormSavedStateTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var nav: NavHostController

    @Test
    fun aTypedNameIsNotKeptAcrossARecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            val controller = rememberNavController()
            nav = controller
            val gate = remember { openGate() }
            LumenTheme {
                NavHost(navController = controller, startDestination = HiddenRoute.ADDRESS_BOOK_ADD) {
                    addressBookRoutes(controller, gate)
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Address Name").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { nav.navigate(HiddenRoute.addressBookAdd(ADDRESS)) }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Address Name").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithContentDescription("Address Name").performClick()
        compose.waitForIdle()
        val keysAfterFocus = compose.onAllNodesWithContentDescription("1").fetchSemanticsNodes().size
        val nameAfterFocus = compose.onAllNodesWithContentDescription("Address Name").fetchSemanticsNodes().size
        assertTrue(keysAfterFocus > 0, "keys after focusing the name: $keysAfterFocus, placeholder still shown: $nameAfterFocus")
        compose.onNodeWithContentDescription("1").performClick()
        compose.onNodeWithContentDescription("2").performClick()
        compose.waitForIdle()
        val shown = compose.onAllNodes(hasStateDescription("12")).fetchSemanticsNodes().size
        val placeholder = compose.onAllNodesWithContentDescription("Address Name").fetchSemanticsNodes().size
        assertTrue(shown > 0, "the typed name shows before the recreation; matches=$shown placeholder=$placeholder")

        compose.mainClock.autoAdvance = true
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertTrue(compose.onAllNodes(hasStateDescription("12")).fetchSemanticsNodes().isEmpty(), "the typed name must not survive a recreation")
    }

    private fun openGate(): VaultGate {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 5).toByte() })
        val vault = Vault(
            VaultLayout(File(tmp.root, "vault")),
            MemoryKeystore(),
            FakeClock(),
            KdfParams(memoryKiB = 8 * 1024, iterations = 1),
        )
        return testVaultGate(vault).also { it.adopt(session, it.unlockEpoch()) }
    }

    private companion object {
        const val ADDRESS = "0x52908400098527886E0F7030069857D2E4169EE7"
    }
}
