package app.lumio

import android.app.KeyguardManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.navigation.ReturnToCameraWhenBackgrounded
import app.lensly.ui.navigation.UndoStaleHiddenMoves
import app.lensly.ui.navigation.hiddenArea
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.config.AutoLock
import app.lumio.data.config.LockSettings
import app.lumio.ui.firstrun.FirstRunPasswordCopy
import app.lumio.ui.firstrun.FirstRunStep
import app.lumio.ui.gate.ClearAirGateLook
import app.lumio.ui.kit.typeInField
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * Lumio's first run creates the vault and unlocks it right after. An unlock that a declined prompt, a lock or a locked device ends is routed
 * as at the unlock page, and the created vault stays usable (#4348).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w720dp-h1600dp-port-mdpi")
class FirstRunDeclinedPromptTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = FakeClock()
    private val memory = MemoryKeystore()
    private var creations = 0
    private var onKeyBeforeTheVault: () -> Unit = {}
    private var onKeyAfterCreation: () -> Unit = {}
    private val keys = object : VaultKeys by memory {
        override fun createHardwareKey(): SecretKey {
            creations++
            return memory.createHardwareKey()
        }

        override fun hardwareKey(): SecretKey {
            if (vault.exists()) onKeyAfterCreation() else onKeyBeforeTheVault()
            return memory.hardwareKey()
        }
    }
    private val vault: Vault by lazy { Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KDF, authorize = { false }) }
    /** The gate closed a session that it did not keep. */
    @Volatile
    private var released = false
    private val gate: VaultGate by lazy { testVaultGate(vault, purge = { released = true }) }
    private lateinit var nav: NavHostController

    @Test
    fun aDeclinedPromptAfterCreationOpensTheUnlockPageThatSaysTheTryCounts() {
        onKeyAfterCreation = { memory.hardwareAuthRequired = true }

        createFromTheFirstPage()
        awaitUntil { left() && showing(DEVICE_CHECK_NOTICE) }

        assertEquals(GateRoutes.UNLOCK, route())
        assertTrue(showing(DEVICE_CHECK_NOTICE), "the page says that the screen lock was not confirmed and that the try counts")
        assertEquals(1, vault.failureCountForTesting(), "the declined try stays counted, once")

        onKeyAfterCreation = {}
        memory.hardwareAuthRequired = false
        // The counted try started a Failure Delay, which ends before the next try.
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        ShadowSystemClock.advanceBy(Duration.ofMillis(FailureDelay.MAX_CAP_MS))
        compose.mainClock.advanceTimeBy(2_000)
        typeAtTheGate(APP)
        awaitUntil { route() == HOME }

        assertEquals(HOME, route(), "the vault that was created opens with its password")
        assertNotNull(gate.openSession())
        assertEquals(1, creations, "no second vault was made")
    }

    @Test
    fun aLockDuringTheUnlockAfterCreationOpensTheUnlockPageWithNoNotice() {
        onKeyAfterCreation = { gate.lock() }

        createFromTheFirstPage()
        awaitUntil { left() }

        assertEquals(GateRoutes.UNLOCK, route())
        assertFalse(showing(DEVICE_CHECK_NOTICE), "nothing was counted")
        assertEquals(1, creations)
    }

    @Test
    fun aStopDuringCreationKeepsTheNewVaultLocked() {
        val creating = CountDownLatch(1)
        val hold = CountDownLatch(1)
        onKeyBeforeTheVault = {
            creating.countDown()
            hold.await(60, TimeUnit.SECONDS)
        }

        createFromTheFirstPage()
        awaitUntil { creating.count == 0L }
        assertEquals(0L, creating.count, "the vault is being created")
        // A stopped app draws no frames, so the screen that was left stays until the app is resumed.
        compose.mainClock.autoAdvance = false
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(LenslyRoute.CAMERA, route())
        hold.countDown()
        val deadline = System.currentTimeMillis() + 30_000
        while (!released && gate.openSession() == null && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue(vault.exists(), "the vault was created")
        assertNull(gate.openSession(), "the new vault stays locked")

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.mainClock.autoAdvance = true
        awaitUntil { route() == LenslyRoute.CAMERA }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        awaitUntil { route() != LenslyRoute.CAMERA && route() != GateRoutes.GATE }

        assertEquals(GateRoutes.UNLOCK, route(), "the App Password is asked for")
        assertEquals(1, creations)
    }

    @Test
    fun aStopDuringCreationWithTheDeviceCheckNeededAgainCountsNoTry() {
        val creating = CountDownLatch(1)
        val hold = CountDownLatch(1)
        onKeyBeforeTheVault = {
            creating.countDown()
            hold.await(60, TimeUnit.SECONDS)
        }
        onKeyAfterCreation = { memory.hardwareAuthRequired = true }

        createFromTheFirstPage()
        awaitUntil { creating.count == 0L }
        assertEquals(0L, creating.count, "the vault is being created")
        val work = ViewModelProvider.create(nav.getBackStackEntry(CREATE).viewModelStore, object : ViewModelProvider.Factory {})
            .get(PasswordWork::class)
        // A stopped app draws no frames, so the screen that was left stays until the app is resumed.
        compose.mainClock.autoAdvance = false
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        hold.countDown()
        val deadline = System.currentTimeMillis() + 30_000
        while (work.ended == null && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }

        assertEquals(GateOutcome.Cancelled, work.ended?.value, "a lock during creation cancels the unlock without a try")
        assertTrue(vault.exists(), "the vault was created")
        assertNull(gate.openSession(), "the new vault stays locked")
        assertEquals(0, vault.failureCountForTesting(), "no try is counted")
        assertEquals(0L, runBlocking { gate.waitRemainingMs() }, "no Failure Delay starts")

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.mainClock.autoAdvance = true
        awaitUntil { route() == LenslyRoute.CAMERA }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        awaitUntil { route() != LenslyRoute.CAMERA && route() != GateRoutes.GATE }

        assertEquals(GateRoutes.UNLOCK, route(), "the App Password is asked for")
        assertFalse(showing(DEVICE_CHECK_NOTICE), "no declined device check is announced")
        assertEquals(1, creations)
    }

    @Test
    fun aDeviceLockedAfterCreationShowsTheDeviceLockedPage() {
        onKeyAfterCreation = { throw VaultDeviceLockedException() }

        createFromTheFirstPage()
        awaitUntil { left() }

        assertEquals(GateRoutes.DEVICE_LOCKED, route())
        assertTrue(vault.exists(), "the vault that was created stays")
    }

    @Test
    fun aDeviceLockedDuringCreationShowsTheDeviceLockedPage() {
        onKeyBeforeTheVault = { throw VaultDeviceLockedException() }

        createFromTheFirstPage()
        awaitUntil { left() }

        assertEquals(GateRoutes.DEVICE_LOCKED, route())
        assertFalse(vault.exists())
    }

    @Test
    fun aDeclinedPromptDuringCreationKeepsTheStepWithNoVault() {
        onKeyBeforeTheVault = { memory.hardwareAuthRequired = true }

        createFromTheFirstPage()
        val work = ViewModelProvider.create(nav.getBackStackEntry(CREATE).viewModelStore, object : ViewModelProvider.Factory {})
            .get(PasswordWork::class)
        awaitUntil { creations == 1 && !work.busy }

        assertEquals(CREATE, route())
        assertTrue(work.password.isEmpty() && work.repeat.isEmpty(), "the owner types the password again")
        assertFalse(vault.exists())
    }

    private fun createFromTheFirstPage() {
        shadowOf(compose.activity.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        compose.setContent {
            ClearAirTheme {
                val controller = rememberNavController()
                nav = controller
                ReturnToCameraWhenBackgrounded(controller, gate, LockSettings(AutoLock.IMMEDIATELY).policy)
                UndoStaleHiddenMoves(controller, gate)
                NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                    composable(LenslyRoute.CAMERA) {}
                    hiddenArea(
                        controller,
                        gate,
                        home = HOME,
                        appName = "Lumio",
                        newVault = FirstRunStep.CreatePassword.route,
                        gateLook = ClearAirGateLook,
                    ) {
                        firstRunRoutes(controller, gate, PairDraft(), home = HOME)
                        composable(HOME) {}
                    }
                }
            }
        }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        awaitUntil { route() == CREATE }
        compose.typeInField(0, APP)
        compose.typeInField(1, APP)
        compose.waitForIdle()
        compose.onNode(hasText(FirstRunPasswordCopy.Create.button) and hasClickAction()).performClick()
    }

    /** The App Password step has ended and another page is open. */
    private fun left(): Boolean = route() != CREATE

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun typeAtTheGate(password: String) {
        // The keyboard shows one layer at a time, so a password is typed in the letters and digits of the first layer.
        password.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
    }

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    /** Idles the UI until [done] holds; gives up quietly after 30 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            Snapshot.sendApplyNotifications()
            compose.waitForIdle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private companion object {
        val CREATE = FirstRunStep.CreatePassword.route
        const val HOME = "test-home"
        const val APP = "q7zk2mxv9pw4tb"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
