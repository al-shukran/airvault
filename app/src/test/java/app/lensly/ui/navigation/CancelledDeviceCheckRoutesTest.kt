package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.SessionReads
import app.lensly.app.VaultGate
import app.lensly.app.WalletStore
import app.lensly.app.installAll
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
import app.lensly.ui.gate.WRITE_DECLINED_NOTICE
import app.lensly.ui.settings.ChangeOutcome
import app.lensly.ui.theme.CoverTheme
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every Lensly step that checks the App Password runs the phone's own check. When the owner cancels it, the step stays, says that the screen lock
 * was not confirmed and that the try counts, and keeps the warning of the tries left. It never leaves for the unavailable notice, and the vault
 * stays open (#4324). Each step is opened through Lensly's real hidden graph, and the password typed is the right one, so a step that took a
 * cancelled check as accepted would move on and fail here. A try made during the Failure Delay that follows shows the remaining wait, the same for a
 * wrong, an App and a Duress Password, and is not announced as refused (#4339). A prompt declined at the write of a new password keeps the step too, and counts no try (#4341). The check before a signature is in SignFlowTest and ConfirmPasswordWarningTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CancelledDeviceCheckRoutesTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    // Lazy, because the rule creates the temporary folder only after the test instance is built. Its authorize answers false: every prompt is cancelled.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1)) }
    private val gate: VaultGate by lazy { testVaultGate(vault) { SessionReads(it) } }
    private lateinit var walletId: String
    private lateinit var nav: NavHostController

    @After
    fun lockVault() {
        gate.lock()
    }

    @Test
    fun showSecretAsksAgain() = assertAsksAgain { show(HiddenRoute.showSecret(walletId)) }

    @Test
    fun deleteWalletAsksAgain() = assertAsksAgain { show(HiddenRoute.deleteWallet(walletId)) }

    @Test
    fun wipeAsksAgain() = assertAsksAgain { show(HiddenRoute.WIPE) }

    @Test
    fun removeDuressPasswordAsksAgain() = assertAsksAgain { show(HiddenRoute.DURESS_REMOVE) }

    @Test
    fun setDuressPasswordAsksAgain() = assertAsksAgain { show(HiddenRoute.DURESS) }

    @Test
    fun changePasswordAsksAgain() = assertAsksAgain { show(HiddenRoute.CHANGE_PASSWORD) }

    @Test
    fun accountExportAsksAgain() = assertAsksAgain { show(HiddenRoute.exportAccounts(walletId, listOf(0))) }

    @Test
    fun theEntryGestureChangeAsksAgain() =
        assertAsksAgain { show(HiddenRoute.entryGestureChange(EntryGesture.entries.last { it != EntryGesture.DEFAULT })) }

    @Test
    fun pairWalletAsksAgain() = assertAsksAgain {
        show(HiddenRoute.PAIR)
        click("LUMIO (AIRVAULT COMPANION)")
        click("Show Code")
    }

    @Test
    fun proxyPolicyAsksAgain() = assertAsksAgain {
        show(HiddenRoute.PROXY_POLICY)
        click("Refuse All Proxies")
        click("Continue")
    }

    @Test
    fun theFailureLimitsAskAgain() = assertAsksAgain {
        show(HiddenRoute.FAILURE_CAP)
        val slider = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)
        awaitUntil { compose.onAllNodes(slider).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(slider)[0].performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        compose.waitForIdle()
        click("Continue")
    }

    @Test
    fun changePasswordStaysOnItsLastStepWhenTheWriteIsDeclined() {
        openVault()
        assertStaysAfterADeclinedWrite(HiddenRoute.CHANGE_PASSWORD, opensSide = 0)
        assertEquals(UnlockResult.Rejected, unlock(APP), "the change made by the next try replaced the old password")
    }

    @Test
    fun setDuressPasswordStaysOnItsLastStepWhenTheWriteIsDeclined() {
        openVault()
        assertEquals(ChangeOutcome.Changed, runBlocking { setDuressWith(gate, EARLIER.toCharArray()) })
        assertStaysAfterADeclinedWrite(HiddenRoute.DURESS, opensSide = 1)
    }

    /**
     * The password check passes, and the owner then cancels the prompt of the write itself. The last step stays with its own notice, no password
     * changes, the vault stays open and no try is counted (#4341). The new password typed again then makes the change, and opens vault [opensSide].
     */
    private fun assertStaysAfterADeclinedWrite(route: String, opensSide: Int) {
        show(route)
        awaitUntil { keyboardUp() }
        submit(APP)
        awaitUntil { showing("Step 2 of 3") }
        submit(NEW)
        awaitUntil { showing("Step 3 of 3") }
        val keyFile = VaultLayout(File(tmp.root, "vault")).vaultKey
        val before = keyFile.readBytes()
        keys.hardwareAuthRequired = true

        submit(NEW)
        awaitUntil { showing(WRITE_DECLINED_NOTICE) }

        assertTrue(showing(WRITE_DECLINED_NOTICE), "the step says that nothing changed")
        assertEquals(1, linesOf(WRITE_DECLINED_NOTICE), "the notice fits one line of a 360 dp phone")
        assertTrue(showing("Step 3 of 3") && keyboardUp(), "the step still asks for the new password")
        assertEquals(route, nav.currentDestination?.route, "the step does not leave")
        assertContentEquals(before, keyFile.readBytes(), "no password changed")
        assertNotNull(gate.openSession(), "the vault stays open")
        assertEquals(0, vault.failureCountForTesting(), "no try is counted")

        submit(WRONG)
        awaitUntil { showing("The two passwords do not match") }
        assertTrue(showing("The two passwords do not match"), "the next try is checked")

        // The mismatch hides the notice, and typing clears the mismatch, so the notice would show again here if the try had kept it.
        keys.hardwareAuthRequired = false
        compose.typeOnKeyboard(NEW)
        assertFalse(showing("The two passwords do not match"), "typing clears the mismatch")
        assertFalse(showing(WRITE_DECLINED_NOTICE), "the next try cleared the notice")
        done()
        awaitUntil { showing("Complete") }
        assertTrue(showing("Complete"), "the new password typed again makes the change")
        gate.lock()
        assertEquals(opensSide, (unlock(NEW) as UnlockResult.Unlocked).session.also { it.close() }.side)
    }

    private fun unlock(password: String): UnlockResult {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return runBlocking { vault.unlock(password.toCharArray()) }
    }

    /**
     * [open] opens the step. A cancelled check of the right password stays on it with its notice. Each password tried during the delay then shows the
     * wait. After it a cancelled check of the Duress Password looks as the first one did, and a wrong password clears the notice.
     */
    private fun assertAsksAgain(open: () -> Unit) {
        openVault()
        assertEquals(ChangeOutcome.Changed, runBlocking { setDuressWith(gate, EARLIER.toCharArray()) })
        open()
        awaitUntil { keyboardUp() }
        val route = nav.currentDestination?.route
        keys.hardwareAuthRequired = true

        assertCancelledCheckStays(APP, count = 1, THREE_TRIES, route)

        // The first delay is 10 s. A second passes before each try, so each one shows a wait of its own.
        listOf(WRONG, APP, EARLIER).forEachIndexed { made, password ->
            clock.advance(1_000)
            val wait = "Next try in ${9 - made} s"
            submit(password)
            awaitUntil { showing(wait) && spoken(wait) }

            assertTrue(showing(wait), "the step shows the wait still to run")
            assertTrue(spoken(wait), "a screen reader hears the wait")
            assertFalse(spoken(REFUSED_ANNOUNCEMENT), "no refusal is announced for a password that was not checked")
            assertFalse(showing(DEVICE_CHECK_NOTICE), "the wait takes the notice's place")
            assertTrue(showing(THREE_TRIES), "the wait does not hide the tries left before the erase")
            assertEquals(1, linesOf(wait), "the wait fits one line of a 360 dp phone")
            assertTrue(keyboardUp(), "the step still asks for the password")
            assertEquals(route, nav.currentDestination?.route, "the step does not leave")
            assertEquals(1, vault.failureCountForTesting(), "no try is counted")
        }

        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertCancelledCheckStays(EARLIER, count = 2, TWO_TRIES, route)

        keys.hardwareAuthRequired = false
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        submit(WRONG)
        awaitUntil { showing(LAST_TRY) }

        assertTrue(showing(LAST_TRY), "the step takes the next try")
        assertFalse(showing(DEVICE_CHECK_NOTICE), "the next try clears the notice")
    }

    /** The owner cancels the device check of [password]: the step stays with its notice, and the try is counted, the [count]th. */
    private fun assertCancelledCheckStays(password: String, count: Int, triesLeft: String, route: String?) {
        submit(password)
        awaitUntil { showing(DEVICE_CHECK_NOTICE) && showing(triesLeft) }

        assertTrue(showing(DEVICE_CHECK_NOTICE), "the step says that the device check did not pass and that the try counts")
        assertTrue(showing(triesLeft), "the notice does not hide the tries left before the erase")
        assertFalse(showing("Next try in"), "the notice takes the wait's place")
        assertTrue(keyboardUp(), "the step still asks for the password")
        assertEquals(route, nav.currentDestination?.route, "the step does not leave")
        assertNotNull(gate.openSession(), "the vault stays open")
        assertEquals(count, vault.failureCountForTesting(), "the try is counted")
        assertEquals(1, linesOf(DEVICE_CHECK_NOTICE), "the notice fits one line of a 360 dp phone")
    }

    /** Opens the vault with one wallet, and sets four wrong tries before the erase, so one counted try already warns. */
    private fun openVault() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        val session = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
        assertTrue(gate.adopt(session, gate.unlockEpoch()))
        val store = WalletStore(session)
        walletId = store.create(name = "Seed wallet", deviceGenerated = false, words = List(23) { "abandon" } + "art", passphrase = null, nowMs = 1L)
        store.installAll(walletId)
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER + 1))
    }

    /** Opens [route] in Lensly's real hidden graph. */
    private fun show(route: String) {
        compose.setContent {
            CoverTheme {
                nav = rememberNavController()
                val controller = remember { nav }
                NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                    composable(LenslyRoute.CAMERA) {}
                    hiddenGraph(controller, gate)
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(route) }
        compose.waitForIdle()
    }

    private fun submit(password: String) {
        compose.typeOnKeyboard(password)
        done()
    }

    private fun done() {
        compose.onAllNodes(hasContentDescription("Done"))[0].performSemanticsAction(SemanticsActions.OnClick)
    }

    /** Taps [text] once it is enabled: Continue is off until the saved setting is read, and a tap before that does nothing. */
    private fun click(text: String) {
        val target = hasText(text, ignoreCase = true) and isEnabled()
        awaitUntil { compose.onAllNodes(target).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(target)[0].performClick()
        compose.waitForIdle()
    }

    private fun keyboardUp(): Boolean = compose.onAllNodes(hasContentDescription("Done")).fetchSemanticsNodes().isNotEmpty()

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    private fun spoken(text: String): Boolean = compose.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()

    private fun linesOf(text: String): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onAllNodesWithText(text, ignoreCase = true)[0].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().lineCount
    }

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
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val NEW = "Hj3!kP9wQz#Lm6Tn2Ysd"
        const val EARLIER = "Rk5!Wm8#Xc2@Lp7Vb4Q"
        const val WRONG = "wrong"
        const val THREE_TRIES = "3 tries left before this vault is erased"
        const val TWO_TRIES = "2 tries left before this vault is erased"
        const val LAST_TRY = "1 try left before this vault is erased"
    }
}
