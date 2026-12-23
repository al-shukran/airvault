package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import app.lensly.ui.gate.WRITE_DECLINED_NOTICE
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
import app.lumio.ui.kit.typeInField

private const val STRONG = "Vk8#Rw2!Lq6Zn4Tp9Xb"
private const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
private const val SAME_AS_LUMIO = "That's your Lumio password"

/**
 * Back on the first run's Create Password and Duress Password steps does nothing while the vault is made or the Duress Password is set, judged
 * at the press, so a Back in the frame the work starts is held too. Once nothing runs, Back returns one step as before. A Duress Password set
 * whose device check is declined stays on its step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class FirstRunPasswordBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    // While set, every password stretch waits for it, so the work stays running until the test releases it.
    @Volatile
    private var hold: CountDownLatch? = null
    private val vault by lazy {
        Vault(VaultLayout(File(tmp.root, "lumio-vault")), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1), argon2 = { password, salt, params ->
            hold?.await(10, TimeUnit.SECONDS)
            Argon2Kdf.derive(password, salt, params)
        })
    }
    private val gate by lazy { testVaultGate(vault) }
    private lateinit var nav: NavHostController

    @Test
    fun backInTheFrameTheVaultIsMadeStaysAndTheOutcomeOpensTheNextStep() {
        show(start = FirstRunStep.PrepareLensly, open = FirstRunStep.CreatePassword)
        type(STRONG, STRONG)
        val next = clickOf(FirstRunPasswordCopy.Create.button)
        next()
        compose.activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(FirstRunStep.CreatePassword.route, route(), "Back in the frame the vault is made does not leave")

        awaitUntil { route() == FirstRunStep.Duress.route }
        assertEquals(FirstRunStep.Duress.route, route(), "the made vault opens the next step")
    }

    @Test
    fun backOnCreatePasswordWithNothingRunningReturnsOneStep() {
        show(start = FirstRunStep.PrepareLensly, open = FirstRunStep.CreatePassword)

        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        assertEquals(FirstRunStep.PrepareLensly.route, route())
    }

    @Test
    fun backInTheFrameTheDuressSetStartsStaysAndBackLeavesAfterIt() {
        show(start = FirstRunStep.Duress, open = FirstRunStep.DuressPassword)
        // Passwords that do not match end the set with a problem on the page, so the step stays and shows it.
        type(STRONG, STRONG + "x")
        val create = clickOf(FirstRunPasswordCopy.Duress.button)
        create()
        compose.activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(FirstRunStep.DuressPassword.route, route(), "Back in the frame the set starts does not leave")
        settle()
        assertEquals(FirstRunStep.DuressPassword.route, route())

        compose.activity.onBackPressedDispatcher.onBackPressed()
        settle()
        assertEquals(FirstRunStep.Duress.route, route(), "Back returns one step once the set has ended")
    }

    /** The owner cancels the prompt of the set: the step stays with its notice, sets nothing, and Create tries once more (#4341). */
    @Test
    fun aDeclinedPromptAtTheDuressSetStaysOnTheStep() {
        openVault()
        show(start = FirstRunStep.Duress, open = FirstRunStep.DuressPassword)
        type(STRONG, STRONG)
        keys.hardwareAuthRequired = true
        clickOf(FirstRunPasswordCopy.Duress.button)()
        awaitUntil { showing(WRITE_DECLINED_NOTICE) }

        assertEquals(true, showing(WRITE_DECLINED_NOTICE), "the step says that nothing changed")
        assertEquals(FirstRunStep.DuressPassword.route, route(), "the step does not leave")
        assertEquals(0, vault.failureCountForTesting(), "no try is counted")

        keys.hardwareAuthRequired = false
        assertTheNextTryClears(WRITE_DECLINED_NOTICE)
        awaitUntil { route() == FirstRunStep.DeviceProtection.route }
        assertEquals(FirstRunStep.DeviceProtection.route, route(), "the next try sets the Duress Password")
    }

    @Test
    fun theNextTryClearsTheSameAsLumioMessage() {
        openVault()
        show(start = FirstRunStep.Duress, open = FirstRunStep.DuressPassword)
        type(APP, APP)
        clickOf(FirstRunPasswordCopy.Duress.button)()
        awaitUntil { showing(SAME_AS_LUMIO) }
        assertEquals(true, showing(SAME_AS_LUMIO), "the Lumio password is refused")

        assertTheNextTryClears(SAME_AS_LUMIO)
        awaitUntil { showing(SAME_AS_LUMIO) }
        assertEquals(true, showing(SAME_AS_LUMIO), "the same password is refused again")
    }

    /** Presses the Duress Password button again and holds the set while it runs: [message] of the try before is gone. */
    private fun assertTheNextTryClears(message: String) {
        val latch = CountDownLatch(1)
        hold = latch
        clickOf(FirstRunPasswordCopy.Duress.button)()
        settle()
        assertEquals(false, showing(message), "the next try clears the message while it runs")
        hold = null
        latch.countDown()
    }

    private fun openVault() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
    }

    private fun showing(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Opens [open] above [start] in the real first-run graph. */
    private fun show(start: FirstRunStep, open: FirstRunStep) {
        compose.setContent {
            ClearAirTheme {
                nav = rememberNavController()
                NavHost(navController = nav, startDestination = LenslyRoute.HIDDEN) {
                    navigation(startDestination = start.route, route = LenslyRoute.HIDDEN) {
                        firstRunRoutes(nav, gate, PairDraft(), home = LumioRoute.HOME)
                        lumioComposable(LumioRoute.HOME) { Text("Home") }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(open.route) }
        compose.waitForIdle()
        assertEquals(open.route, route())
    }

    private fun type(password: String, repeat: String) {
        compose.typeInField(0, password)
        compose.typeInField(1, repeat)
        settle()
    }

    private fun clickOf(text: String): () -> Boolean =
        checkNotNull(compose.onNode(hasText(text) and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.OnClick].action)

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
