package app.lumio

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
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
import app.lensly.core.ur.framesOf
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairScan
import app.lumio.pair.PairedWallets
import app.lumio.pair.ScanStep
import app.lumio.ui.pair.PAIR_CAMERA_DENIED_TEXT
import app.lumio.ui.pair.PairChrome
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.UREncoder
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * A refusal on the pair scan stays on screen: the stall hint, which comes when no new part is read for 6 s, never replaces it (issue #2939). One case
 * per refusal path: a code that the scan refuses, and a pairing that gives an account of a paired wallet another key. The scan reads the code through
 * the debug fixture extra, and the test clock runs 7 s past the refusal. A refusal is spoken when it appears, and the next code read clears it.
 */
@RunWith(CborRobolectricRunner::class)
class PairScanRefusalHoldTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private var launchedAs: ComponentName? = null

    private val postedSteps = Semaphore(0)

    /** Gives the activity its own component back, so ActivityScenario still finds it by its intent when it closes. */
    @After
    fun restoreTheLaunch() {
        launchedAs?.let { compose.activity.intent.component = it }
    }

    @Test
    fun aRefusedCodeStaysAfterTheStallTime() {
        val code = UREncoder.encode(UR(PairingCodec.UR_TYPE, byteArrayOf(0x01)))
        val refusal = assertIs<ScanStep.Refused>(PairScan().onText(code)).reason

        showScan(testVaultGate(newVault()), listOf(code))

        assertRefusalHolds(refusal)
    }

    @Test
    fun aChangedKeyRefusalStaysAfterTheStallTime() {
        val vault = newVault()
        val gate = testVaultGate(vault)
        val attack = runBlocking {
            val unlocked = assertIs<UnlockResult.Unlocked>(vault.unlock(PASSWORD.toCharArray()))
            gate.adopt(unlocked.session, gate.unlockEpoch())
            PairedWallets.save(unlocked.session, PairFixtures.payloadOf(listOf(ethereum(PairFixtures.seed))), nowMs = 1L)
            PairFixtures.payloadOf(listOf(ethereum(PairFixtures.otherSeed)))
        }
        val refusal = assertNotNull(PairedWallets.refusalOf(assertNotNull(gate.openSession()), attack))

        showScan(gate, PairingCodec.urParts(attack, brotli = null))

        assertRefusalHolds(refusal)
    }

    /** A whole code read after a refusal clears it in place: the caption is the scan hint while the check shows, and then the review opens. */
    @Test
    fun aValidCodeAfterARefusalClearsIt() {
        val refused = UREncoder.encode(UR(PairingCodec.UR_TYPE, byteArrayOf(0x01)))
        val refusal = assertIs<ScanStep.Refused>(PairScan().onText(refused)).reason
        val payload = PairFixtures.payloadOf(listOf(ethereum(PairFixtures.seed)))
        val valid = UREncoder.encode(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, brotli = null)))
        assertIs<ScanStep.Complete>(PairScan().onText(valid))

        showScan(testVaultGate(newVault()), listOf(refused, valid))

        readPart()
        compose.onNodeWithText(refusal).assertExists()
        readPart()
        compose.onNodeWithText(refusal).assertDoesNotExist()
        compose.onNodeWithText(SCAN_HINT).assertExists()
        waitFor(REVIEW)
    }

    /** A part of an animated code read after a refusal clears it: the stall hint shows again once no new part comes for 6 s. */
    @Test
    fun aPartOfAnAnimatedCodeAfterARefusalClearsIt() {
        val refused = UREncoder.encode(UR(PairingCodec.UR_TYPE, byteArrayOf(0x01)))
        val refusal = assertIs<ScanStep.Refused>(PairScan().onText(refused)).reason
        val payload = PairFixtures.payloadOf(listOf(ethereum(PairFixtures.seed)))
        val part = framesOf(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, brotli = null)), maxFragment = 52).first()
        assertIs<ScanStep.Reading>(PairScan().onText(part))

        showScan(testVaultGate(newVault()), listOf(refused, part))

        readPart()
        compose.onNodeWithText(refusal).assertExists()
        readPart()
        compose.onNodeWithText(refusal).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(HOLD_MS)
        compose.onNodeWithText(SCAN_STALLED).assertExists()
    }

    /** A part is read and drawn also after an earlier test of the sandbox lost a dispatch of Compose's main dispatcher, so it never runs again. */
    @Test
    fun aPartIsDrawnAfterALostComposeDispatch() {
        val code = UREncoder.encode(UR(PairingCodec.UR_TYPE, byteArrayOf(0x01)))
        val refusal = assertIs<ScanStep.Refused>(PairScan().onText(code)).reason

        withALostDispatch {
            showScan(testVaultGate(newVault()), listOf(code))
            readPart()
            compose.onNodeWithText(refusal).assertExists()
        }
    }

    /** With no refusal on screen, the stall hint still shows when no part comes. */
    @Test
    fun withoutARefusalTheStallHintShows() {
        showScan(testVaultGate(newVault()), emptyList())

        compose.mainClock.advanceTimeBy(HOLD_MS)
        compose.onNodeWithText(SCAN_STALLED).assertExists()
    }

    /**
     * The Camera Denied note takes the camera's place and shows no refusal, so a refusal on screen when the camera is denied is cleared, not held
     * out of sight: once the camera is allowed again, the caption is the scan hint and the refusal is gone (issue #3012).
     */
    @Test
    fun aRefusalHiddenByTheCameraDeniedNoteIsCleared() {
        val code = UREncoder.encode(UR(PairingCodec.UR_TYPE, byteArrayOf(0x01)))
        val refusal = assertIs<ScanStep.Refused>(PairScan().onText(code)).reason
        val camera = CameraAnswers()

        showScan(testVaultGate(newVault()), listOf(code), camera)
        waitFor(refusal)

        compose.runOnUiThread { camera.answer(false) }
        waitFor(PAIR_CAMERA_DENIED_TEXT)
        assertEquals(0, compose.onAllNodesWithText(refusal).fetchSemanticsNodes().size)

        // The owner allows the camera in Settings and comes back: the scan reads the permission again on resume.
        shadowOf(compose.activity.application).grantPermissions(Manifest.permission.CAMERA)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        // Taken back before the next frame, so the scanner asks again instead of opening a camera that Robolectric does not have.
        shadowOf(compose.activity.application).denyPermissions(Manifest.permission.CAMERA)
        compose.waitUntil(timeoutMillis = WAIT_MS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithText(PAIR_CAMERA_DENIED_TEXT).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, compose.onAllNodesWithText(refusal).fetchSemanticsNodes().size, "the refusal hidden by the Camera Denied note came back")
        compose.onNodeWithText(SCAN_HINT).assertExists()
    }

    /**
     * A code that is not part of the animated code being read shows the not-part line and Start Scan Again under the camera, spoken when it appears.
     * The stall hint does not replace the caption while they show. Start Scan Again clears them and starts over with the scan hint (#3695).
     */
    @Test
    fun aCodeThatIsNotPartOfTheScanShowsStartScanAgain() {
        val frames = pairingFrames()
        val foreign = UREncoder.encode(UR(PairingCodec.UR_TYPE, byteArrayOf(0x01)))

        showScan(testVaultGate(newVault()), listOf(frames[0], foreign))

        waitFor(NOT_PART)
        compose.onNodeWithText(NOT_PART).assert(isPolite)
        compose.onNodeWithText(START_AGAIN).assertExists()
        repeat((HOLD_MS / STEP_MS).toInt()) { compose.mainClock.advanceTimeBy(STEP_MS) }
        compose.onNodeWithText(NOT_PART).assertExists()
        assertEquals(0, compose.onAllNodesWithText(SCAN_STALLED).fetchSemanticsNodes().size, "the stall hint replaced the caption")

        compose.onNodeWithText(START_AGAIN).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(timeoutMillis = WAIT_MS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithText(NOT_PART).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, compose.onAllNodesWithText(START_AGAIN).fetchSemanticsNodes().size)
        compose.onNodeWithText(SCAN_HINT).assertExists()
    }

    /** The next part of the code being read clears the not-part line and Start Scan Again (#3695). */
    @Test
    fun theNextPartClearsTheNotPartLine() {
        val frames = pairingFrames()
        val foreign = framesOf(UR(PairingCodec.UR_TYPE, ByteArray(200) { 7 }), maxFragment = 52).first()

        showScan(testVaultGate(newVault()), listOf(frames[0], foreign, frames[1]))

        readPart()
        readPart()
        compose.onNodeWithText(NOT_PART).assertExists()
        readPart()
        compose.onNodeWithText(NOT_PART).assertDoesNotExist()
        assertEquals(0, compose.onAllNodesWithText(START_AGAIN).fetchSemanticsNodes().size)
    }

    /** The first frames of an animated pairing, more than two parts long, so two of them leave it partly read. */
    private fun pairingFrames(): List<String> {
        val payload = PairFixtures.payloadOf(listOf(ethereum(PairFixtures.seed)))
        val ur = UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, brotli = null))
        return framesOf(ur, maxFragment = 20).take(2).toList().also { frames ->
            assertTrue(assertIs<ScanStep.Reading>(PairScan().onText(frames[0])).expected > 2, "the pairing is too short for the test")
        }
    }

    /** Waits for [refusal] to show, then runs the clock past the stall time in small steps and checks that the refusal is still the status. */
    private fun assertRefusalHolds(refusal: String) {
        waitFor(refusal)
        compose.onNodeWithText(refusal).assert(isPolite)
        repeat((HOLD_MS / STEP_MS).toInt()) { compose.mainClock.advanceTimeBy(STEP_MS) }
        compose.onNodeWithText(refusal).assertExists()
        assertEquals(0, compose.onAllNodesWithText(SCAN_STALLED).fetchSemanticsNodes().size)
    }

    private fun waitFor(text: String) = compose.waitUntil(timeoutMillis = WAIT_MS) {
        compose.mainClock.advanceTimeByFrame()
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    /**
     * Reads the next part: runs the test clock to it, waits until the decode thread has posted its step, then runs and draws that step. The
     * clock stands still while the part is decoded, so the part after it is never read before this one is taken.
     */
    private fun readPart() {
        compose.mainClock.advanceTimeBy(PART_MS)
        assertTrue(postedSteps.tryAcquire(WAIT_MS, TimeUnit.MILLISECONDS), "the part was not decoded")
        shadowOf(Looper.getMainLooper()).idle()
        // The recomposer is told of the step's writes here, not through Compose's main dispatcher. An earlier test of this sandbox can leave that dispatcher
        // waiting for a message that Robolectric removed between the tests, and then the one frame below draws nothing new.
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
    }

    /** Runs [block] with Compose's main dispatcher as an earlier test can leave it: waiting to run, with its message and its frame callback removed. */
    private fun withALostDispatch(block: () -> Unit) {
        val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor] as AndroidUiDispatcher
        fun field(name: String) = AndroidUiDispatcher::class.java.getDeclaredField(name).apply { isAccessible = true }.get(dispatcher)
        val run = field("dispatchCallback") as Runnable
        CoroutineScope(AndroidUiDispatcher.Main).launch {}
        (field("handler") as Handler).removeCallbacks(run)
        dispatcher.choreographer.removeFrameCallback(run as Choreographer.FrameCallback)
        try {
            block()
        } finally {
            run.run()
        }
    }

    /**
     * The scan route of the first run, reading [parts] in place of the camera, with [gate] as the vault the route reads, and a stand-in review. With
     * [camera], the camera prompt is answered by the test.
     */
    private fun showScan(gate: VaultGate, parts: List<String>, camera: CameraAnswers? = null) {
        compose.mainClock.autoAdvance = false
        // The extra goes on the activity's own intent: ActivityScenario finds its activity by that intent, and a new one hangs the teardown.
        compose.activity.intent.putExtra("debugPairParts", parts.joinToString(" "))
        // Only a launch through the debug entry hands the scan frames (#3648), so the intent names it until the test ends.
        launchedAs = compose.activity.intent.component
        compose.activity.intent.component = ComponentName(compose.activity, "app.lumio.DebugEntry")
        compose.setContent {
            val owner = camera ?: LocalActivityResultRegistryOwner.current!!
            val context = GateContext(LocalContext.current, gate, postedSteps)
            CompositionLocalProvider(LocalContext provides context, LocalActivityResultRegistryOwner provides owner) {
                ClearAirTheme {
                    val navController = rememberNavController()
                    NavHost(navController, startDestination = ROUTE) {
                        composable(ROUTE) { PairScanRoute(navController, PairDraft(), ROUTE, PairChrome.Onboarding) }
                        composable(LumioRoute.PAIR_REVIEW) { Text(REVIEW) }
                    }
                }
            }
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

    /** The camera prompt, answered by the test: [answer] gives the prompt the owner's yes or no. */
    private class CameraAnswers : ActivityResultRegistryOwner {
        private val asked = mutableListOf<Int>()
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked += requestCode
            }
        }

        fun answer(allowed: Boolean) {
            assertTrue(activityResultRegistry.dispatchResult(asked.single(), allowed), "the camera was not asked for")
        }
    }

    /** The context the route reads its vault gate from. Its main executor counts in [posted] the steps the decode thread posts. */
    private class GateContext(base: Context, override val vaultGate: VaultGate, private val posted: Semaphore) : ContextWrapper(base), VaultApplication {
        override val entryGestureHolder: EntryGestureHolder get() = error("The scan does not read the entry gesture.")
        override fun getApplicationContext(): Context = this
        override fun getMainExecutor(): Executor {
            val main = super.getMainExecutor()
            return Executor { step ->
                main.execute(step)
                posted.release()
            }
        }
    }

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val ROUTE = "pair-scan"
        const val WAIT_MS = 20_000L
        const val HOLD_MS = 7_000L
        const val STEP_MS = 100L
        const val PART_MS = 350L
        const val REVIEW = "Review"
        const val NOT_PART = "That code is not part of this request."
        const val START_AGAIN = "Start Scan Again"
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
