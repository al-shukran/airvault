package app.lumio.ui.market

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.NetworkSelection
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.DisplaySettingsStore
import app.lumio.network.NetworkMode
import app.lumio.network.NetworkModeStore
import app.lumio.home.Masking
import app.lumio.market.MarketApp
import app.lumio.market.MarketApps
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChip
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.market.positions.PositionState
import app.lumio.market.positions.Positions
import app.lumio.marketRoutes
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.portfolio.ChainFamily
import app.lumio.ui.kit.RowStack
import java.io.File
import java.math.BigDecimal
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Position Details, and the options of a row with a position: the held press, the screen reader's actions and the keys. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PositionDetailTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    @After
    fun lock() {
        PairedWallets.onListRead = null
        app.vaultGate.lock()
    }

    private val at = 49_320_000L // 13:42 UTC
    private val demo = PositionAccount("Demo 0", "0x1")
    private var retried = 0
    private var opened = mutableListOf<String>()
    private var details = mutableListOf<String>()
    private var options = mutableListOf<String>()

    private fun named(name: String): MarketApp = MarketApps.ALL.first { it.name == name }

    private fun has(vararg positions: Position) = PositionState.Has(positions.toList(), at)

    private val aave = has(
        Position.Supplied(demo, "WETH", BigDecimal("3"), 12857.10),
        Position.Borrowed(demo, "USDC", BigDecimal("4000"), 4000.0),
        Position.HealthFactor(demo, "V3 Core", BigDecimal("2.678")),
    )

    private var detail by mutableStateOf<Pair<MarketApp, PositionState?>?>(null)
    private var shownAddressReaders by mutableStateOf(emptyList<String>())

    private fun showDetail(
        name: String,
        state: PositionState?,
        hidden: Boolean = false,
        offline: Boolean = false,
        reading: Boolean = false,
        nowMs: Long = at + 120_000L,
        fontScale: Float = 1f,
        addressReaders: List<String> = emptyList(),
    ) {
        detail = named(name) to state
        shownAddressReaders = addressReaders
        compose.setContent {
            ClearAirTheme {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                    val (shown, shownState) = checkNotNull(detail)
                    RowStack(Modifier.verticalScroll(rememberScrollState())) {
                        PositionDetailScreen(shown, shownState, hidden, offline, reading, nowMs, { retried++ }, ZoneId.of("UTC"), shownAddressReaders)
                        PositionDetailFooter(shown, onOpen = { opened += shown.name })
                    }
                }
            }
        }
    }

    private fun show(name: String, state: PositionState?) {
        detail = named(name) to state
        compose.waitForIdle()
    }

    private fun says(text: String, times: Int = 1) = compose.onAllNodesWithText(text, useUnmergedTree = true).assertCountEquals(times)

    @Test
    fun aLoanListsTheAccountNetworkEachFigureAndItsSource() {
        showDetail("Aave", aave)

        listOf(
            "app.aave.com", "Account", "Demo 0", "Network", "Ethereum", "Supplied", "3 WETH", "$12,857.10", "Borrowed", "4,000 USDC", "$4,000.00",
            "Health factor", "2.67", "Read from Ethereum · Updated 2 min ago", "Changes happen on app.aave.com. Signing happens on Lensly.",
        ).forEach { says(it) }
        compose.onNodeWithText("Open Aave").performClick()
        assertEquals(listOf("Aave"), opened)
    }

    @Test
    fun hiddenBalancesMaskAmountsAndKeepTheHealthFactor() {
        showDetail("Aave", aave, hidden = true)

        says(Masking.MASK, times = 2)
        says("2.67")
        listOf("3 WETH", "$12,857.10", "4,000 USDC", "$4,000.00").forEach { says(it, times = 0) }
    }

    @Test
    fun aTradeShowsSizeProfitAndLiquidationPrice() {
        showDetail(
            "Hyperliquid",
            has(
                Position.Perp(demo, "ETH", true, BigDecimal("2"), 214.30, 8571.40, 3410.0),
                Position.Perp(demo, "SOL", false, BigDecimal("10"), -36.80, 1842.0, null),
            ),
        )

        listOf("2 ETH", "$8,571.40", "+$214.30", "$3,410.00", "10 SOL", "$1,842.00", "−$36.80", "Ethereum").forEach { says(it) }
        compose.onNodeWithText("ETH · Long", ignoreCase = true).fetchSemanticsNode()
        compose.onNodeWithText("SOL · Short", ignoreCase = true).fetchSemanticsNode()
        says("Liquidation price")
        says("Read from Hyperliquid · Ethereum account addresses sent to Hyperliquid · Updated 2 min ago")
    }

    @Test
    fun hiddenBalancesKeepTheLiquidationPriceOfATrade() {
        showDetail("Hyperliquid", has(Position.Perp(demo, "ETH", true, BigDecimal("2"), 214.30, 8571.40, 3410.0)), hidden = true)

        says(Masking.MASK, times = 2)
        says("$3,410.00")
        listOf("2 ETH", "$8,571.40", "+$214.30").forEach { says(it, times = 0) }
    }

    /** A GMX trade does not say which of the reader's networks holds it, so none is named alone. */
    @Test
    fun aGmxTradeNamesEveryNetworkItMayBeOn() {
        showDetail("GMX", has(Position.Perp(demo, "BTC", true, BigDecimal("1"), null, null, null)))

        says("Arbitrum, Avalanche or MegaETH")
        says("Read from Arbitrum, Avalanche and MegaETH · Updated 2 min ago")
        says("Ethereum", times = 0)
        says("Profit or loss", times = 0)
        says("$0.00", times = 0)
    }

    @Test
    fun anAmountWithNoPriceStandsAloneAndEachAccountIsNamed() {
        val spare = PositionAccount("Spare", "0x2")
        showDetail(
            "Lido",
            has(Position.Staked(demo, "stETH", BigDecimal("4"), null), Position.Staked(spare, "stETH", BigDecimal("0.000000000000000001"), 0.000001)),
        )

        listOf("Demo 0", "Spare", "4 stETH", "< 0.00000001 stETH").forEach { says(it) }
        compose.onAllNodesWithText("$", substring = true).assertCountEquals(0)
    }

    @Test
    fun aLoanToValueNamesItsMarket() {
        showDetail("Kamino", has(Position.LoanToValue(demo, "Main Market", BigDecimal("26.2"))))

        says("Loan to value · Main Market")
        says("27%")
        says("Solana")
    }

    @Test
    fun earlierFiguresSayTheirTimeAndOfferRetryWhenOnline() {
        showDetail("Aave", aave.copy(readAgainFailed = true))

        says("! Aave could not be read again. These figures are as of 13:42.")
        says("Read from Ethereum · As of 13:42")
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun earlierFiguresOfflineOfferNoRetry() {
        showDetail("Aave", aave.copy(readAgainFailed = true), offline = true)

        says("! Aave could not be read again. These figures are as of 13:42.")
        says("Retry", times = 0)
    }

    @Test
    fun aStateWithoutFiguresShowsNoAmountAndNeverClaimsNothingWasFound() {
        showDetail("Aave", PositionState.Failed)
        says("! Positions could not be read.")
        says("No position found", times = 0)
        compose.onAllNodesWithText("No position", substring = true).assertCountEquals(0)

        listOf(
            PositionState.Loading to "Reading positions…",
            PositionState.NotRead to "Positions not read",
            PositionState.NetworkOff(listOf("Ethereum")) to "Ethereum is off",
            PositionState.None to "No position found in the Ethereum lending markets Lumio reads",
        ).forEach { (state, text) ->
            show("Aave", state)
            says(text)
            compose.onAllNodesWithText("$", substring = true).assertCountEquals(0)
        }
    }

    /** The address-send disclosure is on the body while a read starts and for each state with no figures, not only after a read. */
    @Test
    fun theAddressSendIsDisclosedWhileAReadStartsAndInEveryStartingState() {
        val disclosure = "To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter."
        showDetail("Hyperliquid", PositionState.Loading, addressReaders = listOf("Hyperliquid", "Lighter"))

        says(disclosure)
        says("Reading positions…")
        listOf(PositionState.Failed, PositionState.None, null).forEach { state ->
            show("Hyperliquid", state)
            says(disclosure)
        }
        show("Hyperliquid", PositionState.Loading)
        says(disclosure)
    }

    @Test
    fun noAddressDisclosureShowsWhenNoReadersReceiveAddresses() {
        showDetail("Hyperliquid", PositionState.Loading)

        says("Reading positions…")
        compose.onAllNodesWithText("To read positions, Lumio sends", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun atALargeFontTheNoteEndsTheBodyAndShowsOnce() {
        showDetail("Aave", aave, fontScale = 2f)

        val note = compose.onNodeWithText("Changes happen on app.aave.com. Signing happens on Lensly.")
        val source = compose.onNodeWithText("Read from Ethereum · Updated 2 min ago")
        assertTrue(note.fetchSemanticsNode().positionInRoot.y > source.fetchSemanticsNode().positionInRoot.y)
    }

    private val states = Positions(mapOf("Aave" to aave, "Spark" to PositionState.None))

    private fun showCategory() {
        compose.setContent {
            ClearAirTheme {
                RowStack(Modifier.verticalScroll(rememberScrollState())) {
                    CategoryScreen(
                        apps = MarketApps.ALL,
                        category = MarketCategory.LEND_AND_BORROW,
                        initialChip = MarketChip.ALL,
                        registry = app.registry,
                        positions = states,
                        onOpen = { opened += it.name },
                        onOptions = { options += it.name },
                        onDetails = { details += it.name },
                    )
                }
            }
        }
    }

    private fun row(name: String) = compose.onNodeWithText(name)

    private fun SemanticsNode.actionLabels() = config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    @Test
    fun aHeldPressOpensTheOptionsAndATapOpensTheApp() {
        showCategory()

        row("Aave").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(listOf("Aave"), options)
        assertEquals(emptyList<String>(), opened)

        row("Aave").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Aave"), opened)
    }

    @Test
    fun aScreenReaderReachesBothActionsWithoutHolding() {
        showCategory()
        val node = row("Aave").fetchSemanticsNode()

        assertEquals("Show options", node.config[SemanticsActions.OnLongClick].label)
        assertEquals(listOf("Open Aave", "Position Details"), node.actionLabels())
        node.config[SemanticsActions.CustomActions].forEach { action -> compose.runOnUiThread { action.action() } }

        assertEquals(listOf("Aave"), opened)
        assertEquals(listOf("Aave"), details)
    }

    /** TalkBack says a labelled node in place of what it holds, so a label above texts would leave the figures of a row unsaid. */
    @Test
    fun aScreenReaderHearsTheNetworkAfterTheNameAndKeepsTheFigures() {
        showCategory()
        val label = SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)
        val text = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

        compose.onAllNodes(label and hasAnyDescendant(text), useUnmergedTree = true).assertCountEquals(0)
        compose.onNode(hasText("Aave") and hasContentDescription("Aave, Ethereum"), useUnmergedTree = true).fetchSemanticsNode()
    }

    @Test
    fun aRowWithoutAPositionHasNoOptions() {
        showCategory()

        listOf("Spark", "Morpho").forEach { name ->
            val node = row(name).fetchSemanticsNode()
            assertEquals(emptyList<String>(), node.actionLabels())
            assertEquals(null, node.config.getOrNull(SemanticsActions.OnLongClick))
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theMenuKeyAndShiftF10OpenTheOptionsAndEnterOpensTheApp() {
        showCategory()
        row("Aave").requestFocus()

        row("Aave").performKeyInput { pressKey(Key.Menu) }
        assertEquals(listOf("Aave"), options)
        row("Aave").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }
        assertEquals(listOf("Aave", "Aave"), options)
        row("Aave").performKeyInput { pressKey(Key.F10) }
        assertEquals(2, options.size)
        row("Aave").performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf("Aave"), opened)
    }

    private lateinit var nav: NavHostController

    /** The category route with a vault, a paired wallet and a reader of Aave alone. */
    private fun showRoutes(
        waitFor: String = "Supplied 2,500 USDC",
        side: NetworkMode? = null,
        display: DisplaySettings? = null,
        holdWalletList: CountDownLatch? = null,
        answer: (List<PositionAccount>) -> PositionRead = { PositionRead.Read(listOf(supplied(it)), System.currentTimeMillis()) },
    ) {
        app.positionReadersOf = {
            listOf(
                object : PositionReader {
                    override val app = "Aave"
                    override val family = ChainFamily.EVM

                    override suspend fun read(accounts: List<PositionAccount>): PositionRead = answer(accounts)
                },
            )
        }
        openVault(side, display)
        holdWalletList?.let { hold -> PairedWallets.onListRead = { hold.await(30, TimeUnit.SECONDS); Unit } }
        goOnline()
        compose.setContent {
            ClearAirTheme {
                val controller = rememberNavController().also { nav = it }
                NavHost(navController = controller, startDestination = LumioRoute.category(MarketCategory.LEND_AND_BORROW, MarketChip.ALL)) {
                    marketRoutes(navController = controller, gate = app.vaultGate, selection = NetworkSelection(), listVersion = 0, onLock = {})
                }
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(waitFor, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun supplied(accounts: List<PositionAccount>) = Position.Supplied(accounts.first(), "USDC", BigDecimal("2500"), 2500.0)

    private fun holdAave() {
        row("Aave").performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private fun sheetIsShown(shown: Boolean) = says("app.aave.com · Ethereum", times = if (shown) 1 else 0)

    @Test
    fun theSheetNamesTheAppAndSwipeDownClosesIt() {
        showRoutes()
        holdAave()
        sheetIsShown(true)
        says("Open Aave")
        says("Position Details")

        compose.onNodeWithText("app.aave.com · Ethereum").performTouchInput { swipeDown(endY = bottom + 600f) }
        compose.waitForIdle()

        sheetIsShown(false)
    }

    @Test
    fun positionDetailsOpensFromTheSheetAndBackReturnsToTheCategory() {
        showRoutes()
        holdAave()
        compose.onNodeWithText("Position Details").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Read from Ethereum", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(LumioRoute.EXPLORE_POSITION, nav.currentDestination?.route)
        says("Main")
        says("2,500 USDC")

        compose.onNodeWithContentDescription("Back", substring = true).performClick()
        compose.waitForIdle()

        assertEquals(LumioRoute.EXPLORE_CATEGORY, nav.currentDestination?.route)
        sheetIsShown(false)
    }

    @Test
    fun positionDetailsDisclosesTheAddressSendWhileItsReadStarts() {
        val disclosure = "To read positions, Lumio sends every Ethereum account address to Hyperliquid and Lighter."
        val called = java.util.concurrent.CopyOnWriteArrayList<String>()
        val release = CountDownLatch(1)
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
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
        openVault(side = null, display = null)
        goOnline()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ClearAirTheme {
                val controller = rememberNavController().also { nav = it }
                NavHost(navController = controller, startDestination = LumioRoute.position("Hyperliquid")) {
                    marketRoutes(navController = controller, gate = app.vaultGate, selection = NetworkSelection(), listVersion = 0, onLock = {})
                }
            }
        }
        var frames = 0
        while (compose.onAllNodesWithText(disclosure, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            assertTrue("the disclosure did not appear", frames++ < 200)
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        says("Reading positions…")
        assertEquals("no reader may be called before the disclosure is shown", emptyList<String>(), called)
        assertEquals(emptyList<String>(), sent)
        compose.mainClock.autoAdvance = true
        release.countDown()
        compose.waitUntil(timeoutMillis = 10_000) { sent.size == 2 }
        says(disclosure)
    }

    @Test
    fun retryOnACategoryReadsAgain() {
        var reads = 0
        showRoutes(waitFor = "Positions could not be read.") { accounts ->
            if (reads++ == 0) PositionRead.Failed else PositionRead.Read(listOf(supplied(accounts)), System.currentTimeMillis())
        }

        compose.onNodeWithText("Retry").performClick()

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Supplied 2,500 USDC", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, reads)
    }

    @Test
    fun retryOnPositionDetailsReadsAgain() {
        var reads = 0
        showRoutes { accounts -> if (reads++ == 1) PositionRead.Failed else PositionRead.Read(listOf(supplied(accounts)), System.currentTimeMillis()) }
        holdAave()
        compose.onNodeWithText("Position Details").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Retry").performClick()

        compose.waitUntil(timeoutMillis = 10_000) {
            reads >= 3 &&
                compose.onAllNodesWithText("Reading again", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("Retry", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("2,500 USDC", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(3, reads)
        says("2,500 USDC")
    }

    @Test
    fun hiddenBalancesMaskTheCategoryPageAndPositionDetails() {
        showRoutes(waitFor = Masking.MASK, display = DisplaySettings(showAssets = false))
        says("2,500", times = 0)

        holdAave()
        compose.onNodeWithText("Position Details").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Read from Ethereum", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

        compose.onAllNodesWithText("2,500", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun theTestnetSideReadsNothingAndShowsNoFigure() {
        var reads = 0
        showRoutes(waitFor = "Positions not read", side = NetworkMode.TESTNET) { accounts ->
            reads++
            PositionRead.Read(listOf(supplied(accounts)), System.currentTimeMillis())
        }
        compose.waitForIdle()

        assertEquals(0, reads)
        compose.onAllNodesWithText("Supplied", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    /**
     * The paired wallets are still being read, so the app with a reader is being read too (#4258): neither its category row nor Position Details says
     * that its positions are not read.
     */
    @Test
    fun aReaderAppWhileThePairedWalletsAreReadIsNotSaidToBeUnread() {
        val hold = CountDownLatch(1)
        try {
            showRoutes(waitFor = "app.aave.com", holdWalletList = hold)
            compose.onAllNodesWithText("app.aave.com · Positions not read", useUnmergedTree = true).assertCountEquals(0)

            compose.runOnUiThread { nav.navigate(LumioRoute.position("Aave")) }
            compose.waitUntil(timeoutMillis = 10_000) { nav.currentDestination?.route == LumioRoute.EXPLORE_POSITION }
            compose.waitForIdle()
            compose.onAllNodesWithText("Positions not read", useUnmergedTree = true).assertCountEquals(0)
            assertTrue(compose.onAllNodesWithText("Reading positions…", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        } finally {
            hold.countDown()
        }
    }

    /** An app with no reader is not read, so Position Details says so, as the category row does. */
    @Test
    fun positionDetailsOfAnAppWithoutAReaderSaysItIsNotRead() {
        showRoutes()
        compose.runOnUiThread { nav.navigate(LumioRoute.position("Rocket Pool")) }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Open Rocket Pool").fetchSemanticsNodes().isNotEmpty() }
        says("Positions not read")
    }

    /** The testnet side reads nothing, so Position Details of an app with a reader says that its positions are not read. */
    @Test
    fun positionDetailsOfAReaderAppOnTheTestnetSideSaysItIsNotRead() {
        showRoutes(waitFor = "Positions not read", side = NetworkMode.TESTNET)
        compose.runOnUiThread { nav.navigate(LumioRoute.position("Aave")) }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Positions not read", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

        compose.onAllNodesWithText("Positions not read", useUnmergedTree = true).assertCountEquals(1)
    }

    /** While a reader's app is being read, Position Details says so and never that its positions are not read. */
    @Test
    fun positionDetailsOfAReaderAppBeingReadNeverSaysItIsNotRead() {
        val release = CountDownLatch(1)
        showRoutes(waitFor = "Reading positions…") { accounts ->
            release.await(30, TimeUnit.SECONDS)
            PositionRead.Read(listOf(supplied(accounts)), System.currentTimeMillis())
        }
        compose.runOnUiThread { nav.navigate(LumioRoute.position("Aave")) }
        compose.waitUntil(timeoutMillis = 10_000) {
            nav.currentDestination?.route == LumioRoute.EXPLORE_POSITION && compose.onAllNodesWithText("Reading positions…", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onAllNodesWithText("Positions not read", substring = true, useUnmergedTree = true).assertCountEquals(0)
        assertTrue(compose.onAllNodesWithText("Reading positions…", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        release.countDown()
    }

    /** The names of apps with a space or a dot reach Position Details whole. */
    @Test
    fun theRouteOfPositionDetailsKeepsTheNameOfItsApp() {
        showRoutes()
        listOf("Rocket Pool", "ether.fi").forEach { name ->
            compose.runOnUiThread { nav.navigate(LumioRoute.position(name)) }
            compose.waitForIdle()
            compose.onNodeWithText("Open $name").fetchSemanticsNode()
            compose.runOnUiThread { nav.popBackStack() }
            compose.waitForIdle()
        }
    }

    /** Robolectric starts with no network, and offline nothing is read. */
    private fun goOnline() {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(true)
        val internet = NetworkCapabilities()
        NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType).invoke(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(checkNotNull(manager.activeNetwork), internet)
    }

    private fun openVault(side: NetworkMode?, display: DisplaySettings?) = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val opened = vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked
        PairedWallets.save(opened.session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main"))), nowMs = 100L)
        side?.let { NetworkModeStore.write(opened.session, it) }
        display?.let { DisplaySettingsStore.write(opened.session, it) }
        assertTrue(app.vaultGate.adopt(opened.session, app.vaultGate.unlockEpoch()))
    }

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
