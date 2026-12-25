package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.gate.DURESS_UNFINISHED_MESSAGE
import java.io.File
import java.io.IOException
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A lock that cuts a failed Duress setup short of dropping its decoy is stated at the next unlock, and nothing is erased (#3820). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class DuressUnfinishedGateTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Volatile
    private var deviceLocked = false
    /** Saves of the failure state still allowed before the Keystore refuses one. Null refuses none. */
    private var savesAllowed: Int? = null
    private var deleteKeysFails = false
    private val clock = FakeClock()
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var nav: NavHostController

    @Before
    fun setUp() {
        val memory = MemoryKeystore()
        val keys = object : VaultKeys by memory {
            override fun failureMacKey(seq: Long): SecretKey? =
                if (deviceLocked) throw VaultDeviceLockedException() else memory.failureMacKey(seq)

            override fun createFailureMacKey(seq: Long): SecretKey {
                savesAllowed?.let {
                    if (it <= 0) throw VaultException("The Keystore refused the key.")
                    savesAllowed = it - 1
                }
                return memory.createFailureMacKey(seq)
            }

            override fun deleteAll() {
                if (deleteKeysFails) throw VaultException("The keys could not be deleted.")
                memory.deleteAll()
            }
        }
        vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        gate = testVaultGate(vault)
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    @Test
    fun theNextUnlockSaysThatTheDuressPasswordMayBeSet() {
        cutSetupShort()
        assertTrue(vault.exists(), "nothing is erased")

        showUnlockPage()
        unlock(APP)

        waitFor { route() == GateRoutes.DURESS_UNFINISHED }
        compose.onNodeWithText(DURESS_UNFINISHED_MESSAGE).assertExists()
        compose.onNodeWithText("Close").performClick()
        waitFor { route() == HOME }
        assertFalse(gate.duressUnfinished, "read once")
        assertTrue(vault.exists())
    }

    /** The slot was kept, so the Duress Password opens the decoy, which says nothing of it. */
    @Test
    fun aDuressUnlockClearsIt() {
        cutSetupShort()

        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session.close()

        assertFalse(gate.duressUnfinished)
    }

    @Test
    fun aLaterSetupThatFinishesOrARemovalClearsIt() {
        for (redo in listOf<suspend (VaultSession) -> Unit>(
            { assertEquals(DuressResult.Enabled, vault.setDuress(it, DURESS.toCharArray()) { decoy -> decoy.createWallet() }) },
            { vault.removeDuress(it) },
        )) {
            cutSetupShort()
            val session = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session
            runBlocking { redo(session) }
            session.close()
            assertFalse(gate.duressUnfinished)
        }
    }

    @Test
    fun theDuressPasswordAtTheUnlockPageShowsNoNotice() {
        cutSetupShort()

        showUnlockPage()
        unlock(DURESS)

        waitFor { route() == HOME }
        compose.onNodeWithText(DURESS_UNFINISHED_MESSAGE).assertDoesNotExist()
        assertFalse(gate.duressUnfinished)
    }

    @Test
    fun aGateEntryWithAnOpenSessionShowsTheNotice() {
        cutSetupShort()
        openIntoTheGate()

        showHiddenArea()

        waitFor { route() == GateRoutes.DURESS_UNFINISHED }
    }

    @Test
    fun systemBackOnTheNoticeLocksAndKeepsIt() {
        cutSetupShort()
        openIntoTheGate()
        showHiddenArea()
        waitFor { route() == GateRoutes.DURESS_UNFINISHED }

        systemBack()

        waitFor { route() == LenslyRoute.CAMERA }
        assertNull(gate.openSession())
        assertTrue(gate.duressUnfinished)
    }

    @Test
    fun systemBackOnAnUnavailablePageLocks() {
        openIntoTheGate()
        showHiddenArea()
        waitFor { route() == HOME }
        compose.runOnUiThread { nav.openHidden(GateRoutes.UNAVAILABLE) }
        waitFor { route() == GateRoutes.UNAVAILABLE }

        systemBack()

        waitFor { route() == LenslyRoute.CAMERA }
        assertNull(gate.openSession())
    }

    /** A check of the App Password refuses the Duress Password, and a promotion that commits nothing opens nothing: both keep the fact. */
    @Test
    fun aDuressPasswordThatOpensNothingKeepsIt() {
        cutSetupShort()

        assertEquals(UnlockResult.Rejected, runBlocking { vault.verify(DURESS.toCharArray()) })
        assertTrue(gate.duressUnfinished)

        // Past the Failure Delay, the counted try is saved; the save that names the promoted key file is refused.
        clock.advance(24 * 60 * 60 * 1000L)
        savesAllowed = 1
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(DURESS.toCharArray()) })
        assertTrue(gate.duressUnfinished)
    }

    @Test
    fun anEraseThatThrowsClearsIt() {
        cutSetupShort()
        deleteKeysFails = true

        assertFailsWith<VaultException> { runBlocking { vault.wipe() } }

        assertFalse(vault.exists())
        assertFalse(gate.duressUnfinished)
    }

    /** A lock before the decoy's commit, or one whose drop still succeeds, reads as a lock and leaves no notice. */
    @Test
    fun aLockDuringASetupThatLeavesNoSlotReadsAsALock() {
        val session = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session
        val lock: (VaultSession) -> Unit = { throw VaultDeviceLockedException() }

        assertFailsWith<VaultDeviceLockedException> {
            runBlocking { vault.setDuress(session, DURESS.toCharArray(), lock) }
        }
        assertFailsWith<VaultDeviceLockedException> {
            runBlocking { vault.setDuress(session, DURESS.toCharArray(), { it.createWallet() }, lock) }
        }

        session.close()
        assertFalse(gate.duressUnfinished)
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(DURESS.toCharArray()) })
    }

    private fun openIntoTheGate() {
        val session = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session
        gate.adopt(session, gate.unlockEpoch())
    }

    private fun systemBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun cutSetupShort() {
        val session = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session
        assertFailsWith<VaultDeviceLockedException> {
            runBlocking {
                vault.setDuress(session, DURESS.toCharArray(), { it.createWallet() }) {
                    deviceLocked = true
                    throw IOException("the decoy's records cannot be written")
                }
            }
        }
        deviceLocked = false
        session.close()
        assertTrue(gate.duressUnfinished)
    }

    private fun showUnlockPage() {
        showHiddenArea()
        waitFor { route() == GateRoutes.UNLOCK }
    }

    private fun showHiddenArea() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(navController = nav, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenArea(nav, gate, home = HOME, appName = "Test") { composable(HOME) {} }
            }
        }
        compose.runOnUiThread { nav.navigate(LenslyRoute.HIDDEN) }
    }

    private fun unlock(password: String) {
        password.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun waitFor(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            Snapshot.sendApplyNotifications()
            compose.waitForIdle()
            if (done()) return
            Thread.sleep(5)
        }
        assertTrue(done(), "timed out on ${route()}")
    }

    private companion object {
        const val HOME = "test-home"
        const val APP = "q7zk2mxv9pw4tb"
        const val DURESS = "h3kp9ds6fg1lm8qz"
    }
}
