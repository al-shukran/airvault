package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.components.typeOnKeyboard
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.flow.checkAppPassword
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.config.AutoLock
import app.lumio.data.config.LockSettings
import app.lumio.ui.kit.lumioComposable
import app.lumio.ui.settings.BiometricSwitch
import app.lumio.ui.settings.SecuritySettingsPage
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val HOME = "test-home"

/**
 * A rotation keeps the shown wait and the "Screen lock not confirmed" notice on Lumio's Device Protection password step and on the Auto-Lock
 * password dialog, and keeps the Auto-Lock dialog open (#4358). StateRestorationTester recreates the composition as a rotation does, with the
 * same back stack entry and its view models; the steps check the App Password against a real vault and the test clock.
 */
@RunWith(RobolectricTestRunner::class)
class FailureDelayRotationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1)) }
    private val gate: VaultGate by lazy { testVaultGate(vault) }
    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester

    @Test
    fun aRotationKeepsTheDeviceProtectionWait() {
        openVault()
        startFailureDelay()
        showDeviceProtection()
        submitStep(APP)
        awaitUntil { showing(WAIT) }

        assertTrue(showing(WAIT), "the Device Protection step shows the wait")
        assertTrue(spoken(WAIT), "a screen reader hears the wait")

        rotate()
        assertTrue(showing(WAIT), "the recreated Device Protection step still shows the wait")
        assertTrue(spoken(WAIT), "a screen reader hears the wait after the rotation")
    }

    @Test
    fun aRotationKeepsTheDeviceProtectionCancelledNotice() {
        openVault()
        keys.hardwareAuthRequired = true
        showDeviceProtection()
        submitStep(APP)
        awaitUntil { showing(DEVICE_CHECK_NOTICE) }

        assertTrue(showing(DEVICE_CHECK_NOTICE), "the Device Protection step says the screen lock was not confirmed")

        rotate()
        assertTrue(showing(DEVICE_CHECK_NOTICE), "the recreated Device Protection step still says the screen lock was not confirmed")
    }

    @Test
    fun aRotationKeepsTheAutoLockDialogOpenWithItsWait() {
        openVault()
        startFailureDelay()
        showSecurity()
        openAutoLockDialog()
        submitDialog(APP)
        awaitUntil { showing(WAIT) }

        assertTrue(showing(WAIT), "the Auto-Lock dialog shows the wait")
        assertTrue(spoken(WAIT), "a screen reader hears the wait")

        rotate()
        assertTrue(showing("Enter your current password"), "the Auto-Lock dialog stays open after the rotation")
        assertTrue(showing(WAIT), "the recreated Auto-Lock dialog still shows the wait")
        assertTrue(spoken(WAIT), "a screen reader hears the wait after the rotation")
    }

    @Test
    fun aRotationKeepsTheAutoLockDialogOpenWithItsCancelledNotice() {
        openVault()
        keys.hardwareAuthRequired = true
        showSecurity()
        openAutoLockDialog()
        submitDialog(APP)
        awaitUntil { showing(DEVICE_CHECK_NOTICE) }

        assertTrue(showing(DEVICE_CHECK_NOTICE), "the Auto-Lock dialog says the screen lock was not confirmed")

        rotate()
        assertTrue(showing("Enter your current password"), "the Auto-Lock dialog stays open after the rotation")
        assertTrue(showing(DEVICE_CHECK_NOTICE), "the recreated Auto-Lock dialog still says the screen lock was not confirmed")
    }

    /** Makes one wrong try, which counts and starts the first Failure Delay of 10 s. */
    private fun startFailureDelay() {
        assertEquals(PasswordCheck.Rejected, runBlocking { checkAppPassword(gate, WRONG.toCharArray()) })
    }

    private fun openVault() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
    }

    /** Opens the Device Protection password step in Lumio's real route, behind an open vault session. */
    private fun showDeviceProtection() {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            LumenTheme {
                ClearAirTheme {
                    nav = rememberNavController()
                    val controller = nav
                    NavHost(navController = controller, startDestination = LenslyRoute.HIDDEN) {
                        navigation(startDestination = HOME, route = LenslyRoute.HIDDEN) {
                            lumioComposable(HOME) { Text("Home") }
                            deviceProtectionRoutes(controller, gate, NetworkSelection())
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(LumioRoute.DEVICE_PROTECTION_ENABLE) }
        compose.waitForIdle()
    }

    private fun showSecurity() {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            LumenTheme {
                ClearAirTheme {
                    SecuritySettingsPage(
                        lock = LockSettings(),
                        biometric = BiometricSwitch(on = false, canEnable = true),
                        offline = null,
                        onChangePassword = {},
                        duressSet = false,
                        onDuress = {},
                        onBiometric = {},
                        onEntryGesture = {},
                        checkPassword = { checkAppPassword(gate, it) },
                        triesLeft = { gate.triesBeforeErase() },
                        onAutoLock = {},
                        onBack = {},
                        onLock = {},
                        waitRemainingMs = { gate.waitRemainingMs() },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun openAutoLockDialog() {
        compose.onAllNodesWithText("Auto-Lock")[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(AutoLock.AFTER_ONE_HOUR.label)[0].performClick()
        compose.waitForIdle()
    }

    private fun submitStep(password: String) {
        awaitUntil { compose.onAllNodes(hasContentDescription("Done")).fetchSemanticsNodes().isNotEmpty() }
        compose.typeOnKeyboard(password)
        compose.onAllNodes(hasContentDescription("Done"))[0].performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun submitDialog(password: String) {
        compose.typeOnKeyboard(password)
        compose.onNodeWithText("Change").performClick()
    }

    /** Recreates the composition from its saved state, as a rotation recreates the activity. */
    private fun rotate() {
        restoration.emulateSavedInstanceStateRestore()
        settle()
    }

    private fun showing(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun spoken(text: String): Boolean = compose.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()

    private fun settle() {
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()
    }

    /** Idles the UI until [done] holds; gives up quietly after 10 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            settle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrong"
        const val WAIT = "Next try in 10 s"
    }
}
