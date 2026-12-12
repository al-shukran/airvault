package app.lumio

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.airvault.chains.evm.ethereumMainnet
import app.airvault.core.model.Curve
import app.lensly.app.EntryGestureHolder
import app.lensly.app.VaultApplication
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingAccount
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.accountSteps
import app.lensly.app.export.keyExport
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.pair.PairFixtures
import app.lumio.ui.pair.PairChrome
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.UREncoder
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Back on the pairing scan while Lumio completes a whole code: the check and the pause before the review must not move the page Back opened
 * (issue #3768). The scan reads the code through the debug fixture extra, then the test clock is held and run past the pause.
 */
@RunWith(CborRobolectricRunner::class)
class PairScanBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private var launchedAs: ComponentName? = null
    private var nav: NavHostController? = null

    /** Gives the activity its own component back, so ActivityScenario still finds it by its intent when it closes. */
    @After
    fun restoreTheLaunch() {
        launchedAs?.let { compose.activity.intent.component = it }
    }

    /** Back during the pause: the page Back opened stays, and Pair Review does not open over it. */
    @Test
    fun backDuringTheCompletePauseKeepsThePageItOpened() {
        showScanOfOneCode()
        reachThePause()

        compose.runOnIdle {
            compose.activity.onBackPressedDispatcher.onBackPressed()
            Snapshot.sendApplyNotifications()
        }
        runPastThePause()

        assertEquals(HOME, nav?.currentBackStackEntry?.destination?.route)
        assertEquals(0, compose.onAllNodesWithText(REVIEW).fetchSemanticsNodes().size, "Pair Review opened over the page Back opened")
    }

    /** Control: without Back, the same code runs through the pause and opens Pair Review. */
    @Test
    fun aCompleteCodeOpensPairReviewWithoutBack() {
        showScanOfOneCode()
        reachThePause()

        runPastThePause()

        assertEquals(LumioRoute.PAIR_REVIEW, nav?.currentBackStackEntry?.destination?.route)
    }

    /** Shows Home, with the scan pushed over it, reading one whole pairing code in place of the camera. */
    private fun showScanOfOneCode() {
        val payload = PairFixtures.payloadOf(listOf(ethereum(PairFixtures.seed)))
        val code = UREncoder.encode(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, brotli = null)))
        val gate = testVaultGate(newVault())
        compose.mainClock.autoAdvance = false
        // The extra goes on the activity's own intent: ActivityScenario finds its activity by that intent, and a new one hangs the teardown.
        compose.activity.intent.putExtra("debugPairParts", code)
        // Only a launch through the debug entry hands the scan frames (#3648), so the intent names it until the test ends.
        launchedAs = compose.activity.intent.component
        compose.activity.intent.component = ComponentName(compose.activity, "app.lumio.DebugEntry")
        compose.setContent {
            CompositionLocalProvider(LocalContext provides GateContext(LocalContext.current, gate)) {
                ClearAirTheme {
                    val navController = rememberNavController().also { nav = it }
                    NavHost(navController, startDestination = HOME) {
                        composable(HOME) { Text(HOME) }
                        composable(LumioRoute.PAIR_SCAN) { PairScanRoute(navController, PairDraft(), LumioRoute.PAIR_SCAN, PairChrome.Onboarding) }
                        composable(LumioRoute.PAIR_REVIEW) { Text(REVIEW) }
                    }
                    LaunchedEffect(Unit) { navController.navigate(LumioRoute.PAIR_SCAN) }
                }
            }
        }
    }

    /**
     * Runs the clock until the scan has read the code and its check has finished on the vault, which runs off the main thread: the real time
     * waits for that, then the clock is 160 ms into the pause before the review opens.
     */
    private fun reachThePause() {
        repeat(FIXTURE_STEPS) {
            compose.mainClock.advanceTimeBy(STEP_MS)
            compose.waitForIdle()
        }
        repeat(SETTLE_STEPS) {
            compose.waitForIdle()
            Thread.sleep(SETTLE_STEP_MS)
        }
        compose.mainClock.advanceTimeBy(PAUSE_BEFORE_BACK_MS)
    }

    /** Runs the clock past the pause, so the review opens if the scan still leads there. */
    private fun runPastThePause() {
        repeat(PAST_PAUSE_STEPS) {
            compose.mainClock.advanceTimeBy(STEP_MS)
            compose.waitForIdle()
        }
    }

    private fun newVault(): Vault {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, runBlocking { vault.create(PASSWORD.toCharArray()) })
        return vault
    }

    private fun ethereum(seed: ByteArray) = PairingAccount(
        keyExport(ethereumMainnet, PairFixtures.fingerprint(PairFixtures.seed), accountSteps(44, 60, 0, 0, 0), Curve.SECP256K1, PairFixtures.ethereumKey(seed, 0)),
        "Demo 0",
        null,
        null,
    )

    /** The context the route reads its vault gate from. */
    private class GateContext(base: Context, override val vaultGate: VaultGate) : ContextWrapper(base), VaultApplication {
        override val entryGestureHolder: EntryGestureHolder get() = error("The scan does not read the entry gesture.")
        override fun getApplicationContext(): Context = this
    }

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val HOME = "Home"
        const val REVIEW = "Review"
        // The debug fixture waits 350 ms before it hands the code over; the clock is run past that in steps.
        const val FIXTURE_STEPS = 20
        const val STEP_MS = 50L
        // Real time for the decode and the vault check to finish off the main thread.
        const val SETTLE_STEPS = 50
        const val SETTLE_STEP_MS = 100L
        const val PAUSE_BEFORE_BACK_MS = 160L
        // The pause is 350 ms and the page slides out for 240 ms: 2 s of clock is past both.
        const val PAST_PAUSE_STEPS = 40
    }
}
