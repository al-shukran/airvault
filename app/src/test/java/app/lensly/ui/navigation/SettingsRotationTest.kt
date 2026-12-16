package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navigation
import app.lensly.app.SettingsStore
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.vault.Argon2Kdf
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
import app.lensly.ui.settings.FailureCapChoice
import app.lensly.ui.theme.LumenTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A configuration change (rotation) while Failure Limits or Proxy Policy checks the App Password does not drop the outcome: the recreated
 * screen still shows that the check runs, and the outcome is routed when it ends (#3608). StateRestorationTester recreates the composition as a
 * rotation does, with the same back stack entries and their view models. The check runs off the main thread and is held by the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class SettingsRotationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = FakeClock()

    // While set, every password stretch waits for it, so the check stays running until the test releases it.
    @Volatile
    private var hold: CountDownLatch? = null
    private val stretches = AtomicInteger()

    // While set, every password stretch fails as a vault that cannot be read.
    @Volatile
    private var unreadable = false
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester

    @Before
    fun setUp() {
        vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KDF, argon2 = { password, salt, params ->
            stretches.incrementAndGet()
            hold?.await(10, TimeUnit.SECONDS)
            if (unreadable) throw VaultException("test: the vault cannot be read")
            Argon2Kdf.derive(password, salt, params)
        })
        gate = testVaultGate(vault)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
        }
    }

    @Test
    fun aRotationDuringTheLastWrongFailureLimitsTryStillLeavesAfterTheErase() {
        oneTryLeft()
        show(FAILURE_CAP)
        chooseShortestWait()

        submitHeld(WRONG)
        rotate()
        assertTrue(showing(CHECKING), "the recreated screen shows that the check still runs")

        release()
        awaitUntil { route() == CAMERA }
        assertEquals(CAMERA, route(), "the erase by the last wrong try leaves the hidden area after the rotation")
        assertFalse(vault.exists(), "the vault was erased")
    }

    /** A wrong try first returns to the password step; then a right try held across a rotation saves the limits and returns (#3608). */
    @Test
    fun aRotationDuringARightFailureLimitsTryStillSavesAndReturns() {
        show(FAILURE_CAP)
        chooseShortestWait()

        WRONG.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { !showing(CHECKING) }
        assertEquals(FAILURE_CAP, route(), "a wrong password stays on the screen")
        assertFalse(showing(CHECKING), "a wrong password returns to the password step")
        compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).assertExists()
        clock.advance(FailureDelay.MAX_CAP_MS + 1)

        submitHeld(APP)
        rotate()
        assertTrue(showing(CHECKING), "the recreated screen shows that the check still runs")
        release()
        awaitUntil { route() == SETTINGS }
        assertEquals(SETTINGS, route(), "the saved limits return to Settings after the rotation")
        assertEquals(FailureCapChoice.TEN_SECONDS.capMs, runBlocking { gate.failureDelayCapMs() })
    }

    @Test
    fun aRotationDuringAnUnreadableFailureLimitsCheckStillShowsUnavailable() {
        show(FAILURE_CAP)
        chooseShortestWait()

        unreadable = true
        submitHeld(APP)
        rotate()
        release()
        awaitUntil { route() == HiddenRoute.UNAVAILABLE }
        assertEquals(HiddenRoute.UNAVAILABLE, route(), "a vault that cannot be read shows the unavailable screen after the rotation")
    }

    @Test
    fun aRotationDuringTheLastWrongProxyPolicyTryStillLeavesAfterTheErase() {
        oneTryLeft()
        show(PROXY_POLICY)
        choosePolicy()

        submitHeld(WRONG)
        rotate()
        assertTrue(showing(CHECKING), "the recreated screen shows that the check still runs")

        release()
        awaitUntil { route() == CAMERA }
        assertEquals(CAMERA, route(), "the erase by the last wrong try leaves the hidden area after the rotation")
        assertFalse(vault.exists(), "the vault was erased")
    }

    @Test
    fun aRotationDuringARightProxyPolicyTryStillSavesAndReturns() {
        show(PROXY_POLICY)
        choosePolicy()

        submitHeld(APP)
        rotate()
        release()
        awaitUntil { route() == SETTINGS }
        assertEquals(SETTINGS, route(), "the saved policy returns to Settings after the rotation")
        assertEquals(ProxyPolicy.REFUSE_ALL_PROXIES, SettingsStore(gate.openSession()!!).load().proxyPolicy)
    }

    @Test
    fun aWrongProxyPolicyPasswordIsAnnouncedAndTheNextCheckClearsIt() {
        show(PROXY_POLICY)
        choosePolicy()

        WRONG.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { !showing(CHECKING) }
        compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).assertExists()
        clock.advance(FailureDelay.MAX_CAP_MS + 1)

        submitHeld(WRONG)
        compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).assertDoesNotExist()
        release()
    }

    /** Sets the fewest wrong tries before the erase, and makes all of them but the last. */
    private fun oneTryLeft() = runBlocking {
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(UnlockResult.Rejected, vault.verify(WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
    }

    private fun choosePolicy() {
        awaitUntil { showing("Refuse All Proxies") }
        compose.onNodeWithText("Refuse All Proxies").performClick()
        pressContinue()
    }

    /** Chooses the shortest wait of Failure Limits and continues to the App Password. A slider is off until its saved value is read. */
    private fun chooseShortestWait() {
        awaitEnabled(hasContentDescription("Erase After"))
        awaitEnabled(hasContentDescription("Longest Wait")).performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        pressContinue()
    }

    /** Taps Continue once it is enabled: until the saved value is read it is disabled and a tap does nothing. */
    private fun pressContinue() {
        awaitEnabled(hasText("Continue")).performClick()
        settle()
    }

    private fun awaitEnabled(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        val enabled = matcher and isEnabled()
        awaitUntil { compose.onAllNodes(enabled).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(enabled)
    }

    /** Opens [screen] above Settings in a hidden graph. Its routes navigate with the controller of the composition that made them. */
    private fun show(screen: String) {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            LumenTheme {
                val controller = rememberNavController()
                nav = controller
                NavHost(navController = controller, startDestination = CAMERA) {
                    composable(CAMERA) {}
                    navigation(startDestination = SETTINGS, route = LenslyRoute.HIDDEN) {
                        composable(SETTINGS) {}
                        composable(HiddenRoute.GATE) {}
                        composable(HiddenRoute.UNAVAILABLE) {}
                        composable(FAILURE_CAP) { FailureCapRoute(controller, gate) }
                        composable(PROXY_POLICY) { ProxyPolicyRoute(controller, gate) }
                    }
                }
            }
        }
        compose.runOnIdle {
            nav.navigate(LenslyRoute.HIDDEN)
            nav.navigate(screen)
        }
        settle()
        assertEquals(screen, route())
    }

    /** Types [password] and presses Done, with every stretch held, and waits until the check is held in a stretch. */
    private fun submitHeld(password: String) {
        password.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        val started = stretches.get()
        hold = CountDownLatch(1)
        compose.onNodeWithContentDescription("Done").performClick()
        awaitUntil { stretches.get() > started }
        assertTrue(showing(CHECKING), "the password is being checked")
    }

    private fun release() {
        hold?.countDown()
        hold = null
    }

    /** Recreates the composition from its saved state, as a rotation recreates the activity. */
    private fun rotate() {
        val before = route()
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(before, route(), "the rotation keeps the screen")
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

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
        const val CAMERA = LenslyRoute.CAMERA
        const val SETTINGS = "test-settings"
        const val FAILURE_CAP = "test-failure-cap"
        const val PROXY_POLICY = "test-proxy-policy"
        const val APP = "q7zk2mxv9pw4tb"
        const val WRONG = "wrong"
        const val CHECKING = "Checking"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
