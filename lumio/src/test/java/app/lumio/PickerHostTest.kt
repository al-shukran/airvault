package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.navigation.PickerStop
import app.lumio.data.config.AutoLock
import app.lumio.data.config.LockSettings
import java.io.File
import kotlin.test.assertEquals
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
import org.robolectric.annotation.Config

/**
 * The wiring of Lumio's own [LumioNavHost], with the saved Auto-Lock choice. [CommentPickerReturnTest] covers the ways back with the same parts put
 * together by hand, so it cannot see one that the host leaves out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h914dp-port-mdpi")
class PickerHostTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<LumioApp>()
    private lateinit var nav: NavHostController

    @After
    fun lockVault() {
        app.vaultGate.lock()
        PickerStop.reset()
    }

    @Test
    fun aPickersStopAsksForTheAppPasswordAndAMoveToAnotherScreenLocks() {
        PickerStop.reset()
        app.lockSettings.save(LockSettings(AutoLock.IMMEDIATELY))
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            assertTrue(app.vaultGate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, app.vaultGate.unlockEpoch()))
        }
        compose.setContent {
            nav = rememberNavController()
            LumioNavHost(navController = nav)
        }
        compose.runOnIdle {
            nav.navigate(LenslyRoute.HIDDEN)
            nav.navigate(LumioRoute.SETTINGS_TRANSACTIONS)
        }
        compose.runOnIdle { assertEquals(LumioRoute.SETTINGS_TRANSACTIONS, route()) }

        compose.runOnIdle {
            PickerStop.arm()
            event(Lifecycle.Event.ON_STOP)
        }
        assertEquals(GateRoutes.CONFIRM_PASSWORD, route(), "the host asks after the picker's stop")
        assertNotNull(app.vaultGate.openSession())

        compose.runOnUiThread {
            event(Lifecycle.Event.ON_START)
            event(Lifecycle.Event.ON_RESUME)
            nav.navigate(LumioRoute.HOME)
        }
        compose.waitForIdle()
        assertEquals(LenslyRoute.CAMERA, route(), "the host lets no other screen show before the password")
        assertNull(app.vaultGate.openSession())
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun event(event: Lifecycle.Event) = (compose.activity.lifecycle as LifecycleRegistry).handleLifecycleEvent(event)

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
