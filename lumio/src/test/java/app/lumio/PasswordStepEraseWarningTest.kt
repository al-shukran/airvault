package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.config.AutoLock
import app.lumio.ui.kit.KEYBOARD_FIELD_TAG
import app.lumio.ui.kit.lumioComposable
import app.lumio.ui.kit.typeInField
import app.lumio.ui.settings.PasswordFormCopy
import app.lumio.ui.settings.WRONG_CURRENT_PASSWORD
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
 * count again after a wrong try made through them. A try made during the Failure Delay shows the remaining wait on each page, the same for a wrong,
 * an App and a Duress Password, and no page calls it wrong (#4339).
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

    @Test
    fun deviceProtectionShowsTheWaitForEveryPassword() {
        noWrongTryYet()
        show(LumioRoute.DEVICE_PROTECTION_ENABLE)
        assertTheWaitShowsForEveryPassword(tryOnce = ::submitStep)
    }

    @Test
    fun theEntryGestureChangeShowsTheWaitForEveryPassword() {
        noWrongTryYet()
        show(LumioRoute.entryGestureChange(EntryGesture.PINCH_TRIPLE_TAP))
        assertTheWaitShowsForEveryPassword(tryOnce = ::submitStep)
    }

    @Test
    fun changePasswordShowsTheWaitForEveryPassword() {
        noWrongTryYet()
        show(LumioRoute.CHANGE_PASSWORD)
        typeTheNewPassword()
        assertTheWaitShowsForEveryPassword(WRONG_CURRENT_PASSWORD) { submitPage(PasswordFormCopy.Change.button, it) }
    }

    @Test
    fun setDuressPasswordShowsTheWaitForEveryPassword() {
        noWrongTryYet()
        show(LumioRoute.DURESS_PASSWORD)
        typeTheNewPassword()
        assertTheWaitShowsForEveryPassword(WRONG_CURRENT_PASSWORD) { submitPage(PasswordFormCopy.Duress.button, it) }
    }

    @Test
    fun theAutoLockDialogShowsTheWaitForEveryPassword() {
        noWrongTryYet()
        show(LumioRoute.SETTINGS_SECURITY)
        compose.onAllNodesWithText("Auto-Lock")[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(AutoLock.AFTER_ONE_HOUR.label)[0].performClick()
        compose.waitForIdle()
        assertTheWaitShowsForEveryPassword(WRONG_CURRENT_PASSWORD) {
            compose.typeOnKeyboard(it)
            compose.onNodeWithText("Change").performClick()
        }
    }

    /** The first wrong password is judged: the page shows [wrong], when it has words for that. Each password tried during the delay shows the wait. */
    private fun assertTheWaitShowsForEveryPassword(wrong: String? = null, tryOnce: (String) -> Unit) {
        runBlocking { assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, null, DURESS.toCharArray(), DURESS.toCharArray())) }
        val route = nav.currentDestination?.route
        tryOnce(WRONG)
        awaitUntil { showing(TWO_TRIES) && (wrong == null || showing(wrong)) }
        assertTrue(showing(TWO_TRIES), "the first wrong password is judged and counted")
        if (wrong != null) assertTrue(showing(wrong), "a password that was judged wrong is called wrong")
        assertFalse(showing("Next try in"), "the wait shows only after a try made during it")

        // The first delay is 10 s. A second passes before each try, so each one shows a wait of its own.
        listOf(WRONG, APP, DURESS).forEachIndexed { made, password ->
            clock.advance(1_000)
            val wait = "Next try in ${9 - made} s"
            tryOnce(password)
            awaitUntil { showing(wait) && spoken(wait) }
            assertTrue(showing(wait), "the page shows the wait still to run")
            assertTrue(spoken(wait), "a screen reader hears the wait")
            assertFalse(spoken(REFUSED_ANNOUNCEMENT), "no refusal is announced for a password that was not checked")
            assertFalse(showing(WRONG_CURRENT_PASSWORD), "a password that was not checked is not called wrong")
            assertTrue(showing(TWO_TRIES), "the wait does not hide the tries left, and no try is counted")
            assertEquals(route, nav.currentDestination?.route, "the page does not leave")
            assertNotNull(gate.openSession(), "the vault stays open")
        }
    }

    private fun submitStep(password: String) {
        awaitUntil { compose.onAllNodes(hasContentDescription("Done")).fetchSemanticsNodes().isNotEmpty() }
        compose.typeOnKeyboard(password)
        compose.onAllNodes(hasContentDescription("Done"))[0].performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun typeTheNewPassword() {
        compose.typeInField(1, NEW)
        compose.typeInField(2, NEW)
    }

    /** Types [password] over what the current-password field holds, since the page keeps it after a wrong and a delayed try. */
    private fun submitPage(button: String, password: String) {
        compose.onAllNodesWithTag(KEYBOARD_FIELD_TAG)[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        repeat(DURESS.length + APP.length) {
            compose.onAllNodes(hasContentDescription("Backspace"))[0].performSemanticsAction(SemanticsActions.OnClick)
        }
        compose.typeInField(0, password)
        compose.onNode(hasText(button) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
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

    private fun spoken(text: String): Boolean = compose.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()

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
        const val DURESS = "m4rd8ykq2nv6hx"
        const val NEW = "Hj3kP9wQz!Lm6Tn2Ysd"
        const val LAST_TRY = "1 try left before Lumio is erased"
        const val TWO_TRIES = "2 tries left before Lumio is erased"
        const val ERASED = "before Lumio is erased"
    }
}
