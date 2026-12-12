package app.lumio.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.PasswordChange
import app.lumio.rememberGateSession
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val HOME = "test-settings"
private const val CHANGE = "test-change"
private const val STRONG = "Vk8#Rw2!Lq6Zn4Tp9Xb"

/**
 * A configuration change (rotation) while Change Password or the Duress Password set checks the current password or makes the change recreates the
 * page, which still shows that the work runs, and shows or routes its outcome when it ends (#3602). A session end while the work runs shows the
 * gate and never the outcome. StateRestorationTester recreates the composition as a rotation does, with the same back stack entry and its view
 * models; the work runs on Dispatchers.Default, as the gate's check does.
 */
@RunWith(RobolectricTestRunner::class)
class ChangePasswordRotationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var gate: VaultGate
    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester
    private val routed = mutableListOf<String>()
    private val started = CompletableDeferred<Unit>()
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
    fun aRotationDuringTheChangeStillRoutesItsOutcome() {
        show(held(PasswordChange.Changed))
        fillAndSubmit()

        rotate()
        assertEquals(false, capsuleOn(), "the recreated page shows that the change still runs")

        release.complete(Unit)
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("changed"), routed, "the outcome of the change is routed after the rotation")
    }

    @Test
    fun aRotationDuringTheDuressSetStillRoutesTheErase() {
        show(held(PasswordChange.Erased), PasswordFormCopy.Duress)
        fillAndSubmit(PasswordFormCopy.Duress)

        rotate()
        assertEquals(false, capsuleOn(PasswordFormCopy.Duress), "the recreated page shows that the set still runs")

        release.complete(Unit)
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("erased"), routed, "the erase is routed after the rotation")
    }

    @Test
    fun aRotationDuringTheCheckShowsTheWrongPasswordOnTheFieldsAsTyped() {
        show(held(PasswordChange.WrongCurrent))
        fillAndSubmit()

        rotate()
        release.complete(Unit)
        awaitUntil { showing(WRONG_CURRENT_PASSWORD) }
        assertEquals(true, showing(WRONG_CURRENT_PASSWORD), "the wrong current password is shown after the rotation")
        // The capsule is on only while all three fields are filled and nothing runs.
        assertEquals(true, capsuleOn(), "the three fields are kept as typed")
        assertEquals(emptyList(), routed)
    }

    @Test
    fun aRotationAfterTheWrongPasswordIsShownStillShowsIt() {
        show(held(PasswordChange.WrongCurrent))
        fillAndSubmit()
        release.complete(Unit)
        awaitUntil { showing(WRONG_CURRENT_PASSWORD) }
        assertEquals(true, showing(WRONG_CURRENT_PASSWORD), "the wrong current password is shown")

        rotate()
        assertEquals(true, showing(WRONG_CURRENT_PASSWORD), "a rotation keeps the wrong current password with the fields kept as typed")
        assertEquals(true, capsuleOn(), "the three fields are kept as typed")
    }

    @Test
    fun aSessionEndDuringTheChangeShowsTheGateAndNeverTheSuccess() {
        show(held(PasswordChange.Changed))
        fillAndSubmit()

        gate.lock()
        // The lock ends the session; the next composition, here a rotation's, finds it and opens the gate.
        restoration.emulateSavedInstanceStateRestore()
        awaitUntil { route() == GateRoutes.GATE }
        assertEquals(GateRoutes.GATE, route(), "a session end shows the gate")

        release.complete(Unit)
        repeat(20) { settle() }
        assertEquals(emptyList(), routed, "the change that ends after the session end is not shown as a success")
        assertEquals(GateRoutes.GATE, route())
    }

    /** A submit that waits for the test, then gives [outcome]. As the real work does, it runs to its end even when its caller is cancelled. */
    private fun held(outcome: PasswordChange): suspend () -> PasswordChange = {
        withContext(Dispatchers.Default + NonCancellable) {
            started.complete(Unit)
            release.await()
            outcome
        }
    }

    /** Opens the page above a settings screen in the hidden graph, behind the gate session as the app's route is. Each exit records its name. */
    private fun show(onSubmit: suspend () -> PasswordChange, copy: PasswordFormCopy = PasswordFormCopy.Change) {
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
                            composable(CHANGE) {
                                if (!rememberGateSession(controller, gate)) return@composable
                                ChangePasswordSettingsPage(
                                    offline = null,
                                    onSubmit = { _, _, _ -> onSubmit() },
                                    onChanged = { leave(controller, "changed") },
                                    onLocked = { leave(controller, "locked") },
                                    onUnavailable = { leave(controller, "unavailable") },
                                    onErased = { leave(controller, "erased") },
                                    onBack = { leave(controller, "back") },
                                    onLock = { leave(controller, "lock") },
                                    copy = copy,
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle { nav.navigate(CHANGE) }
        compose.waitForIdle()
        assertEquals(CHANGE, route())
    }

    private fun leave(controller: NavHostController, exit: String) {
        routed += exit
        controller.popBackStack(HOME, inclusive = false)
    }

    private fun fillAndSubmit(copy: PasswordFormCopy = PasswordFormCopy.Change) {
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput(APP)
        fields[1].performTextInput(STRONG)
        fields[2].performTextInput(STRONG)
        button(copy).performClick()
        awaitUntil { started.isCompleted }
        assertEquals(true, started.isCompleted, "the work runs")
    }

    private fun button(copy: PasswordFormCopy = PasswordFormCopy.Change) = compose.onNode(hasText(copy.button) and hasClickAction())

    /** The capsule can be pressed: all three fields are filled and nothing runs. */
    private fun capsuleOn(copy: PasswordFormCopy = PasswordFormCopy.Change): Boolean =
        compose.onAllNodes(hasText(copy.button) and hasClickAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty()

    /** Recreates the composition from its saved state, as a rotation recreates the activity. */
    private fun rotate() {
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(CHANGE, route(), "the rotation keeps the page")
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
