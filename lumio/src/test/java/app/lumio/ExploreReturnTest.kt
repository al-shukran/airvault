package app.lumio

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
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
import app.lumio.portfolio.ChainFamily
import app.lumio.market.MarketCategory
import app.lumio.market.RecentSites
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.ui.kit.LumioTab
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Explore comes back as it was left, in the app's own navigation graph and tab frame: its chain filter, its typed text and its scroll position
 * after the Network page, a category page, another tab and the in-app browser.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExploreReturnTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    private lateinit var nav: NavHostController

    private val positionReads = AtomicInteger()

    @Before
    fun openVaultWithARecentSite() = runBlocking<Unit> {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val session = (vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked).session
        check(app.vaultGate.adopt(session, app.vaultGate.unlockEpoch()))
        // A position that is read makes the page taller. The reader runs only while the device is online.
        app.positionReadersOf = {
            listOf(
                object : PositionReader {
                    override val app = "Aave"
                    override val family = ChainFamily.EVM

                    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
                        positionReads.incrementAndGet()
                        return PositionRead.Read(listOf(Position.Supplied(accounts.first(), "USDC", BigDecimal("2500"), 2500.0)), 1L)
                    }
                },
            )
        }
        // Robolectric starts with no network, and offline nothing is read.
        val manager = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(true)
        val internet = NetworkCapabilities()
        NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType).invoke(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(checkNotNull(manager.activeNetwork), internet)
        val payload = PairingPayload(
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and 0xFFFFFFFFL,
            name = "Demo",
            autoNameBase = "Demo",
            accounts = listOf(PairFixtures.ethereumAccount(0, "Main", seed = PairFixtures.seed)),
        )
        PairedWallets.save(session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 1L)
        val walletId = PairedWallets.list(session).single().id
        // A full Recent list, read after the first frame, so the page is shorter when it comes back than when it was left.
        for (index in 1..RecentSites.CAP) RecentSites.record(app.lumioVault()!!.cache, walletId, "site$index.example", index.toLong())
    }

    @Test
    fun theChipStaysAfterTheNetworkPageACategoryPageAndAnotherTab() {
        openExplore()
        compose.onNodeWithText("Solana").performClick()

        compose.onNodeWithText("Network").performScrollTo().performClick()
        leave()
        assertSolanaChip()

        compose.onNodeWithText(MarketCategory.STAKE.label).performScrollTo().performClick()
        leave()
        assertSolanaChip()

        compose.runOnUiThread { nav.openTab(LumioTab.HOME) }
        compose.waitForIdle()
        compose.runOnUiThread { nav.openTab(LumioTab.EXPLORE) }
        compose.waitForIdle()
        assertSolanaChip()
    }

    @Test
    fun theTypedTextStaysAfterTheBrowserCloses() {
        openExplore()
        compose.onNode(hasSetTextAction()).performTextInput("example.com")
        compose.onNodeWithText("Open example.com").performClick()

        closeBrowser()

        compose.onNode(hasSetTextAction()).assert(hasText("example.com"))
    }

    @Test
    fun theScrollPositionStaysAfterARecentSiteCloses() {
        openExplore()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("$2,500.00", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(positionReads.get() > 0, "the positions reader ran")
        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        compose.waitForIdle()
        val left = networkRowTop()
        compose.onNodeWithText(RECENT).performSemanticsAction(SemanticsActions.OnClick)

        closeBrowser()

        awaitText(RECENT)
        compose.waitForIdle()
        assertEquals(left, networkRowTop())
    }

    @Test
    fun theScrollPositionStaysOnACategoryPageWithPositionsAfterTheBrowserCloses() {
        // Failed reads put two more lines on each of these rows. The page has them only once the wallet is read, after its first layout.
        app.positionReadersOf = {
            listOf("Aave", "Spark", "Sky", "Compound").map { name ->
                object : PositionReader {
                    override val app = name
                    override val family = ChainFamily.EVM

                    override suspend fun read(accounts: List<PositionAccount>): PositionRead = PositionRead.Failed
                }
            }
        }
        openExplore()
        compose.onNodeWithText(MarketCategory.LEND_AND_BORROW.label).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Retry").fetchSemanticsNodes().size == 4 }
        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        compose.waitForIdle()
        val left = compose.onNodeWithText("Fluid").fetchSemanticsNode().positionInRoot.y
        compose.onNodeWithText("Fluid").performClick()

        closeBrowser(to = LumioRoute.EXPLORE_CATEGORY)

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Retry").fetchSemanticsNodes().size == 4 }
        compose.waitForIdle()
        assertEquals(left, compose.onNodeWithText("Fluid").fetchSemanticsNode().positionInRoot.y)
    }

    private fun networkRowTop(): Float = compose.onNodeWithText("Network").fetchSemanticsNode().positionInRoot.y

    private fun openExplore() {
        compose.setContent {
            nav = rememberNavController()
            LumioNavHost(navController = nav)
        }
        compose.waitForIdle()
        // The app reaches a tab only from inside the Hidden Area: a move straight from the cover is undone.
        compose.runOnUiThread {
            nav.navigate(LenslyRoute.HIDDEN)
        }
        compose.waitForIdle()
        compose.runOnUiThread { nav.openTab(LumioTab.EXPLORE) }
        awaitText(RECENT)
    }

    private fun leave() {
        compose.waitForIdle()
        compose.runOnUiThread { nav.popBackStack() }
        compose.waitForIdle()
    }

    private fun closeBrowser(to: String = LumioRoute.EXPLORE) {
        compose.waitUntil(timeoutMillis = 10_000) { nav.currentDestination?.route == LumioRoute.BROWSER }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertEquals(to, nav.currentDestination?.route)
    }

    private fun assertSolanaChip() {
        compose.onNodeWithText("Solana").performScrollTo().assertIsSelected()
    }

    private fun awaitText(text: String) =
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val RECENT = "site1.example"
    }
}
