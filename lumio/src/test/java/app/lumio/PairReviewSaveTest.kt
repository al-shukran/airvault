package app.lumio

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.navigation.GateOutcome
import app.lumio.data.db.LumioDatabase
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A save of the pairing review runs to its end. While it runs, Save is disabled, and Cancel, the top bar's back and system back do not leave the
 * review, so the save is followed by First sync as it is when no one taps (#3666, #3680, #3574, #3590). The graph is the Lumio route names with the
 * real review route, so the back stack is the one the owner's taps build.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class PairReviewSaveTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KDF) }
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val database by lazy { LumioDatabase.open(context, File(tmp.root, "lumio.db")) }
    private val gate by lazy { testVaultGate(vault, attach = { LumioVault(it, database) }) }
    private val draft = PairDraft()
    private val saves = AtomicInteger()
    private val entered = CountDownLatch(1)
    private val release = CountDownLatch(1)
    private lateinit var nav: NavHostController

    @After
    fun resetSaveSeam() {
        PairedWallets.onSaveRead = null
    }

    @Test
    fun cancelAndSystemBackDoNotLeaveASaveThatRuns() {
        openReview()
        compose.onNodeWithText("Save Wallet").performClick()
        awaitSaveEntered()

        compose.onNodeWithText("Cancel").performClick()
        systemBack()
        assertEquals(LumioRoute.PAIR_REVIEW, currentRoute(), "Cancel and system back wait for the save that runs")

        release.countDown()
        compose.waitUntil(timeoutMillis = 10_000) { currentRoute() == LumioRoute.FIRST_SYNC }
        assertEquals(1, saves.get())
        assertEquals(1, PairedWallets.list(session()).size, "The save stored the wallet and First sync followed it")
    }

    @Test
    fun saveIsDisabledWhileASaveRunsAndATapStartsNoSecondSave() {
        openReview()
        // Two taps in one gesture: the second lands before the first one recomposes the disabled button.
        compose.onNodeWithText("Save Wallet").performTouchInput { click(); click() }
        awaitSaveEntered()

        compose.onNodeWithText("Save Wallet").assertIsNotEnabled()

        release.countDown()
        compose.waitUntil(timeoutMillis = 10_000) { currentRoute() == LumioRoute.FIRST_SYNC }
        assertEquals(1, saves.get(), "A tap during the save starts no second save")
    }

    /** Opens the review of one pairing, and holds the first save inside the save lock until the test releases it. */
    private fun openReview() {
        assertEquals(GateOutcome.Opened, runBlocking { createFirstVault(gate, PASSWORD.toCharArray()) })
        PairedWallets.onSaveRead = {
            if (saves.incrementAndGet() == 1) {
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        draft.pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Account 0")))
        setGraph()
        compose.runOnUiThread { nav.navigate(LumioRoute.PAIR_REVIEW) }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Save Wallet").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitSaveEntered() {
        compose.waitUntil(timeoutMillis = 10_000) { entered.count == 0L }
    }

    private fun setGraph() {
        compose.setContent {
            ClearAirTheme {
                nav = rememberNavController()
                NavHost(navController = nav, startDestination = LumioRoute.WALLETS) {
                    composable(LumioRoute.WALLETS) { Text("Accounts root") }
                    composable(LumioRoute.PAIR_REVIEW) {
                        PairReviewRoute(navController = nav, gate = gate, draft = draft, onChanged = {}, onLock = {})
                    }
                    composable(
                        route = LumioRoute.FIRST_SYNC,
                        arguments = listOf(navArgument(LumioRoute.WALLET_ARG) { type = NavType.StringType }),
                    ) { Text("First sync root") }
                }
            }
        }
    }

    private fun session() = checkNotNull(gate.openSession())

    private fun currentRoute(): String? = nav.currentBackStackEntry?.destination?.route

    private fun systemBack() {
        compose.activity.onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()
    }

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
