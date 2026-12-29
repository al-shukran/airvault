package app.lumio

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isEditable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.navigation.LenslyRoute
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.update.LenslyWarning
import app.lumio.update.SafeVersionFixtures
import app.lumio.update.WarningStage
import app.lumio.update.lenslyPairing
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The out-of-date Lensly warning in Lumio's own navigation, over an open vault with one paired wallet. The scan reads a code of the same
 * wallet through the debug entry, so the whole way from the last warning through a new pairing runs.
 */
@RunWith(CborRobolectricRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h1400dp-xhdpi")
class LenslyWarningNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp
    private lateinit var nav: NavHostController
    private lateinit var warning: LenslyWarning

    private var launchedAs: ComponentName? = null

    /** No test here reads the published list: a fix in it would reach the app's own warning, which shares its cache with the one a test sets up. */
    @Before
    fun noPublishedList() {
        app.lenslyListUrl = "http://localhost:1/"
    }

    @After
    fun lock() {
        // The rule finds its activity by the intent that started it.
        launchedAs?.let { compose.activity.intent.component = it }
        app.vaultGate.lock()
    }

    @Test
    fun theLastWarningStandsInPlaceOfTheWalletUntilKeepIsTyped() {
        open(day = 7)
        shows(GATE)
        compose.onNodeWithText("Send").assertDoesNotExist()
        compose.onNodeWithText("Portfolio").assertDoesNotExist()

        compose.onNodeWithText(GO_ON).performScrollTo().assertIsNotEnabled()
        field().performTextInput("kep")
        field().performImeAction()
        shows("Type the word KEEP to go on")
        compose.onNodeWithText(GO_ON).assertIsNotEnabled()
        field().performTextInput("x")
        compose.onNodeWithText("Type the word KEEP to go on").assertDoesNotExist()
        assertEquals(WarningStage.GATE, warning.view.value?.stage)
    }

    @Test
    fun keepInAnyCaseOpensHomeWithTheBanner() {
        open(day = 7)
        shows(GATE)
        field().performTextInput(" keep ")
        compose.onNodeWithText(GO_ON).performScrollTo().assertIsEnabled().performClick()
        shows("A Paired Lensly Is Not Safe")
        shows("Send")
        compose.onNodeWithText("Paired version 2.0.0. Safe: 2.1.0 or newer.").performClick()
        shows("How to Update Safely")
    }

    @Test
    fun theKeyboardsDoneKeepsToo() {
        open(day = 7)
        shows(GATE)
        field().performTextInput("KEEP")
        field().performImeAction()
        shows("A Paired Lensly Is Not Safe")
    }

    @Test
    fun theGuideAndTheScanReturnToTheLastWarning() {
        open(day = 7)
        shows(GATE)
        compose.onNodeWithText("How to Update Safely").performScrollTo().performClick()
        reaches(LumioRoute.LENSLY_UPDATE)
        back()
        shows(GATE)
        compose.onNodeWithText("Pair Again").performScrollTo().performClick()
        reaches(LumioRoute.PAIR_RESCAN)
        back()
        shows(GATE)
    }

    @Test
    fun aReviewThatIsLeftReturnsToTheLastWarning() {
        open(day = 7, scans = code("2.0.0"))
        review()
        back()
        shows(GATE)
        review()
        compose.onNodeWithText("Cancel").performClick()
        shows(GATE)
    }

    @Test
    fun aReviewAfterATurnOfThePhoneReturnsToTheLastWarning() {
        val restoration = StateRestorationTester(compose)
        open(day = 7, scans = code("2.0.0"), restoration = restoration)
        review()
        restoration.emulateSavedInstanceStateRestore()
        shows(GATE)
        assertEquals(LumioRoute.HOME, route())
    }

    @Test
    fun aPairingThatIsStillOutOfDateReturnsToTheLastWarning() {
        open(day = 7, scans = code("2.0.9"))
        review()
        shows("Version 2.0.9. Safe: 2.1.0 or newer.")
        compose.onNodeWithText("Update").performClick()
        shows(GATE)
        showsVersion("2.0.9")
        assertEquals(LumioRoute.HOME, route())
    }

    @Test
    fun aCodeWithoutAVersionReturnsToTheLastWarning() {
        open(day = 7, scans = code(null))
        review()
        shows("Too old to send its version. Safe: 2.1.0 or newer.")
        compose.onNodeWithText("Update").performClick()
        shows(GATE)
        showsVersion("Unknown")
    }

    @Test
    fun anOlderCodeOverAnUpdatedPairingSaysSo() {
        open(day = 0, stored = "2.1.0", scans = code("2.0.0"))
        shows("Send")
        assertEquals(WarningStage.NONE, warning.view.value?.stage)
        compose.runOnUiThread { nav.navigate(LumioRoute.PAIR_RESCAN) }
        reaches(LumioRoute.PAIR_REVIEW)
        shows(STILL_LACKS)
        shows("Version 2.0.0. Safe: 2.1.0 or newer.")
    }

    @Test
    fun anUpdatedPairingOpensTheWallet() {
        open(day = 7, scans = code("2.1.0"))
        review()
        compose.onNodeWithText(STILL_LACKS).assertDoesNotExist()
        compose.onNodeWithText("Update").performClick()
        reaches(LumioRoute.FIRST_SYNC)
        assertEquals(WarningStage.NONE, warning.view.value?.stage)
    }

    @Test
    fun aCardLeavesTheWalletUsableAndDismissPutsItAway() {
        open(day = 0)
        shows("Update Your Lensly")
        shows("Send")
        compose.onNodeWithText("How to Update").performClick()
        reaches(LumioRoute.LENSLY_UPDATE)
        back()
        shows("Update Your Lensly")
        compose.onNodeWithContentDescription("Dismiss warning").performClick()
        compose.waitUntil(WAIT) { compose.onAllNodesWithContentDescription("Dismiss warning").fetchSemanticsNodes().isEmpty() }
        shows("Send")
    }

    @Test
    fun aReviewLeftFromACardReturnsToHome() {
        open(day = 3, scans = code("2.0.0"))
        shows("Update Lensly Now")
        review()
        compose.onNodeWithText("Cancel").performClick()
        reaches(LumioRoute.HOME)
    }

    @Test
    fun theAppAsItShipsAsksForTheListAndWarnsOfNothingWhileNoneIsPublished() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(404).build())
            server.start()
            app.lenslyListUrl = server.url("/lensly-safe-version.lsv").toString()
            open(day = null)
            shows("Send")
            assertNotNull(server.takeRequest(WAIT, TimeUnit.MILLISECONDS), "the list was not asked for")
            assertEquals(WarningStage.NONE, app.lumioVault()?.lenslyWarning?.view?.value?.stage)
        }
    }

    /**
     * Opens Lumio on the visit of [day] after the first warning, or with the app's own warning when [day] is null. The wallet was paired with a Lensly of
     * version [stored], and the scan reads [scans].
     */
    private fun open(day: Int?, stored: String = "2.0.0", scans: PairingPayload? = null, restoration: StateRestorationTester? = null) {
        runBlocking {
            val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
            assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
            val session = (vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked).session
            PairedWallets.save(session, code(stored), nowMs = 100L)
            assertTrue(app.vaultGate.adopt(session, app.vaultGate.unlockEpoch()))
            if (day != null) {
                listOf(0, 3, 7).filter { it <= day }.forEach { visit ->
                    warning = LenslyWarning(
                        cache = checkNotNull(app.lumioVault()).cache,
                        keys = listOf(SafeVersionFixtures.key),
                        now = { visit * DAY },
                        wallets = { PairedWallets.list(session).map { it.lenslyPairing() } },
                        fetch = { SafeVersionFixtures.file(SafeVersionFixtures.payload("2.1.0" to "high")) },
                    )
                    warning.open()
                }
                app.lumioVault()?.lenslyWarning = warning
            }
        }
        if (scans != null) {
            launchedAs = compose.activity.intent.component
            compose.activity.intent.putExtra("debugPairParts", PairingCodec.urParts(scans, brotli = null).joinToString(" "))
            compose.activity.intent.component = ComponentName(app, "app.lumio.DebugEntry")
        }
        val content = @androidx.compose.runtime.Composable {
            nav = rememberNavController()
            LumioNavHost(navController = nav)
        }
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
        compose.waitForIdle()
        compose.runOnUiThread {
            nav.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true }
            nav.navigate(LumioRoute.HOME)
        }
    }

    /** The wallet's pairing code, from a Lensly of [version], or from one that sends none. */
    private fun code(version: String?) = PAIRING.copy(lenslyVersion = version)

    /** Pairs again from the warning that shows, up to the review. */
    private fun review() {
        compose.waitUntil(WAIT) { compose.onAllNodesWithText("Pair Again").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Pair Again").performScrollTo().performClick()
        reaches(LumioRoute.PAIR_REVIEW)
        shows("Update")
    }

    private fun field(): SemanticsNodeInteraction = compose.onNode(isEditable()).performScrollTo()

    private fun shows(text: String) = compose.waitUntil(WAIT) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Waits for the row of the paired version, which is read as one description. */
    private fun showsVersion(version: String) = compose.waitUntil(WAIT) {
        compose.onAllNodesWithContentDescription(", $version, ", substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** Waits for [route]. A scan hands its steps back through the main looper, which only the idle runs. */
    private fun reaches(route: String) = compose.waitUntil(WAIT) {
        compose.waitForIdle()
        route() == route
    }

    private fun route(): String? = nav.currentBackStackEntry?.destination?.route

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private companion object {
        /** One account, so the code is short: the scan takes its parts one by one. */
        val PAIRING = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main")))
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WAIT = 20_000L
        const val DAY = 24 * 60 * 60 * 1000L
        const val GATE = "Your Funds Could Be at Risk"
        const val STILL_LACKS = "This Lensly still lacks a security fix."
        const val GO_ON = "Go On without the Fix"
    }
}
