package app.lumio.ui.market

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.lumio.market.MARKETPLACE
import org.robolectric.Shadows.shadowOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ExploreRoute
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.NetworkSelection
import app.lumio.rememberExploreReads
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.rules.TemporaryFolder
import org.robolectric.RuntimeEnvironment
import app.lumio.market.MarketApps
import app.lumio.market.MarketCategory
import app.lumio.CategoryRoute
import app.lumio.market.MarketChip
import app.lumio.market.MarketChainFamily
import app.lumio.market.MarketApp
import app.lumio.market.RecentSite
import app.lumio.home.Masking
import androidx.compose.ui.test.ComposeTimeoutException
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.DisplaySettingsStore
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.network.NetworkMode
import app.lumio.network.NetworkModeStore
import app.lumio.market.positions.positionAccounts
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertThrows
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.market.positions.PositionState
import app.lumio.market.positions.Positions
import app.lumio.market.positions.positionReaders
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.portfolio.ChainFamily
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The marketplace's Explore page: the names of each task row, the chip filter, the order of the blocks, Recent, and the debug switch. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExploreMarketScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun lock() {
        app.vaultGate.lock()
    }

    /** How often the screen of [show] has reported the address disclosure as composed. */
    private var disclosed = 0

    private fun show(
        apps: List<MarketApp> = MarketApps.ALL,
        recent: List<RecentSite> = emptyList(),
        onClear: () -> Unit = {},
        positions: Positions = Positions(),
        hidden: Boolean = false,
        initialText: String = "",
        addressReaders: List<String> = emptyList(),
    ) {
        compose.setContent {
            ClearAirTheme {
                ExploreMarketScreen(
                    apps = apps, recent = recent, onClear = onClear, onNetwork = {}, onArticle = {}, onCategory = { _, _ -> }, onMore = {},
                    readerApps = READ, positions = positions, hidden = hidden, initialText = initialText, addressReaders = addressReaders,
                    onAddressDisclosureShown = { disclosed++ },
                )
            }
        }
    }

    @Test
    fun aTaskRowShowsTheFiguresOfItsAppsAndTheNoteCountsTheAppsNotRead() {
        show(positions = Positions(mapOf("Aave" to aave(), "Lido" to PositionState.None)))

        compose.onNodeWithText("In Aave", useUnmergedTree = true).fetchSemanticsNode()
        compose.onNodeWithText("$2,500.00", useUnmergedTree = true).fetchSemanticsNode()
        compose.onNodeWithText("Lido, ether.fi, Rocket Pool and 4 more").fetchSemanticsNode()
        compose.onNodeWithText("Lumio cannot read positions on 22 listed apps. Each is marked in its category list.").fetchSemanticsNode()
    }

    @Test
    fun theNoteCountsTheAppsNotReadUnderTheChip() {
        show()

        for ((chip, unread) in listOf("Ethereum" to 15, "Solana" to 7, "All" to 22)) {
            compose.onNodeWithText(chip).performClick()
            compose.onNodeWithText("Lumio cannot read positions on $unread listed apps.", substring = true).fetchSemanticsNode()
        }
    }

    @Test
    fun aTaskBeingReadHasBarsAndSwapHasNone() {
        show(positions = Positions(READ.associateWith { PositionState.Loading }))

        compose.onAllNodesWithTag(POSITION_LOADING_TAG, useUnmergedTree = true).assertCountEquals(3)
        compose.onNodeWithText("Hyperliquid, Lighter, Aster and 6 more").fetchSemanticsNode()
    }

    @Test
    fun hiddenBalancesMaskTheFigures() {
        show(positions = Positions(mapOf("Aave" to aave())), hidden = true)

        compose.onNodeWithText(Masking.MASK, useUnmergedTree = true).fetchSemanticsNode()
        compose.onAllNodesWithText("$2,500.00", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun aFailedReadSaysSoAndNeverThatNothingWasFound() {
        show(positions = Positions(mapOf("Aave" to PositionState.Failed, "Lido" to PositionState.None)))

        compose.onNodeWithText("◆ Positions could not be read", useUnmergedTree = true).fetchSemanticsNode()
        compose.onNodeWithText("Some positions could not be read.", substring = true).fetchSemanticsNode()
        compose.onAllNodesWithText("No position found", substring = true).assertCountEquals(0)
    }

    /** The route: the current wallet's accounts are read by the app's readers, and the result reaches its row. */
    @Test
    fun theRouteReadsEveryAccountOfTheCurrentWallet() {
        val asked = fakeAave()
        openVault(wallet = true)
        goOnline()
        showRoute(market = true)

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("In Aave", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("$2,500.00", useUnmergedTree = true).fetchSemanticsNode()
        compose.onNodeWithText("Lumio cannot read positions on 36 listed apps.", substring = true).fetchSemanticsNode()
        assertEquals(PairFixtures.evmAccounts(2).map { it.address }, asked)
        // The figures are on the vault's board, which keeps them for a later read that fails.
        val wallet = PairedWallets.list(checkNotNull(app.vaultGate.openSession())).single()
        val kept = checkNotNull(app.lumioVault()).positionBoard(positionAccounts(wallet), emptyList())
        assertTrue(kept.positions.value.of("Aave") is PositionState.Has)
    }

    @Test
    fun theRouteMasksTheFiguresWhileBalancesAreHidden() {
        val asked = fakeAave()
        openVault(wallet = true, display = DisplaySettings(showAssets = false))
        goOnline()
        showRoute(market = true)

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("In Aave", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText(Masking.MASK, useUnmergedTree = true).fetchSemanticsNode()
        compose.onAllNodesWithText("$2,500.00", useUnmergedTree = true).assertCountEquals(0)
        assertTrue(asked.isNotEmpty())
    }

    /** The Explore note discloses, as a read starts, that Hyperliquid and Lighter receive the wallet's Ethereum account addresses. */
    @Test
    fun theExploreNoteSaysThatReadingPositionsSendsAddressesToHyperliquidAndLighter() {
        openVault(wallet = true)
        goOnline()
        val asked = fakePerps()
        showRoute(market = true)

        val sentence = "To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter."
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(sentence, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitUntil(timeoutMillis = 10_000) { asked.size == 4 }
        assertEquals(PairFixtures.evmAccounts(2).map { it.address }.toSet(), asked.toSet())
    }

    /**
     * The disclosure is on screen before any address is sent: the reader is not called until the disclosure is in the composition, nor on the
     * frame after that.
     */
    @Test
    fun theDisclosureIsShownBeforeAnyAddressIsSent() {
        openVault(wallet = true)
        goOnline()
        val sentence = "To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter."
        val called = CopyOnWriteArrayList<String>()
        val sent = CopyOnWriteArrayList<String>()
        val release = CountDownLatch(1)
        app.positionReadersOf = {
            listOf("Hyperliquid", "Lighter").map { name ->
                object : PositionReader {
                    override val app = name
                    override val family = ChainFamily.EVM

                    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
                        called += accounts.map { it.address }
                        // The fake reader suspends until the test has seen the disclosure node; only then can it send.
                        check(release.await(10, TimeUnit.SECONDS))
                        sent += accounts.map { it.address }
                        return PositionRead.Read(emptyList(), 1L)
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        showRoute(market = true)

        var frames = 0
        while (compose.onAllNodesWithText(sentence, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            assertTrue("the disclosure did not appear", frames++ < 200)
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        assertEquals("no reader may be called before the disclosure is shown", emptyList<String>(), called)
        assertEquals("no address may be sent before the disclosure is shown", emptyList<String>(), sent)
        // The screen's report lets the read start on the next frame, and the read then waits one frame, so the next frame calls no reader.
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertThrows("a reader was called on the frame after the disclosure", ComposeTimeoutException::class.java) {
            compose.waitUntil(timeoutMillis = 2_000) { called.isNotEmpty() }
        }
        compose.mainClock.autoAdvance = true
        release.countDown()
        compose.waitUntil(timeoutMillis = 10_000) { sent.size == 4 }
        assertTrue(compose.onAllNodesWithText(sentence, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    /** The disclosure stays on screen, and is reported as shown, when the address field replaces the Explore list with search results. */
    @Test
    fun theDisclosureStaysVisibleWhileTheSearchFieldHoldsText() {
        val sentence = "To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter."
        show(
            positions = Positions(mapOf("Hyperliquid" to PositionState.Loading), reading = true),
            initialText = "beefy.finance",
            addressReaders = listOf("Hyperliquid", "Lighter"),
        )

        compose.onNodeWithText("Open beefy.finance").fetchSemanticsNode()
        compose.onNodeWithText(sentence).fetchSemanticsNode()
        assertTrue("the search state did not report the disclosure", disclosed > 0)
    }

    /** With Ethereum switched off no address is sent to Hyperliquid or Lighter, so the note does not say it was. */
    @Test
    fun theAddressDisclosureIsNotShownWithEthereumOff() {
        openVault(wallet = true)
        EvmSettingsStore.write(checkNotNull(app.vaultGate.openSession()), EvmSettings(enabled = EvmSettings.DEFAULT_ENABLED - 1L))
        goOnline()
        val asked = fakePerps()
        showRoute(market = true)

        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Positions on a switched-off network are not read.", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText("To read positions, Lumio sends", substring = true, useUnmergedTree = true).assertCountEquals(0)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun theRouteAsksNothingOfflineAndSaysThatPositionsWereNotRead() {
        val asked = fakePerps()
        openVault(wallet = true)
        showRoute(market = true)

        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Some positions could not be read.", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals(emptyList<String>(), asked)
        compose.onAllNodesWithText("To read positions, Lumio sends", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    /** A category page opens with its own position read: the disclosure is shown while that read is starting. */
    @Test
    fun theCategoryRouteDisclosesTheAddressSendWhileItsReadStarts() {
        openVault(wallet = true)
        goOnline()
        val called = CopyOnWriteArrayList<String>()
        val release = CountDownLatch(1)
        val sent = CopyOnWriteArrayList<String>()
        app.positionReadersOf = {
            listOf("Hyperliquid", "Lighter").map { name ->
                object : PositionReader {
                    override val app = name
                    override val family = ChainFamily.EVM

                    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
                        called += accounts.map { it.address }
                        check(release.await(10, TimeUnit.SECONDS))
                        sent += accounts.map { it.address }
                        return PositionRead.Read(emptyList(), 1L)
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        showCategoryRoute()

        val sentence = "To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter."
        var frames = 0
        while (compose.onAllNodesWithText(sentence, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            assertTrue("the disclosure did not appear", frames++ < 200)
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        assertEquals("no reader may be called before the disclosure is shown", emptyList<String>(), called)
        assertEquals(emptyList<String>(), sent)
        compose.mainClock.autoAdvance = true
        release.countDown()
        compose.waitUntil(timeoutMillis = 10_000) { sent.size == 4 }
        assertTrue(compose.onAllNodesWithText(sentence, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    /** A chip with no app still reads positions, so its page discloses the address send and the read starts. */
    @Test
    fun aCategoryChipWithNoAppDisclosesTheAddressSendAndReads() {
        openVault(wallet = true)
        goOnline()
        val asked = fakePerps()
        showCategoryRoute(MarketCategory.RESTAKING, MarketChip.SOLANA)

        val sentence = "To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter."
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(sentence, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("No Solana App").fetchSemanticsNode()
        compose.waitUntil(timeoutMillis = 10_000) { asked.size == 4 }
    }

    @Test
    fun theTestnetSideAsksNothingAndShowsNoPositionNote() {
        val asked = fakeAave()
        openVault(wallet = true, side = NetworkMode.TESTNET)
        goOnline()
        showRoute(market = true)

        assertThrows(ComposeTimeoutException::class.java) { compose.waitUntil(timeoutMillis = 3_000) { asked.isNotEmpty() } }

        compose.onAllNodesWithText("positions", substring = true).assertCountEquals(0)
    }

    /** The note on Explore says that each app not read is marked in its category list. */
    @Test
    fun theCategoryRouteMarksTheAppsThatTheNoteCounts() {
        fakeAave()
        openVault(wallet = true)
        showCategoryRoute()

        assertRowNotRead("app.morpho.org · Positions not read")
        // Aave has a reader and a wallet to read, so its row is never marked as not read once its read has published. Until then its row has
        // no state yet, so the assertion waits for the line that the offline read shows: its figures could not be read.
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Positions could not be read", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText("app.aave.com · Positions not read").assertCountEquals(0)
    }

    /** With no paired wallet nothing is read, so a row of an app with a reader says so too. */
    @Test
    fun theCategoryRouteWithNoWalletSaysEveryAppIsNotRead() {
        fakeAave()
        openVault()
        showCategoryRoute()

        assertRowNotRead("app.aave.com · Positions not read")
    }

    /** A row takes its "Positions not read" line when the board publishes its state, so the check waits for the line before it looks. */
    private fun assertRowNotRead(row: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(row, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(row, useUnmergedTree = true).fetchSemanticsNode()
    }

    private fun showCategoryRoute(category: MarketCategory = MarketCategory.LEND_AND_BORROW, chip: MarketChip = MarketChip.ALL) {
        compose.setContent {
            ClearAirTheme {
                CategoryRoute(
                    navController = rememberNavController(),
                    gate = app.vaultGate,
                    selection = NetworkSelection(),
                    listVersion = 0,
                    category = category,
                    chip = chip,
                    onLock = {},
                )
            }
        }
    }

    /** A reader that exists but is not built here would leave its app "Positions not read". */
    @Test
    fun everyReaderIsBuiltForASessionAndNoneWithTheMarketplaceOff() {
        openVault()
        val session = checkNotNull(app.vaultGate.openSession())

        assertEquals(READ, positionReaders(app, session, marketplaceOn = true).map { it.app }.toSet())
        assertTrue(positionReaders(app, session, marketplaceOn = false).isEmpty())
    }

    /** Makes a reader of 2,500 USDC supplied to Aave the only one, and returns the addresses it was asked for. */
    private fun fakeAave(): List<String> {
        val asked = CopyOnWriteArrayList<String>()
        app.positionReadersOf = {
            listOf(
                object : PositionReader {
                    override val app = "Aave"
                    override val family = ChainFamily.EVM

                    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
                        asked += accounts.map { it.address }
                        return PositionRead.Read(listOf(Position.Supplied(accounts.first(), "USDC", BigDecimal("2500"), 2500.0)), 1L)
                    }
                },
            )
        }
        return asked
    }

    /** Makes Hyperliquid and Lighter the only readers, each finding nothing, and returns the addresses they were asked for. */
    private fun fakePerps(): List<String> {
        val asked = CopyOnWriteArrayList<String>()
        app.positionReadersOf = { session ->
            listOf("Hyperliquid", "Lighter").map { name ->
                object : PositionReader {
                    override val app = name
                    override val family = ChainFamily.EVM

                    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
                        if (1L !in EvmSettingsStore.read(session).enabled) return PositionRead.NetworkOff(listOf("Ethereum"))
                        asked += accounts.map { it.address }
                        return PositionRead.Read(emptyList(), 1L)
                    }
                }
            }
        }
        return asked
    }

    /** Robolectric starts with no network, and offline nothing is read. */
    private fun goOnline() {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(true)
        val internet = NetworkCapabilities()
        NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType).invoke(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(checkNotNull(manager.activeNetwork), internet)
    }

    private fun aave() = PositionState.Has(
        listOf(Position.Supplied(PositionAccount("Main", "0x1"), "USDC", BigDecimal("2500"), 2500.0)),
        atMs = 1L,
    )

    @Test
    fun aTaskNamesItsFirstThreeAppsAndCountsTheRest() {
        show()

        compose.onNodeWithText("Hyperliquid, Lighter, Aster and 6 more").fetchSemanticsNode()
        compose.onNodeWithText("Uniswap, PancakeSwap, 1inch and 12 more").fetchSemanticsNode()
        compose.onNodeWithText("Aave, Spark, Sky and 10 more").fetchSemanticsNode()
        compose.onNodeWithText("Lido, ether.fi, Rocket Pool and 4 more").fetchSemanticsNode()
        compose.onNodeWithText("Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets").fetchSemanticsNode()
    }

    @Test
    fun theSolanaChipShowsOnlySolanaApps() {
        show()

        compose.onNodeWithText("Solana").performClick()

        compose.onNodeWithText("Drift, Phoenix, Pacifica").fetchSemanticsNode()
        compose.onNodeWithText("Jupiter, Raydium, Orca and 1 more").fetchSemanticsNode()
        compose.onNodeWithText("Kamino, Jupiter Lend, Save").fetchSemanticsNode()
        compose.onNodeWithText("Jito, Sanctum, Marinade").fetchSemanticsNode()
        compose.onNodeWithText("Yield, NFTs, Names").fetchSemanticsNode()
        compose.onAllNodesWithText("Hyperliquid, Lighter, Aster and 6 more").assertCountEquals(0)
    }

    @Test
    fun aTaskWithNoAppUnderTheChipIsNotShown() {
        show(apps = MarketApps.ALL.filter { it.category != MarketCategory.STAKE || it.chainFamily == MarketChainFamily.ETHEREUM })

        compose.onNodeWithText("Solana").performClick()

        compose.onAllNodesWithText("Stake").assertCountEquals(0)
        compose.onNodeWithText("Lend and Borrow").fetchSemanticsNode()
    }

    /** The list of a release build holds the apps that passed the tests: a category with none of them is not offered. */
    @Test
    fun theReleaseListShowsItsFourTasksAndNoMoreRow() {
        show(apps = MarketApps.listed(debug = false))

        compose.onNodeWithText("Hyperliquid, Lighter, GMX").fetchSemanticsNode()
        listOf("Swap", "Lend and Borrow", "Stake").forEach { compose.onNodeWithText(it).fetchSemanticsNode() }
        compose.onAllNodesWithText("More").assertCountEquals(0)
    }

    @Test
    fun theBlocksAreInTheDesignOrder() {
        show(recent = listOf(RecentSite("beefy.finance", 1L)))

        val order = listOf(
            "Search or type a web address",
            "Trade Perps",
            "More",
            "Each app is another company's website. A listing is not a safety check.",
            "Network",
            "Recent",
            "Learn AirVault",
        )
        val tops = order.map { compose.onNodeWithText(it, ignoreCase = true).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun recentShowsAtMostFiveSitesAndUnlistedSitesSayNotInLumio() {
        val sites = (6 downTo 1).map { RecentSite("site$it.example", it.toLong()) }
        show(recent = sites)

        compose.onNodeWithText("Clear").fetchSemanticsNode()
        compose.onNodeWithText("site6.example").fetchSemanticsNode()
        compose.onNodeWithText("site2.example").fetchSemanticsNode()
        compose.onAllNodesWithText("site1.example").assertCountEquals(0)
        compose.onAllNodesWithText("Not in Lumio's list").assertCountEquals(5)
    }

    @Test
    fun aListedSiteInRecentIsItsAppWithOrWithoutWww() {
        show(recent = listOf(RecentSite("www.app.uniswap.org", 1L)))

        compose.onNodeWithText("app.uniswap.org").fetchSemanticsNode()
        compose.onAllNodesWithText("Not in Lumio's list").assertCountEquals(0)
    }

    @Test
    fun recentIsNotShownWhenItIsEmpty() {
        show(recent = emptyList())

        compose.onAllNodesWithText("Recent", ignoreCase = true).assertCountEquals(0)
        compose.onNodeWithText("Trade Perps").fetchSemanticsNode()
    }

    @Test
    fun theMarketplaceSwitchIsOn() {
        assertTrue(MARKETPLACE)
    }

    @Test
    fun withTheSwitchOffExploreDrawsThePlainPage() {
        openVault()
        showRoute(market = false)

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Data Providers", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }

        compose.onAllNodesWithText("Search or type a web address").assertCountEquals(0)
        compose.onAllNodesWithText("Trade Perps").assertCountEquals(0)
    }

    /** The clock is held, so nothing read after the first composition can reach the screen. */
    @Test
    fun theFirstFrameOfTheMarketWaitsForNoAnswer() {
        openVault()
        compose.mainClock.autoAdvance = false
        showRoute(market = true)

        compose.onNodeWithText("Search or type a web address").fetchSemanticsNode()
        compose.onNodeWithText("Trade Perps").fetchSemanticsNode()
        compose.onNodeWithText("How the Air Gap Works").fetchSemanticsNode()
    }

    /**
     * The app locks before the Explore reads run, so they reach a closed session. The session closes before the first composition, as in
     * LockedScreenReadsTest, so every read finds it closed whatever thread gets there first. A lock ends them quietly: nothing fails.
     */
    @Test
    fun aLockBeforeTheExploreReadsEndsThemQuietly() {
        openVault()
        val selection = NetworkSelection()
        // A lock cancels the vault's own work and then closes the session. The reads of the screen are not part of that work.
        checkNotNull(app.lumioVault()).scans.cancel()
        checkNotNull(app.vaultGate.openSession()).close()
        compose.setContent { ClearAirTheme { rememberExploreReads(app.vaultGate, selection, listVersion = 0) } }

        try {
            compose.waitUntil(timeoutMillis = 3_000) { false }
        } catch (expected: ComposeTimeoutException) {
            // The reads had their time and nothing failed.
        }
    }

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    private fun showRoute(market: Boolean) {
        compose.setContent {
            ClearAirTheme {
                val nav = rememberNavController()
                NavHost(navController = nav, startDestination = LumioRoute.EXPLORE) {
                    composable(LumioRoute.EXPLORE) {
                        ExploreRoute(navController = nav, gate = app.vaultGate, selection = NetworkSelection(), listVersion = 0, onLock = {}, market = market)
                    }
                }
            }
        }
    }

    /** Opens a vault, with a wallet of two Ethereum accounts paired when [wallet]. */
    private fun openVault(wallet: Boolean = false, side: NetworkMode? = null, display: DisplaySettings? = null) = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val opened = vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked
        if (wallet) {
            val accounts = listOf(PairFixtures.ethereumAccount(0, "Main"), PairFixtures.ethereumAccount(1, "Spare"))
            PairedWallets.save(opened.session, PairFixtures.payloadOf(accounts), nowMs = 100L)
        }
        side?.let { NetworkModeStore.write(opened.session, it) }
        display?.let { DisplaySettingsStore.write(opened.session, it) }
        assertTrue(app.vaultGate.adopt(opened.session, app.vaultGate.unlockEpoch()))
    }

    private companion object {
        /** The apps Lumio has a reader for. */
        val READ = setOf(
            "Hyperliquid", "Lighter", "GMX", "Aave", "Spark", "Compound", "Sky", "Kamino", "Lido", "ether.fi", "Rocket Pool", "Ethena", "Ondo", "Jito", "Marinade",
        )
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
