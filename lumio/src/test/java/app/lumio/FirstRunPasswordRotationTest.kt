package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import app.lensly.app.testVaultGate
import app.lensly.core.vault.Argon2Kdf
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
import app.lumio.ui.firstrun.FirstRunPasswordCopy
import app.lumio.ui.firstrun.FirstRunStep
import app.lumio.ui.kit.lumioComposable
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val STRONG = "Vk8#Rw2!Lq6Zn4Tp9Xb"
private const val DURESS = "Hq3!Zm8#Tc5Wv2Np7Ry"
private const val MISMATCH = "The passwords don't match"

/**
 * A configuration change (rotation) while the first run's Create Password step makes the vault, or its Duress Password step sets the password,
 * recreates the step, and the outcome still opens the next step when the work ends (#3602). StateRestorationTester recreates the composition as a
 * rotation does, with the same back stack entry and its view models.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class FirstRunPasswordRotationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // While set, every password stretch waits for it, so the work stays running until the test releases it.
    @Volatile
    private var hold: CountDownLatch? = null
    private val vault by lazy {
        Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1), argon2 = { password, salt, params ->
            hold?.await(10, TimeUnit.SECONDS)
            Argon2Kdf.derive(password, salt, params)
        })
    }
    private val gate by lazy { testVaultGate(vault) }
    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester

    @Test
    fun aRotationWhileTheVaultIsMadeStillOpensTheNextStep() {
        show(start = FirstRunStep.PrepareLensly, open = FirstRunStep.CreatePassword)
        runWhileRotating(FirstRunPasswordCopy.Create.button)

        awaitUntil { route() == FirstRunStep.Duress.route }
        assertEquals(FirstRunStep.Duress.route, route(), "the vault made across the rotation opens the next step")
    }

    @Test
    fun aRotationWhileTheDuressPasswordIsSetStillOpensTheNextStep() {
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(STRONG.toCharArray()))
            gate.adopt((vault.unlock(STRONG.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
        }
        show(start = FirstRunStep.Duress, open = FirstRunStep.DuressPassword)
        runWhileRotating(FirstRunPasswordCopy.Duress.button, DURESS)

        awaitUntil { route() == FirstRunStep.DeviceProtection.route }
        assertEquals(FirstRunStep.DeviceProtection.route, route(), "the Duress Password set across the rotation opens the next step")
    }

    @Test
    fun aRotationAfterAMismatchStillShowsIt() {
        show(start = FirstRunStep.PrepareLensly, open = FirstRunStep.CreatePassword)
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput(STRONG)
        fields[1].performTextInput(DURESS)
        settle()
        compose.onNode(hasText(FirstRunPasswordCopy.Create.button) and hasClickAction()).performClick()
        settle()
        assertEquals(true, showing(MISMATCH), "the mismatch is shown")

        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(true, showing(MISMATCH), "a rotation keeps the mismatch with the passwords kept as typed")
    }

    @Test
    fun aSetDuressPasswordLeavesNoPasswordOnTheStep() {
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(STRONG.toCharArray()))
            gate.adopt((vault.unlock(STRONG.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
        }
        show(start = FirstRunStep.Duress, open = FirstRunStep.DuressPassword)
        val work = stepWork(FirstRunStep.DuressPassword)
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput(DURESS)
        fields[1].performTextInput(DURESS)
        settle()
        assertEquals(listOf(DURESS, DURESS), listOf(work.password, work.repeat))
        compose.onNode(hasText(FirstRunPasswordCopy.Duress.button) and hasClickAction()).performClick()

        awaitUntil { route() == FirstRunStep.DeviceProtection.route && work.password.isEmpty() && work.repeat.isEmpty() }
        assertEquals(FirstRunStep.DeviceProtection.route, route())
        assertEquals(listOf("", ""), listOf(work.password, work.repeat), "the set Duress Password is not kept once the step is done")
    }

    /** The [PasswordWork] of [step]'s back stack entry, the one the step made. */
    private fun stepWork(step: FirstRunStep) =
        ViewModelProvider.create(nav.getBackStackEntry(step.route).viewModelStore, object : ViewModelProvider.Factory {}).get(PasswordWork::class)

    private fun showing(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Types [password] twice, presses [button] while the stretch is held, rotates, then releases the stretch. */
    private fun runWhileRotating(button: String, password: String = STRONG) {
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput(password)
        fields[1].performTextInput(password)
        settle()
        val latch = CountDownLatch(1)
        hold = latch
        compose.onNode(hasText(button) and hasClickAction()).performClick()
        settle()

        val step = route()
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(step, route(), "the rotation keeps the step while the work runs")
        latch.countDown()
    }

    /** Opens [open] above [start] in the real first-run graph. */
    private fun show(start: FirstRunStep, open: FirstRunStep) {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            ClearAirTheme {
                val controller = rememberNavController()
                nav = controller
                NavHost(navController = controller, startDestination = LenslyRoute.HIDDEN) {
                    navigation(startDestination = start.route, route = LenslyRoute.HIDDEN) {
                        firstRunRoutes(controller, gate, PairDraft(), home = LumioRoute.HOME)
                        lumioComposable(LumioRoute.HOME) { Text("Home") }
                        lumioComposable(GateRoutes.GATE) { Text("Gate") }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(open.route) }
        compose.waitForIdle()
        assertEquals(open.route, route())
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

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
}
