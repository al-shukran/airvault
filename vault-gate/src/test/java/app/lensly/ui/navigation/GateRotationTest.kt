package app.lensly.ui.navigation

import android.app.KeyguardManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.Argon2Kdf
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A configuration change (rotation) while the gate unlocks, creates the vault, or checks a gallery password does not drop the outcome: the
 * recreated screen still shows that the work runs, and the outcome is routed when it ends (#3608). StateRestorationTester recreates the
 * composition as a rotation does, with the same back stack entries and their view models. The key derivation runs off the main thread and is
 * held by the test, so the rotation lands while it runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class GateRotationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = FakeClock()

    // While set, every password stretch waits for it, so the work stays running until the test releases it.
    @Volatile
    private var hold: CountDownLatch? = null
    private val stretches = AtomicInteger()
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var nav: NavHostController
    private lateinit var restoration: StateRestorationTester
    private val routed = mutableListOf<String>()

    @Before
    fun setUp() {
        val layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        vault = Vault(layout, MemoryKeystore(), clock, KDF, argon2 = { password, salt, params ->
            stretches.incrementAndGet()
            hold?.await(10, TimeUnit.SECONDS)
            Argon2Kdf.derive(password, salt, params)
        })
        gate = testVaultGate(vault)
    }

    @Test
    fun aRotationDuringTheLastWrongTryStillLeavesAfterTheErase() {
        createWithOneTryLeft()
        showHidden()
        assertEquals(GateRoutes.UNLOCK, route())

        submitHeld(WRONG)
        assertTrue(showing(UNLOCKING), "the last wrong try is being checked")
        rotate()
        assertTrue(showing(UNLOCKING), "the recreated screen shows that the check still runs")

        release()
        awaitUntil { route() == CAMERA }
        assertEquals(CAMERA, route(), "the erase by the last wrong try leaves the hidden area after the rotation")
        assertFalse(vault.exists(), "the vault was erased")
    }

    @Test
    fun aRotationDuringARightTryStillOpensHome() {
        runBlocking { assertEquals(CreateResult.Created, vault.create(APP.toCharArray())) }
        showHidden()

        submitHeld(APP)
        rotate()
        assertTrue(showing(UNLOCKING), "the recreated screen shows that the unlock still runs")

        release()
        awaitUntil { route() == HOME }
        assertEquals(HOME, route(), "the unlock opens home after the rotation")
        assertNotNull(gate.openSession(), "the session of the unlock is kept")
    }

    @Test
    fun aRotationWhileTheVaultIsCreatedStillOpensHome() {
        val keyguard = compose.activity.getSystemService(KeyguardManager::class.java)
        shadowOf(keyguard).setIsDeviceSecure(true)
        showHidden()
        assertEquals(GateRoutes.CREATE_PASSWORD, route())
        type(APP)
        done()
        awaitUntil { showing("Step 2 of 2") }

        submitHeld(APP)
        assertTrue(showing(CREATING), "the vault is being created")
        rotate()
        assertTrue(showing(CREATING), "the recreated screen shows that the vault is still being created")

        release()
        awaitUntil { route() == HOME }
        assertEquals(HOME, route(), "the new vault opens home after the rotation")
        assertTrue(vault.exists())
        assertNotNull(gate.openSession())
    }

    @Test
    fun aRotationDuringTheLastWrongGalleryTryStillLeavesAfterTheErase() {
        createWithOneTryLeft()
        showGallery()

        submitHeld(WRONG)
        rotate()
        assertTrue(showing(UNLOCKING), "the recreated gallery gate shows that the check still runs")

        release()
        awaitUntil { routed.isNotEmpty() }
        assertEquals(listOf("erased"), routed, "the erase by the last wrong try is routed after the rotation")
        assertEquals(CAMERA, route())
        assertFalse(vault.exists(), "the vault was erased")
    }

    @Test
    fun aRotationDuringARightGalleryTryStillOpensThePhotos() {
        runBlocking { assertEquals(CreateResult.Created, vault.create(APP.toCharArray())) }
        showGallery()

        submitHeld(APP)
        rotate()
        release()
        awaitUntil { showing(GALLERY_TITLE) }
        assertTrue(showing(GALLERY_TITLE), "the password typed before the rotation opens the photos after it")
        assertEquals(emptyList(), routed)
    }

    @Test
    fun aWrongPasswordAtTheGateIsAnnouncedToAScreenReader() {
        runBlocking { assertEquals(CreateResult.Created, vault.create(APP.toCharArray())) }
        showHidden()

        assertWrongPasswordAnnounced()
    }

    @Test
    fun aWrongPasswordAtTheGalleryGateIsAnnouncedToAScreenReader() {
        runBlocking { assertEquals(CreateResult.Created, vault.create(APP.toCharArray())) }
        showGallery()

        assertWrongPasswordAnnounced()
    }

    private fun assertWrongPasswordAnnounced() {
        val announced = { compose.onAllNodesWithContentDescription(REFUSED_ANNOUNCEMENT).fetchSemanticsNodes() }
        assertTrue(announced().isEmpty(), "nothing was refused yet")

        type(WRONG)
        done()
        awaitUntil { announced().isNotEmpty() }

        assertEquals(1, announced().size, "the wrong try is announced")

        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        // The keyboard ignores keys until the first check has been routed.
        awaitUntil { !showing(UNLOCKING) }
        submitHeld(WRONG)
        assertTrue(announced().isEmpty(), "the next check clears it, so a second refusal is a new announcement")
        release()
        awaitUntil { announced().isNotEmpty() }
        assertEquals(1, announced().size, "the second wrong try is announced")
    }

    /** Creates the vault with an erase after the fewest wrong tries, and makes all of them but the last. */
    private fun createWithOneTryLeft() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        assertEquals(FailureCapResult.Saved, vault.setFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(UnlockResult.Rejected, vault.unlock(WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
    }

    /** Opens the hidden area above the camera. Its routes navigate with the controller of the composition that made them. */
    private fun showHidden() {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            val controller = rememberNavController()
            nav = controller
            NavHost(navController = controller, startDestination = CAMERA) {
                composable(CAMERA) {}
                hiddenArea(controller, gate, home = HOME, appName = "Test") { composable(HOME) {} }
            }
        }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        awaitUntil { route() != GateRoutes.GATE && route() != CAMERA }
    }

    /** Opens the gallery gate above the camera, as the cover does. Each exit records its name and returns to the camera. */
    private fun showGallery() {
        restoration = StateRestorationTester(compose)
        restoration.setContent {
            val controller = rememberNavController()
            nav = controller
            NavHost(navController = controller, startDestination = CAMERA) {
                composable(CAMERA) {}
                composable(GALLERY) {
                    GalleryGate(
                        gate = testVaultGate(vault),
                        onBack = { controller.popBackStack() },
                        onErased = {
                            routed += "erased"
                            controller.popBackStack()
                        },
                    )
                }
            }
        }
        compose.runOnIdle { nav.navigate(GALLERY) }
        awaitUntil { showing(UNLOCK_TITLE) }
        assertEquals(GALLERY, route())
    }

    /** Types [password] and presses Done, with every stretch held, and waits until the work is held in a stretch. */
    private fun submitHeld(password: String) {
        type(password)
        val started = stretches.get()
        hold = CountDownLatch(1)
        done()
        awaitUntil { stretches.get() > started }
        settle()
    }

    private fun release() {
        hold?.countDown()
        hold = null
    }

    /** Recreates the composition from its saved state, as a rotation recreates the activity. */
    private fun rotate() {
        val before = route()
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(before, route(), "the rotation keeps the screen")
    }

    private fun type(text: String) {
        text.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
    }

    private fun done() {
        compose.onNodeWithContentDescription("Done").performClick()
        settle()
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    private fun settle() {
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()
    }

    /** Idles the UI until [done] holds; gives up quietly after 30 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            settle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private companion object {
        const val CAMERA = LenslyRoute.CAMERA
        const val HOME = "test-home"
        const val GALLERY = "test-gallery"
        const val APP = "q7zk2mxv9pw4tb"
        const val WRONG = "wrong"
        const val UNLOCKING = "Unlocking"
        const val CREATING = "Creating Vault"
        const val UNLOCK_TITLE = "Unlock"
        const val GALLERY_TITLE = "Gallery"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
