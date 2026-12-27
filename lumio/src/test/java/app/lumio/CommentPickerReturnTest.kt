package app.lumio

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.components.typeOnKeyboard
import app.lensly.ui.navigation.InactivityLock
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.navigation.PickerStop
import app.lensly.ui.navigation.ReturnToCameraWhenBackgrounded
import app.lensly.ui.navigation.UndoStaleHiddenMoves
import app.lensly.ui.navigation.hiddenArea
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.config.AutoLock
import app.lumio.data.config.LockSettings
import app.lumio.ui.gate.ClearAirGateLook
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The way back from the file pickers of the comment backup. With Auto-Lock at Immediately, the App Password stands before every hidden screen and
 * before the file is used. With the default choice, nothing is asked. The test's vault is not the app's, so a file that is used gives the notice
 * that Lumio is locked, which is how the tests see that it was used.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h914dp-port-mdpi")
class CommentPickerReturnTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val idleClock = FakeClock()
    private lateinit var nav: NavHostController
    private lateinit var gate: VaultGate

    @After
    fun lockVault() {
        gate.lock()
        PickerStop.reset()
    }

    @Test
    fun immediately_anExportAsksForTheAppPasswordFirst() {
        show(AutoLock.IMMEDIATELY)
        assertAsksBeforeTheFileIsUsed(EXPORT, Intent.ACTION_CREATE_DOCUMENT, EXPORT_USED)
    }

    @Test
    fun immediately_anImportAsksForTheAppPasswordFirst() {
        show(AutoLock.IMMEDIATELY)
        assertAsksBeforeTheFileIsUsed(IMPORT, Intent.ACTION_OPEN_DOCUMENT, IMPORT_USED)
    }

    @Test
    fun immediately_aCancelledPickerAsksForTheAppPassword() {
        show(AutoLock.IMMEDIATELY)
        useThePicker(IMPORT, Intent.ACTION_OPEN_DOCUMENT, picked = null)

        assertAsked()
        enter(APP)
        awaitUntil { showing(IMPORT) }
        assertEquals(PAGE, route())
        assertFalse(showing(IMPORT_USED))
    }

    @Test
    fun immediately_backLocks() {
        show(AutoLock.IMMEDIATELY)
        useThePicker(IMPORT, Intent.ACTION_OPEN_DOCUMENT, picked = FILE)
        assertAsked()

        // The first Back hides the keyboard, as at every App Password step.
        repeat(2) {
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            settle()
        }

        awaitUntil { route() == LenslyRoute.CAMERA }
        assertEquals(LenslyRoute.CAMERA, route())
        assertNull(gate.openSession())
    }

    @Test
    fun byDefault_aPickedFileIsUsedAtOnce() {
        show(LockSettings().autoLock)
        useThePicker(IMPORT, Intent.ACTION_OPEN_DOCUMENT, picked = FILE)

        awaitUntil { showing(IMPORT_USED) }
        assertTrue(showing(IMPORT_USED))
        assertFalse(showing(PROMPT), "the default choice does not lock on a leave, so it asks nothing")
        assertEquals(PAGE, route())
    }

    /** One picker at a time, whichever row is tapped: a second one would stack over the first. */
    @Test
    fun byDefault_aSecondTapOpensNoSecondPicker() {
        show(LockSettings().autoLock)
        compose.onNodeWithText(IMPORT).performClick()
        compose.onNodeWithText(EXPORT).performClick()
        useThePicker(IMPORT, Intent.ACTION_OPEN_DOCUMENT, picked = FILE)

        assertNull(shadowOf(compose.activity).nextStartedActivity, "one picker opens")
        assertEquals(0, PickerStop.openCount)
        awaitUntil { showing(IMPORT_USED) }
        assertTrue(showing(IMPORT_USED), "the picked file is used")
    }

    /** With the app still in view beside the picker, a tap can open a second one. The cancel of the first then follows the file of the second. */
    @Test
    fun byDefault_aCancelAfterAPickedFileDoesNotDropIt() {
        show(LockSettings().autoLock)
        compose.onNodeWithText(IMPORT).performClick()
        settle()
        compose.runOnIdle {
            event(Lifecycle.Event.ON_STOP)
            event(Lifecycle.Event.ON_START)
            event(Lifecycle.Event.ON_RESUME)
        }
        compose.onNodeWithText(IMPORT).performClick()
        settle()
        compose.runOnIdle {
            val shadow = shadowOf(compose.activity)
            val asked = shadow.nextStartedActivity
            shadow.receiveResult(asked, Activity.RESULT_OK, Intent().setData(FILE))
            shadow.receiveResult(asked, Activity.RESULT_CANCELED, null)
        }

        awaitUntil { showing(IMPORT_USED) }
        assertTrue(showing(IMPORT_USED), "the picked file is used")
    }

    /** #4325: an open picker pauses the idle time, so one that opens after the deadline would keep a session that is already due to lock. */
    @Test
    fun byDefault_aTapAfterTheIdleDeadlineLocksAndOpensNoPicker() {
        show(LockSettings().autoLock)
        idleClock.advance(LockSettings().policy.idleTimeoutMs)
        compose.onNodeWithText(IMPORT).performClick()
        settle()

        assertNull(shadowOf(compose.activity).nextStartedActivity, "no picker opens")
        assertEquals(0, PickerStop.openCount)
        assertNull(gate.openSession())
    }

    /** #4365: a launch whose result never arrives is over once the app shows again, so the chosen Auto-Lock time runs from there. */
    @Test
    fun byDefault_aPickerWithoutAResultLocksAfterTheChosenTimeOnceTheAppShows() {
        show(LockSettings().autoLock)
        compose.onNodeWithText(IMPORT).performClick()
        settle()
        assertNotNull(shadowOf(compose.activity).nextStartedActivity, "the picker opens")
        compose.runOnIdle {
            event(Lifecycle.Event.ON_STOP)
            event(Lifecycle.Event.ON_START)
            event(Lifecycle.Event.ON_RESUME)
        }
        settle()

        compose.mainClock.advanceTimeBy(LockSettings().policy.idleTimeoutMs - 60_000L)
        settle()
        assertEquals(PAGE, route(), "the vault stays open before the chosen time")
        assertNotNull(gate.openSession())
        compose.mainClock.advanceTimeBy(2 * 60_000L)
        settle()
        assertEquals(LenslyRoute.CAMERA, route(), "the camera cover shows after the chosen time")
        assertNull(gate.openSession())
    }

    private fun assertAsksBeforeTheFileIsUsed(row: String, action: String, used: String) {
        useThePicker(row, action, picked = FILE)

        assertAsked()
        assertFalse(showing(row), "the page does not show behind the step")
        assertNotNull(gate.openSession())
        enter(WRONG)
        awaitUntil { !showing("Checking") }
        assertAsked()
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        enter(APP)
        awaitUntil { showing(used) }
        assertTrue(showing(used), "the file is used after the right password")
        assertEquals(PAGE, route())
    }

    /** Lumio's lock wiring and gate around the comment backup, with [choice] as the Auto-Lock choice, and the vault open. */
    private fun show(choice: AutoLock) {
        PickerStop.reset()
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val policy = LockSettings(choice).policy
        gate = testVaultGate(vault, idlePolicy = { policy }, clock = idleClock)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            assertTrue(gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch()))
        }
        compose.setContent {
            val controller = rememberNavController()
            nav = controller
            ReturnToCameraWhenBackgrounded(controller, gate, policy)
            UndoStaleHiddenMoves(controller, gate)
            InactivityLock(controller, gate, policy)
            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenArea(controller, gate, home = PAGE, appName = "Lumio", gateLook = ClearAirGateLook) {
                    composable(PAGE) { LumenTheme { ClearAirTheme { Column { CommentBackupRoute(gate) } } } }
                }
            }
        }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        awaitUntil { showing(EXPORT) }
    }

    /** Opens the picker of [row] and comes back with [picked]. The app composes nothing while it is stopped, so no frame passes in between. */
    private fun useThePicker(row: String, action: String, picked: Uri?) {
        compose.onNodeWithText(row).performClick()
        settle()
        compose.runOnIdle {
            event(Lifecycle.Event.ON_STOP)
            event(Lifecycle.Event.ON_START)
            val shadow = shadowOf(compose.activity)
            val asked = shadow.nextStartedActivity
            assertEquals(action, asked.action)
            shadow.receiveResult(asked, if (picked == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, picked?.let { Intent().setData(it) })
            event(Lifecycle.Event.ON_RESUME)
        }
        settle()
    }

    private fun event(event: Lifecycle.Event) = (compose.activity.lifecycle as LifecycleRegistry).handleLifecycleEvent(event)

    private fun enter(password: String) {
        compose.typeOnKeyboard(password)
        compose.onNodeWithContentDescription("Done").performClick()
        settle()
    }

    private fun assertAsked() {
        awaitUntil { showing(PROMPT) }
        assertTrue(showing(PROMPT), "the App Password is asked")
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
        val FILE: Uri = Uri.parse("content://files/comments")
        const val PAGE = "comments"
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrong"
        const val EXPORT = "Export Comments"
        const val IMPORT = "Import Comments"
        const val EXPORT_USED = "Unlock Lumio to export the comments."
        const val IMPORT_USED = "Unlock Lumio to import the comments."
        const val PROMPT = "Enter your Application Password to continue."
    }
}
