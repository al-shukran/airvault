package app.lensly.ui.navigation

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.StateRestorationTester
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
import app.lensly.app.SessionReads
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.components.typeOnKeyboard
import app.lensly.ui.theme.CoverTheme
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The way back from the system file picker of the catalog import, through Lensly's own hidden graph. The picker's stop keeps the vault open, so the
 * App Password stands before every hidden screen on each way back, and the picked file is read only once it was right.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port-mdpi")
class PickerReturnTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1)) }
    private val file: Uri = Uri.parse("content://files/package")
    private var reads = 0
    private var host by mutableIntStateOf(0)
    private lateinit var restoration: StateRestorationTester
    private lateinit var nav: NavHostController
    private lateinit var gate: VaultGate

    @Before
    fun showLensly() {
        PickerStop.reset()
        gate = testVaultGate(vault) { SessionReads(it) }
        runBlocking { assertEquals(CreateResult.Created, vault.create(APP.toCharArray())) }
        shadowOf(compose.activity.contentResolver).registerInputStreamSupplier(file) {
            reads++
            ByteArrayInputStream(ByteArray(64))
        }
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            // A new key is a new activity: nothing of the one before it is restored.
            key(host) {
                CoverTheme {
                    val controller = rememberNavController()
                    nav = controller
                    // The wiring of CoverNavHost around the app's own hidden graph. The camera is empty: its preview needs a device's Keystore.
                    ReturnToCameraWhenBackgrounded(controller, gate)
                    UndoStaleHiddenMoves(controller, gate)
                    val touches = InactivityLock(controller, gate)
                    Box(Modifier.fillMaxSize().then(touches)) {
                        CompositionLocalProvider(LocalVaultLock provides { leaveHidden(controller, gate) }) {
                            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                                composable(LenslyRoute.CAMERA) {}
                                hiddenGraph(controller, gate)
                            }
                        }
                    }
                }
            }
        }
        openTheImport()
    }

    @After
    fun lockVault() {
        gate.lock()
        PickerStop.reset()
    }

    @Test
    fun aCancelledPickerComesBackToTheAppPassword() {
        choose()
        comeBack(picked = null)

        assertAsked()
        enter(APP)
        awaitUntil { showing(CHOOSE) }
        assertEquals(HiddenRoute.CATALOG, route(), "the right password goes back to the import")
        assertNotNull(gate.openSession())
        assertEquals(0, reads)
    }

    @Test
    fun aPickedFileIsReadOnlyAfterTheAppPassword() {
        choose()
        comeBack(picked = file)

        assertAsked()
        assertEquals(0, reads, "no file is read before the password")
        enter(APP)
        awaitUntil { reads > 0 && route() == HiddenRoute.CATALOG }
        assertEquals(HiddenRoute.CATALOG, route())
        assertEquals(1, reads, "the picked file is read once")
    }

    /** Two pickers would stack, and the cancel of the lower one would come after the file of the upper one. */
    @Test
    fun aDoubleTapOpensOnePickerAndItsFileIsRead() {
        choose()
        choose()
        assertEquals(1, PickerStop.openCount)
        comeBack(picked = file)
        assertNull(shadowOf(compose.activity).nextStartedActivity, "one picker opens")

        assertAsked()
        enter(APP)
        awaitUntil { reads > 0 && route() == HiddenRoute.CATALOG }
        assertEquals(1, reads)

        // The guard ends with the picker: the next tap opens one again.
        awaitUntil { showing(CHOOSE) }
        choose()
        assertNotNull(shadowOf(compose.activity).nextStartedActivity)
    }

    @Test
    fun aWrongPasswordStaysAndReadsNothing() {
        choose()
        comeBack(picked = file)
        assertAsked()

        enter(WRONG)
        awaitUntil { !showing("Checking") }

        assertAsked()
        assertEquals(0, reads)
        assertNotNull(gate.openSession(), "a wrong try is counted, as at every App Password step, and the step stays")
    }

    @Test
    fun backLocks() {
        choose()
        comeBack(picked = file)
        assertAsked()

        // The first Back hides the keyboard, as at every App Password step.
        repeat(2) {
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            settle()
        }

        assertLockedOnTheCamera()
    }

    @Test
    fun theLeaveAfterThePickerLocks() {
        choose()
        comeBack(picked = null)
        assertAsked()

        compose.runOnIdle { event(Lifecycle.Event.ON_STOP) }

        assertLockedOnTheCamera()
    }

    /** The activity is destroyed while the picker is open, so the recreated one gets the result. */
    @Test
    fun aRecreatedActivityAsksBeforeItReadsThePickedFile() {
        choose()
        compose.runOnIdle { event(Lifecycle.Event.ON_STOP) }
        settle()
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            event(Lifecycle.Event.ON_START)
            deliver(file)
            event(Lifecycle.Event.ON_RESUME)
        }

        assertAsked()
        assertEquals(0, reads)
        assertEquals(0, PickerStop.openCount, "the launch is over once the app shows, so no idle countdown waits for it")
        enter(APP)
        awaitUntil { reads > 0 }
        assertEquals(1, reads)
        assertEquals(HiddenRoute.CATALOG, route())
    }

    @Test
    fun aRotationOnTheStepKeepsIt() {
        choose()
        comeBack(picked = file)
        assertAsked()

        restoration.emulateSavedInstanceStateRestore()

        assertAsked()
        assertEquals(0, reads)
    }

    /** A second activity of the app starts on the camera. The vault that the picker left open locks, so its entry asks as after any lock. */
    @Test
    fun aNewActivityStartsLocked() {
        choose()
        compose.runOnIdle { event(Lifecycle.Event.ON_STOP) }
        settle()

        compose.runOnIdle { host++ }

        assertLockedOnTheCamera()
    }

    @Test
    fun noScreenThatWritesOpensBeforeThePassword() {
        for (route in listOf(HiddenRoute.ADDRESS_BOOK, HiddenRoute.addressBookAdd(""), HiddenRoute.WALLET_START, HiddenRoute.HOME)) {
            choose()
            comeBack(picked = null)
            assertAsked()

            compose.runOnIdle { nav.navigate(route) }

            assertLockedOnTheCamera()
            openTheImport()
        }
    }

    /** Unlocks the vault and opens the import from Home. */
    private fun openTheImport() {
        runBlocking { assertTrue(gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())) }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        awaitUntil { route() == HiddenRoute.HOME }
        compose.runOnIdle { nav.navigate(HiddenRoute.CATALOG) }
        awaitUntil { showing(CHOOSE) }
    }

    private fun choose() {
        compose.onNodeWithText(CHOOSE).performClick()
        settle()
    }

    /** Leaves for the picker and comes back. The app composes nothing while it is stopped, so no frame passes in between. */
    private fun comeBack(picked: Uri?) {
        compose.runOnIdle {
            event(Lifecycle.Event.ON_STOP)
            event(Lifecycle.Event.ON_START)
            deliver(picked)
            event(Lifecycle.Event.ON_RESUME)
        }
        settle()
    }

    private fun deliver(picked: Uri?) {
        val shadow = shadowOf(compose.activity)
        val asked = shadow.nextStartedActivity
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.action)
        shadow.receiveResult(asked, if (picked == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, picked?.let { Intent().setData(it) })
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
        assertFalse(showing(CHOOSE), "the import does not show behind it")
    }

    private fun assertLockedOnTheCamera() {
        awaitUntil { route() == LenslyRoute.CAMERA }
        assertEquals(LenslyRoute.CAMERA, route())
        assertNull(gate.openSession())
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
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrong"
        const val CHOOSE = "Choose File"
        const val PROMPT = "Enter your Application Password to continue."
    }
}
