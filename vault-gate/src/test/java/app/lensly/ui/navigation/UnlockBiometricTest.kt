package app.lensly.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.GateBiometric
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.Argon2Kdf
import app.lensly.core.vault.BiometricCrypto
import app.lensly.core.vault.BiometricUnlock
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.WrappedKey
import app.lensly.core.vault.testBiometricUnlock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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

/**
 * The unlock page and biometric unlock (issue #783). The page never opens the biometric prompt by itself, so someone who forces the owner
 * to unlock cannot see that biometric unlock is on. Done with nothing typed opens it, and does nothing when biometric unlock is off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-port-mdpi")
class UnlockBiometricTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // The v2 rule resumes the gate's coroutines on the main thread, as the app does.
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var unlock: BiometricUnlock
    private val biometric = CountingBiometric()
    @Volatile
    private var deviceLocked = false
    private lateinit var nav: NavHostController

    // While set, keeping an opened session waits for it, so the adoption stays running until the test releases it.
    @Volatile
    private var holdAdopt: CountDownLatch? = null
    private val adopting = CountDownLatch(1)

    // While set, every password stretch waits for it, so a password unlock stays running until the test releases it.
    @Volatile
    private var holdStretch: CountDownLatch? = null

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        val memory = MemoryKeystore()
        val keys = object : VaultKeys by memory {
            override fun headerMac(message: ByteArray): ByteArray =
                if (deviceLocked) throw VaultDeviceLockedException() else memory.headerMac(message)
        }
        vault = Vault(layout, keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1), argon2 = { password, salt, params ->
            holdStretch?.await(10, TimeUnit.SECONDS)
            Argon2Kdf.derive(password, salt, params)
        })
        assertEquals(CreateResult.Created, runBlocking { vault.create(PASSWORD.toCharArray()) })
        unlock = testBiometricUnlock(File(layout.root, BiometricUnlock.BLOB_FILE_NAME), biometric)
        gate = testVaultGate(vault, attach = {
            holdAdopt?.let {
                adopting.countDown()
                it.await(10, TimeUnit.SECONDS)
            }
            null
        })
    }

    private fun turnBiometricOn() {
        val session = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(PASSWORD.toCharArray()) }).session
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        // Turning it on opens the seal once, to prove it works. The unlock prompts that the tests count start from here.
        biometric.prompts = 0
    }

    private fun showUnlockPage(biometricUnlock: BiometricUnlock? = unlock, restoration: StateRestorationTester? = null) {
        val gateBiometric = biometricUnlock?.let { GateBiometric(it) }
        val content = @Composable {
            nav = rememberNavController()
            NavHost(navController = nav, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenArea(nav, gate, home = HOME, appName = "Test", biometric = gateBiometric) { composable(HOME) {} }
            }
        }
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
        compose.runOnUiThread { nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true } }
        compose.waitUntil(timeoutMillis = 5_000) { route() == GateRoutes.UNLOCK }
        compose.waitForIdle()
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    /** Waits for [done]. The work of the screen writes its outcome outside a composition, so each check first sends the writes on. */
    private fun waitFor(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            Snapshot.sendApplyNotifications()
            compose.waitForIdle()
            if (done()) return
            Thread.sleep(5)
        }
        assertTrue(done(), "the screen did not get there in 5 s")
    }

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theUnlockPageDoesNotOpenTheBiometricPromptByItself() {
        turnBiometricOn()

        showUnlockPage()

        assertEquals(0, biometric.prompts)
        assertEquals(GateRoutes.UNLOCK, route())
        assertNull(gate.openSession())
    }

    @Test
    fun doneWithNothingTypedOpensThePromptAndAPassOpensTheRealVault() {
        turnBiometricOn()
        showUnlockPage()

        compose.onNodeWithContentDescription("Done").performClick()
        waitFor { route() == HOME }

        assertEquals(1, biometric.prompts)
        assertEquals(0, assertNotNull(gate.openSession()).side)
    }

    /** A rotation while the session of a passed prompt is adopted still opens home (#3608). */
    @Test
    fun aRotationWhileTheBiometricSessionIsAdoptedStillOpensHome() {
        turnBiometricOn()
        val restoration = StateRestorationTester(compose)
        showUnlockPage(restoration = restoration)
        holdAdopt = CountDownLatch(1)

        compose.onNodeWithContentDescription("Done").performClick()
        waitFor { adopting.count == 0L }
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(GateRoutes.UNLOCK, route(), "the rotation keeps the screen")
        holdAdopt?.countDown()
        holdAdopt = null

        waitFor { route() == HOME }
        assertEquals(1, biometric.prompts)
        assertNotNull(gate.openSession())
    }

    /** A second Done in the frame a password unlock starts is held: it never opens the biometric prompt (#3608). */
    @Test
    fun aSecondDoneInTheFrameTheUnlockStartsOpensNoPrompt() {
        turnBiometricOn()
        showUnlockPage()
        compose.onNodeWithContentDescription("a").performClick()
        val done = compose.onNodeWithContentDescription("Done").fetchSemanticsNode()
        val press = assertNotNull(done.config.getOrNull(SemanticsActions.OnClick)?.action, "Done takes a click")

        holdStretch = CountDownLatch(1)

        // Both presses land before the screen is composed again.
        compose.runOnUiThread { repeat(2) { press() } }
        waitFor { showing("Unlocking") }
        assertEquals(0, biometric.prompts, "the second Done opened the biometric prompt")
        holdStretch?.countDown()
        holdStretch = null
        waitFor { !showing("Unlocking") }

        assertEquals(0, biometric.prompts, "the second Done opened the biometric prompt")
        assertEquals(GateRoutes.UNLOCK, route())
        assertNull(gate.openSession())
    }

    @Test
    fun aCancelledPromptLeavesTheUnlockPage() {
        turnBiometricOn()
        biometric.passes = false
        showUnlockPage()

        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { biometric.prompts == 1 }
        compose.waitForIdle()

        assertEquals(GateRoutes.UNLOCK, route())
        assertNull(gate.openSession())
    }

    /** #3812: a passed prompt on a locked device is not left silent: the page names the way out, and biometric unlock stays on. */
    @Test
    fun aPassedPromptOnALockedDeviceShowsTheDeviceLockedPage() {
        turnBiometricOn()
        showUnlockPage()
        deviceLocked = true

        compose.onNodeWithContentDescription("Done").performClick()
        waitFor { route() == GateRoutes.DEVICE_LOCKED }

        assertTrue(showing(DEVICE_LOCKED_DETAIL))
        assertTrue(unlock.isOn())
        assertNull(gate.openSession())
    }

    @Test
    fun doneWithNothingTypedDoesNothingWhileBiometricUnlockIsOff() {
        showUnlockPage()

        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitForIdle()

        assertEquals(0, biometric.prompts)
        assertEquals(GateRoutes.UNLOCK, route())
        assertNull(gate.openSession())
    }

    @Test
    fun doneWithNothingTypedDoesNothingOnTheLenslyPathWithNoBiometricUnlock() {
        turnBiometricOn()
        showUnlockPage(biometricUnlock = null)

        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitForIdle()

        assertEquals(0, biometric.prompts)
        assertEquals(GateRoutes.UNLOCK, route())
        assertNull(gate.openSession())
    }

    @Test
    fun aFailedBiometricTurnsBiometricUnlockOffAndCountsNoStrike() {
        turnBiometricOn()
        biometric.fails = true
        showUnlockPage()
        val triesBefore = runBlocking { vault.triesBeforeErase() }

        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { !unlock.isOn() }
        compose.waitForIdle()

        assertEquals(GateRoutes.UNLOCK, route())
        assertNull(gate.openSession())
        assertEquals(triesBefore, runBlocking { vault.triesBeforeErase() })
    }

    /** A pad in place of the Keystore cipher, and a prompt that passes or cancels as the test says. It counts the prompts. */
    private class CountingBiometric : BiometricCrypto {
        var passes = true
        var fails = false
        var prompts = 0
        private val pad = ByteArray(64) { (it * 37 + 11).toByte() }

        override fun available(): Boolean = true

        override fun createKey(): Boolean = true

        override fun wrap(plain: ByteArray): WrappedKey = WrappedKey(ByteArray(0), xor(plain))

        override suspend fun unwrap(wrapped: WrappedKey): ByteArray? {
            prompts++
            if (fails) throw IllegalStateException("key invalidated")
            return if (passes) xor(wrapped.ciphertext) else null
        }

        override fun deleteKey() = Unit

        private fun xor(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor pad[it].toInt()).toByte() }
    }

    private companion object {
        const val HOME = "home"
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
