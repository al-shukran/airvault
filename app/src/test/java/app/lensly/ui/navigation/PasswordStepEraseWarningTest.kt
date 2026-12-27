package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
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
import app.lensly.ui.theme.CoverTheme
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every Lensly step that checks the App Password counts a wrong try toward the erase, so each one warns of the tries left in the gate's words
 * before the last allowed try (#3701): Delete Wallet, Wipe, Remove Duress Password, Account Export, Pair Wallet, Proxy Policy, the Hidden Entry
 * Gesture change, Change Password and Set Duress Password. Each step is opened through Lensly's real hidden graph, so a route that stops reading
 * the vault's count fails here. Each password route also reads the count again after a wrong try made through it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port-mdpi")
class PasswordStepEraseWarningTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1)) }
    private val gate: VaultGate by lazy { testVaultGate(vault) { SessionReads(it) } }
    private lateinit var walletId: String
    private lateinit var nav: NavHostController

    @After
    fun lockVault() {
        gate.lock()
    }

    @Test
    fun deleteWalletWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.deleteWallet(walletId))
        assertWarned()
    }

    @Test
    fun wipeWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.WIPE)
        assertWarned()
    }

    @Test
    fun removeDuressPasswordWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.DURESS_REMOVE)
        assertWarned()
    }

    @Test
    fun accountExportWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.exportAccounts(walletId, listOf(0)))
        assertWarned()
    }

    @Test
    fun pairWalletWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.PAIR)
        click(LUMIO_OPTION)
        click("Show Code")
        assertWarned()
    }

    @Test
    fun proxyPolicyWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.PROXY_POLICY)
        click("Refuse All Proxies")
        click("Continue")
        assertWarned()
    }

    @Test
    fun theEntryGestureChangeWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.entryGestureChange(EntryGesture.entries.last { it != EntryGesture.DEFAULT }))
        assertWarned()
    }

    @Test
    fun changePasswordWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.CHANGE_PASSWORD)
        assertWarned()
    }

    @Test
    fun setDuressPasswordWarnsOfTheLastTry() {
        oneTryLeft()
        show(HiddenRoute.DURESS)
        assertWarned()
    }

    @Test
    fun aWrongTryThroughDeleteWalletReadsTheCountAgain() {
        noWrongTryYet()
        show(HiddenRoute.deleteWallet(walletId))
        assertCountReadAgainAfterAWrongTry()
    }

    @Test
    fun aWrongTryThroughAccountExportReadsTheCountAgain() {
        noWrongTryYet()
        show(HiddenRoute.exportAccounts(walletId, listOf(0)))
        assertCountReadAgainAfterAWrongTry()
    }

    @Test
    fun aWrongTryThroughPairWalletReadsTheCountAgain() {
        noWrongTryYet()
        show(HiddenRoute.PAIR)
        click(LUMIO_OPTION)
        click("Show Code")
        assertCountReadAgainAfterAWrongTry()
    }

    @Test
    fun aWrongTryThroughProxyPolicyReadsTheCountAgain() {
        noWrongTryYet()
        show(HiddenRoute.PROXY_POLICY)
        click("Refuse All Proxies")
        click("Continue")
        assertCountReadAgainAfterAWrongTry()
    }

    @Test
    fun aWrongTryThroughTheEntryGestureChangeReadsTheCountAgain() {
        noWrongTryYet()
        show(HiddenRoute.entryGestureChange(EntryGesture.entries.last { it != EntryGesture.DEFAULT }))
        assertCountReadAgainAfterAWrongTry()
    }

    @Test
    fun aWrongTryThroughChangePasswordReadsTheCountAgain() {
        noWrongTryYet()
        show(HiddenRoute.CHANGE_PASSWORD)
        assertCountReadAgainAfterAWrongTry()
    }

    /**
     * Makes one wrong try through the step on screen and checks that it then warns of the two tries left: the count is read again after
     * the check, not only when the step opened, so the warning never overstates the tries left.
     */
    private fun assertCountReadAgainAfterAWrongTry() {
        awaitUntil { compose.onAllNodes(hasContentDescription("Done")).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(showing(ERASED), "no warning before the first wrong try")
        WRONG.forEach { c -> compose.onAllNodes(hasContentDescription(c.toString()))[0].performClick() }
        compose.onAllNodes(hasContentDescription("Done"))[0].performSemanticsAction(SemanticsActions.OnClick)
        awaitUntil { showing(TWO_TRIES) }
        assertTrue(showing(TWO_TRIES), "after a wrong try the step warns of the two tries left, not the count it read when it opened")
    }

    private fun assertWarned() {
        awaitUntil { showing(LAST_TRY) }
        assertTrue(showing(LAST_TRY), "the step warns that the next wrong try erases the vault")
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

    /** Opens the vault with one wallet and sets the fewest wrong tries before the erase, with no wrong try made yet. */
    private fun noWrongTryYet() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        val session = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
        assertTrue(gate.adopt(session, gate.unlockEpoch()))
        val store = WalletStore(session)
        walletId = store.create(name = "Seed wallet", deviceGenerated = false, words = List(23) { "abandon" } + "art", passphrase = null, nowMs = 1L)
        store.installAll(walletId)
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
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

    /** Taps [text] once it is enabled: Continue is off until the saved setting is read, and a tap before that does nothing. */
    private fun click(text: String) {
        val target = hasText(text, ignoreCase = true) and isEnabled()
        awaitUntil { compose.onAllNodes(target).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(target)[0].performClick()
        compose.waitForIdle()
    }

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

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
        const val WRONG = "wrong"
        const val LUMIO_OPTION = "LUMIO (AIRVAULT COMPANION)"
        const val LAST_TRY = "1 try left before this vault is erased"
        const val TWO_TRIES = "2 tries left before this vault is erased"
        const val ERASED = "before this vault is erased"
    }
}
