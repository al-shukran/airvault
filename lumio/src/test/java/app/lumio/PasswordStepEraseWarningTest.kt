package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.components.typeOnKeyboard
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.config.AutoLock
import app.lumio.ui.kit.lumioComposable
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every Settings check of the App Password counts a wrong try toward the erase, so each one warns of the tries left in the gate's words (#3657).
 * Each page is opened through Lumio's real routes, so a route that stops reading the vault's count fails here: Change Password, Set Duress
 * Password, the Auto-Lock dialog of the Security page, Device Protection and the Hidden Entry Gesture change. The two password steps also read the
 * count again after a wrong try made through them.
 */
@RunWith(RobolectricTestRunner::class)
class PasswordStepEraseWarningTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), keys, clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1)) }
    private val gate by lazy { testVaultGate(vault) }
    private lateinit var nav: NavHostController

    @Test
    fun deviceProtectionWarnsOfTheLastTry() {
        oneTryLeft()
        show(LumioRoute.DEVICE_PROTECTION_ENABLE)
        assertWarned()
    }

    @Test
    fun theEntryGestureChangeWarnsOfTheLastTry() {
        oneTryLeft()
        show(LumioRoute.entryGestureChange(EntryGesture.PINCH_TRIPLE_TAP))
        assertWarned()
    }

    @Test
    fun changePasswordWarnsOfTheLastTry() {
        oneTryLeft()
        show(LumioRoute.CHANGE_PASSWORD)
        assertWarned()
    }

    @Test
    fun setDuressPasswordWarnsOfTheLastTry() {
        oneTryLeft()
        show(LumioRoute.DURESS_PASSWORD)
        assertWarned()
    }

    @Test
    fun theAutoLockDialogWarnsOfTheLastTry() {
        oneTryLeft()
        show(LumioRoute.SETTINGS_SECURITY)
        compose.onAllNodesWithText("Auto-Lock")[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(AutoLock.AFTER_ONE_HOUR.label)[0].performClick()
        compose.waitForIdle()
        assertWarned()
    }

    @Test
    fun deviceProtectionCountsTheWrongTryJustMade() {
        noWrongTryYet()
        show(LumioRoute.DEVICE_PROTECTION_ENABLE)
        assertTheWarningFollowsAWrongTry()
    }

    @Test
    fun theEntryGestureChangeCountsTheWrongTryJustMade() {
        noWrongTryYet()
        show(LumioRoute.entryGestureChange(EntryGesture.PINCH_TRIPLE_TAP))
        assertTheWarningFollowsAWrongTry()
    }

    @Test
    fun deviceProtectionStaysAfterACancelledDeviceCheck() {
        noWrongTryYet()
        show(LumioRoute.DEVICE_PROTECTION_ENABLE)
        assertStaysAfterACancelledDeviceCheck()
    }

    @Test
    fun theEntryGestureChangeStaysAfterACancelledDeviceCheck() {
        noWrongTryYet()
        show(LumioRoute.entryGestureChange(EntryGesture.PINCH_TRIPLE_TAP))
        assertStaysAfterACancelledDeviceCheck()
    }

    /**
     * The right password with the phone's own check cancelled (the vault's authorize answers false): the step stays, says so beside the tries left,
     * and the vault stays open (#4324).
     */
    private fun assertStaysAfterACancelledDeviceCheck() {
        awaitUntil { compose.onAllNodes(hasContentDescription("Done")).fetchSemanticsNodes().isNotEmpty() }
        val route = nav.currentDestination?.route
        keys.hardwareAuthRequired = true
        compose.typeOnKeyboard(APP)
        compose.onAllNodes(hasContentDescription("Done"))[0].performSemanticsAction(SemanticsActions.OnClick)
        awaitUntil { showing(DEVICE_CHECK_NOTICE) && showing(TWO_TRIES) }
        assertTrue(showing(DEVICE_CHECK_NOTICE), "the step says that the device check did not pass")
        assertTrue(showing(TWO_TRIES), "the notice does not hide the tries left")
        assertEquals(route, nav.currentDestination?.route, "the step does not leave")
        assertNotNull(gate.openSession(), "the vault stays open")
    }

    /** The step opens with no wrong try made, so it shows no warning; then a wrong password is typed on its keyboard and sent with Done. */
    private fun assertTheWarningFollowsAWrongTry() {
        awaitUntil { compose.onAllNodes(hasContentDescription("Done")).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(showing(ERASED), "no warning before the first wrong try")
        compose.typeOnKeyboard(WRONG)
        compose.onAllNodes(hasContentDescription("Done"))[0].performSemanticsAction(SemanticsActions.OnClick)
        awaitUntil { showing(TWO_TRIES) }
        assertTrue(showing(TWO_TRIES), "after a wrong try the step warns of the two tries left, not the count it read when it opened")
    }

    private fun assertWarned() {
        awaitUntil { showing(LAST_TRY) }
        assertTrue(showing(LAST_TRY), "the step warns that the next wrong try erases Lumio")
    }

    /** Opens the vault, sets the fewest wrong tries before the erase, and makes all of them but the last. */
    private fun oneTryLeft() = runBlocking {
        noWrongTryYet()
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(UnlockResult.Rejected, vault.verify(WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
    }

    /** Opens the vault and sets the fewest wrong tries before the erase, with no wrong try made yet. */
    private fun noWrongTryYet() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
    }

    /** Opens [route] above a home screen in Lumio's real Settings routes. */
    private fun show(route: String) {
        val lockChoices = LockSettingsState((RuntimeEnvironment.getApplication() as LumioApp).lockSettings)
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    nav = rememberNavController()
                    NavHost(navController = nav, startDestination = LenslyRoute.HIDDEN) {
                        navigation(startDestination = HOME, route = LenslyRoute.HIDDEN) {
                            lumioComposable(HOME) { Text("Home") }
                            deviceProtectionRoutes(nav, gate, NetworkSelection())
                            entryGestureRoutes(nav, gate, NetworkSelection())
                            changePasswordRoutes(nav, gate, NetworkSelection())
                            duressPasswordRoutes(nav, gate, NetworkSelection())
                            settingsPageRoutes(nav, gate, NetworkSelection(), listVersion = 0, onChanged = {}, lockChoices = lockChoices, onLock = {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(route) }
        compose.waitForIdle()
    }

    private fun showing(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Idles the UI until [done] holds; gives up quietly after 10 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            Snapshot.sendApplyNotifications()
            compose.waitForIdle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private companion object {
        const val HOME = "home"
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrong"
        const val LAST_TRY = "1 try left before Lumio is erased"
        const val TWO_TRIES = "2 tries left before Lumio is erased"
        const val ERASED = "before Lumio is erased"
    }
}
