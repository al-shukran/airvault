package app.lumio.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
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
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.config.AutoLock
import app.lumio.data.config.LockSettings
import app.lumio.rememberGateSession
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val HOME = "test-settings"
private const val SECURITY = "test-security"
private const val DIALOG = "Enter your current password"

/**
 * A rotation while the Auto-Lock password dialog checks the App Password recreates the dialog, which still shows that the check runs, and shows or
 * applies its outcome when it ends (#4380). StateRestorationTester recreates the composition as a rotation does, with the same back stack entry
 * and its view models.
 */
@RunWith(RobolectricTestRunner::class)
class AutoLockRotationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var gate: VaultGate
    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester
    private val applied = mutableListOf<AutoLock>()
    private var locks = 0
    private val release = CompletableDeferred<Unit>()

    @Before
    fun setUp() {
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        gate = testVaultGate(vault)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
        }
    }

    @Test
    fun aRotationDuringTheCheckStillShowsTheWrongPassword() {
        show(held(PasswordCheck.Rejected))
        openAndSubmit()

        rotate()
        assertEquals(false, keyboardOn(), "the recreated dialog shows that the check still runs")

        release.complete(Unit)
        awaitUntil { showing(WRONG_CURRENT_PASSWORD) }
        assertEquals(true, showing(WRONG_CURRENT_PASSWORD), "the wrong password is shown after the rotation")
        assertEquals(emptyList(), applied)
    }

    @Test
    fun aRotationDuringTheCheckStillAppliesTheAcceptedChoice() {
        show(held(PasswordCheck.Accepted))
        openAndSubmit()

        rotate()
        release.complete(Unit)
        awaitUntil { applied.isNotEmpty() }
        assertEquals(listOf(AutoLock.IMMEDIATELY), applied, "the accepted choice is applied after the rotation")
        assertEquals(false, showing(DIALOG), "the dialog closes")
    }

    /** The check locks the gate as it erases, so the page leaves the composition right after. The erase still takes the Lock exit. */
    @Test
    fun aRotationDuringTheCheckThatErasesStillTakesTheLockExit() {
        show(held(PasswordCheck.Erased))
        openAndSubmit()

        rotate()
        release.complete(Unit)
        awaitUntil { locks > 0 || route() == GateRoutes.GATE }
        assertEquals(1, locks, "the erase leaves through the Lock exit")
    }

    @Test
    fun cancellingAfterARotationDropsTheCheckForTheNextDialog() {
        show(held(PasswordCheck.Accepted))
        openAndSubmit()

        rotate()
        compose.onNodeWithText("Cancel").performClick()
        openDialog()
        compose.typeOnKeyboard("x")
        assertEquals(true, changeOn(), "the next dialog starts with no check running")

        release.complete(Unit)
        repeat(20) { settle() }
        assertEquals(emptyList(), applied, "the cancelled check applies nothing")
        assertEquals(true, showing(DIALOG), "the next dialog stays open")
    }

    /** A check that waits for the test, then gives [outcome]. As the real check does, it runs to its end and an erase locks the gate. */
    private fun held(outcome: PasswordCheck): suspend (CharArray) -> PasswordCheck = {
        withContext(NonCancellable) {
            withContext(Dispatchers.Default) { release.await() }
            if (outcome == PasswordCheck.Erased) gate.lock()
            outcome
        }.also { currentCoroutineContext().ensureActive() }
    }

    /** Opens the Security page above a settings screen in the hidden graph, behind the gate session as the app's route is. */
    private fun show(check: suspend (CharArray) -> PasswordCheck) {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            LumenTheme {
                ClearAirTheme {
                    val controller = rememberNavController()
                    nav = controller
                    NavHost(navController = controller, startDestination = LenslyRoute.HIDDEN) {
                        navigation(startDestination = HOME, route = LenslyRoute.HIDDEN) {
                            composable(HOME) {}
                            composable(GateRoutes.GATE) { Text("Gate") }
                            composable(SECURITY) {
                                if (!rememberGateSession(controller, gate)) return@composable
                                SecuritySettingsPage(
                                    lock = LockSettings(AutoLock.AFTER_ONE_MINUTE),
                                    biometric = BiometricSwitch(on = false, canEnable = true),
                                    offline = null,
                                    onChangePassword = {},
                                    duressSet = false,
                                    onDuress = {},
                                    onBiometric = {},
                                    onEntryGesture = {},
                                    checkPassword = check,
                                    triesLeft = { null },
                                    onAutoLock = { applied += it },
                                    onBack = {},
                                    onLock = { locks++ },
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle { nav.navigate(SECURITY) }
        compose.waitForIdle()
        assertEquals(SECURITY, route())
    }

    private fun openDialog() {
        compose.onNodeWithText("Auto-Lock").performScrollTo().performClick()
        compose.onNodeWithText(AutoLock.IMMEDIATELY.label).performClick()
        compose.waitForIdle()
    }

    private fun openAndSubmit() {
        openDialog()
        compose.typeOnKeyboard(APP)
        compose.onNodeWithText("Change").performClick()
        compose.waitForIdle()
    }

    /** The Change button can be pressed: the field is filled and no check runs. */
    private fun changeOn(): Boolean = compose.onAllNodes(hasText("Change") and hasClickAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty()

    /** A keyboard key can be pressed: no check runs. */
    private fun keyboardOn(): Boolean = compose.onAllNodes(hasContentDescription("x") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()

    /** Recreates the composition from its saved state, as a rotation recreates the activity. */
    private fun rotate() {
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(true, showing(DIALOG), "the rotation keeps the dialog open")
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun showing(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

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
        const val APP = "q7zk2mxv9pw4tb"
    }
}
