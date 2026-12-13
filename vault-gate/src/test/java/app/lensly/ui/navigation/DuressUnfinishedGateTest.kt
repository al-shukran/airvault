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
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var nav: NavHostController

    @Before
    fun setUp() {
        val memory = MemoryKeystore()
        val keys = object : VaultKeys by memory {
            override fun failureMacKey(seq: Long): SecretKey? =
                if (deviceLocked) throw VaultDeviceLockedException() else memory.failureMacKey(seq)
        }
        vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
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
        compose.setContent {
            nav = rememberNavController()
            NavHost(navController = nav, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenArea(nav, gate, home = HOME, appName = "Test") { composable(HOME) {} }
            }
        }
        compose.runOnUiThread { nav.navigate(LenslyRoute.HIDDEN) }
        waitFor { route() == GateRoutes.UNLOCK }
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
