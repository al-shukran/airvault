package app.lensly.ui.screenshot

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.airvault.chains.bitcoin.bitcoinManifest
import app.lensly.app.AccountProfile
import app.lensly.app.BitcoinAccountRecord
import app.lensly.app.ProfileColour
import app.lensly.app.ProfileIcon
import app.lensly.app.WalletApp
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.app.WalletProfile
import app.lensly.app.WalletReviewRecord
import app.lensly.app.sign.ReviewKind
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.app.visualIdentity
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.update.RegistryUpdateException
import app.lensly.core.wallet.BulkCap
import app.lensly.ui.components.DialogConfirm
import app.lensly.ui.components.LenslyDialogPanel
import app.lensly.ui.components.LenslyScrim
import app.lensly.ui.components.LenslySheetPanel
import app.lensly.ui.home.AccountOptionsContent
import app.lensly.ui.home.AlgorandAccountsScreen
import app.lensly.ui.home.AppOptionsContent
import app.lensly.ui.home.AppUnreadableScreen
import app.lensly.ui.home.BitcoinAccountsScreen
import app.lensly.ui.home.BulkGenerateScreen
import app.lensly.ui.home.BulkTarget
import app.lensly.ui.home.DEFAULT_BITCOIN
import app.lensly.ui.home.DEFAULT_EVM
import app.lensly.ui.home.EthereumAccountsScreen
import app.lensly.ui.home.HOME_SCROLL_TAG
import app.lensly.ui.home.HomeReadiness
import app.lensly.ui.home.ImportState
import app.lensly.ui.home.RegistryImportScreen
import app.lensly.ui.home.SolanaAccountsScreen
import app.lensly.ui.home.WalletAppsScreen
import app.lensly.ui.home.WalletContextOptions
import app.lensly.ui.home.WalletDetailScreen
import app.lensly.ui.home.WalletHomeScreen
import app.lensly.ui.home.WalletOptionsContent
import app.lensly.ui.home.WalletsScreen
import app.lensly.ui.home.refusalReason
import app.lensly.ui.home.uninstallBody
import app.lensly.ui.home.uninstallTitle
import app.lensly.ui.settings.FailureCapChoice
import app.lensly.ui.theme.LenslyClearTheme
import fr.acinq.bitcoin.ByteVector
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Long enough for the Home sections to settle before the capture. */
private const val SETTLE_MS = 1_000L

/** The night theme of the same window: the system in its dark mode, for the screens the Lumen accounts shell and dock changed. */
private const val NIGHT_QUALIFIERS = "w720dp-h1600dp-port-night-mdpi"

/** The catalog import and unreadable-App goldens are drawn in the Lensly look approved on 2026-12-11. */
private val CLEAR_THEME: @Composable (@Composable () -> Unit) -> Unit = { LenslyClearTheme(content = it) }

/** The stress frame of the approved designs: a 360 by 800 dp phone at 200% text. */
private val STRESS_FRAME = DpSize(360.dp, 800.dp)

private fun ComposeContentTestRule.clearSnapshot(
    name: String,
    settleMs: Long = 0L,
    stress: Boolean = false,
    beforeCapture: ComposeContentTestRule.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    if (stress) {
        snapshot(name, settleMs, beforeCapture, CLEAR_THEME, STRESS_FRAME, fontScale = 2f, density = 2f, content = content)
    } else {
        snapshot(name, settleMs, beforeCapture, CLEAR_THEME, content = content)
    }
}

/** Scrolls the page's one scrolling column to its end. */
private fun ComposeContentTestRule.scrollToTheEnd() {
    onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
    mainClock.advanceTimeBy(SCROLL_SETTLE_MS)
    waitForIdle()
}

/** The moment every Home golden is read against, so the relative times on the goldens never change. */
private const val FIXED_NOW_MS = 1_800_000_000_000L
private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 3_600_000L
private const val DAY_MS = 86_400_000L

/** The swipes that bring the Home content to its end, and the fling each one is given to settle. */
private const val SCROLL_SWIPES = 10
private const val FLING_MS = 1_000L

/** The time the paused clock is advanced for a scroll to the end of a page to land. */
private const val SCROLL_SETTLE_MS = 1_000L

/**
 * The home screens, one snapshot per state: Home (no wallets, two, five, with the debug notice, with the signing chart empty, by status,
 * by network and over seven days, with a backup needed for one wallet and for several, and with the logo collage still because the
 * animations are off), the Wallets list (five),
 * wallet detail with its Apps and with Single Key, the Ethereum App (deriving, accounts, adding an account), the Bitcoin App (accounts
 * by script type and network, Single Key), the Solana and Algorand Apps (accounts), bulk generate (empty, ready, refused, running, failed),
 * catalog import (idle, checking, installed, refused), and the placeholder. The Home, Ethereum, Bitcoin, Solana and Algorand accounts
 * are also recorded in the night theme (`*_night`). Record with :app:recordRoborazziDebug.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreensScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val defaultZone: TimeZone = TimeZone.getDefault()

    @Before
    fun readTheChartInUtc() {
        // The chart's days are read in the device's zone, so the goldens read them in UTC and do not move with the machine.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreAnimators() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        TimeZone.setDefault(defaultZone)
    }

    @Test
    fun homeWithoutWallets() = compose.snapshot("home_no_wallets", settleMs = SETTLE_MS) {
        home(wallets = emptyList())
    }

    @Test
    fun homeWithTwoWallets() = compose.snapshot("home_two_wallets", settleMs = SETTLE_MS) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles)
    }

    @Test
    fun homeWithFiveWallets() = compose.snapshot("home_five_wallets", settleMs = SETTLE_MS) {
        home(wallets = sampleWallets(), profiles = sampleHomeProfiles)
    }

    @Test
    fun homeWithDebugNotice() = compose.snapshot("home_debug_notice", settleMs = SETTLE_MS) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, debugNotice = "Software keystore")
    }

    /** Home in the night theme, so the flat dock is checked on the dark surface too. */
    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun homeWithTwoWalletsNight() = compose.snapshot("home_two_wallets_night", settleMs = SETTLE_MS) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles)
    }

    /** Home with no record yet: the chart shows its placeholder line, and the one wallet is backed up, so no panel shows. */
    @Test
    fun homeChartBeforeAnySignature() = compose.snapshot("home_chart_empty", settleMs = SETTLE_MS) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = emptyList())
    }

    /** A first run: the one wallet is not backed up and nothing is signed, so Home shows the backup panel and the empty chart. */
    @Test
    fun homeFirstRunBeforeAnySignature() = compose.snapshot("home_first_run", settleMs = SETTLE_MS) {
        val wallets = sampleWallets().take(1).map { it.copy(seedBackedUp = false) }
        home(wallets = wallets, profiles = sampleHomeProfiles, recent = emptyList())
    }

    /** The chart over the last thirty days, stacked by status. */
    @Test
    fun homeChartByStatus() = compose.snapshot("home_chart_status", settleMs = SETTLE_MS) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }

    /** The chart stacked by network, once the App segment is chosen. */
    @Test
    fun homeChartByApp() = compose.snapshot(
        "home_chart_app",
        settleMs = SETTLE_MS,
        beforeCapture = { tap("App") },
    ) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }

    /** The chart over the last seven days, once that window is chosen. */
    @Test
    fun homeChartBySevenDays() = compose.snapshot(
        "home_chart_week",
        settleMs = SETTLE_MS,
        beforeCapture = { tap("7 days") },
    ) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }

    /** One wallet's seed is not backed up, so the backup panel sits under Scan to sign. */
    @Test
    fun homeBackupNeeded() = compose.snapshot("home_backup_needed", settleMs = SETTLE_MS) {
        val wallets = sampleWallets().take(2).mapIndexed { index, wallet -> if (index == 0) wallet.copy(seedBackedUp = false) else wallet }
        home(wallets = wallets, profiles = sampleHomeProfiles)
    }

    /** Several seeds are not backed up, so the panel counts them. */
    @Test
    fun homeBackupNeededForSeveralWallets() = compose.snapshot("home_backup_needed_many", settleMs = SETTLE_MS) {
        home(wallets = sampleWallets().map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles)
    }

    /** The confirmation after a pairing sits above the dock (PAIR-6, #3520). */
    @Test
    fun homeAfterPairing() = compose.snapshot("home_wallet_paired", settleMs = SETTLE_MS) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, notice = "Wallet Paired")
    }

    /** The backup panel on a 360 dp phone at 200% text (HOME-1, #3520). */
    @Test
    fun homeBackupNeededAtLargeText() = compose.snapshot(
        "home_backup_needed_many_stress",
        settleMs = SETTLE_MS,
        frame = STRESS_FRAME,
        fontScale = 2f,
        density = 2f,
    ) {
        home(wallets = sampleWallets().map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles)
    }

    /** Home scrolled to its end on a 360 dp phone at 200% text (HOME-1, #3520). */
    @Test
    fun homeScrolledToReadinessAtLargeText() = compose.snapshot(
        "home_readiness_stress",
        settleMs = SETTLE_MS,
        beforeCapture = { scrollHomeToEnd() },
        frame = STRESS_FRAME,
        fontScale = 2f,
        density = 2f,
    ) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, readiness = sampleReadiness.copy(lockout = FailureCapChoice.TEN_SECONDS))
    }

    /**
     * Home scrolled to its end, so Readiness is in view above the dock. The lockout here is one second, so its tile has the amber dot.
     */
    @Test
    fun homeScrolledToReadiness() = compose.snapshot(
        "home_readiness",
        settleMs = SETTLE_MS,
        beforeCapture = { scrollHomeToEnd() },
    ) {
        home(
            wallets = sampleWallets().take(2),
            profiles = sampleHomeProfiles,
            readiness = sampleReadiness.copy(lockout = FailureCapChoice.TEN_SECONDS),
        )
    }

    /** The logo collage with the system's animations off: its rows stay where they start, and the golden shows that frame. */
    @Test
    fun homeCollageWithAnimationsOff() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        compose.snapshot("home_collage_still", settleMs = SETTLE_MS, beforeCapture = { scrollHomeToEnd() }) {
            home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles)
        }
    }

    @Test
    fun walletsListWithFiveWallets() = compose.clearSnapshot("wallets_five_wallets", settleMs = SETTLE_MS) { walletsFive() }

    /**
     * The Wallets list with the Bitcoin record of the first wallet unreadable: its row names the App under its count line (#3045). The
     * unreadable-App goldens are drawn under LenslyClearTheme (#3507); the rest of each page keeps its look until its own phase.
     */
    @Test
    fun walletsListWithAnUnreadableApp() = compose.clearSnapshot("wallets_unreadable_app", settleMs = SETTLE_MS) { walletsWithAnUnreadableApp() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletsListWithAnUnreadableAppNight() = compose.clearSnapshot("wallets_unreadable_app_night", settleMs = SETTLE_MS) {
        walletsWithAnUnreadableApp()
    }

    /** The wallet page with its Bitcoin record unreadable: the Bitcoin row keeps its place, with "Could not be read" (#3045). */
    @Test
    fun walletDetailWithAnUnreadableApp() = compose.clearSnapshot("wallet_detail_unreadable_app") { detailWithAnUnreadableApp() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletDetailWithAnUnreadableAppNight() = compose.clearSnapshot("wallet_detail_unreadable_app_night") { detailWithAnUnreadableApp() }

    /** The page of the Bitcoin App whose record cannot be read: what happened, Set Up Bitcoin Again and Delete Wallet (#3045). */
    @Test
    fun appUnreadable() = compose.clearSnapshot("app_unreadable") { appUnreadablePage() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun appUnreadableNight() = compose.clearSnapshot("app_unreadable_night") { appUnreadablePage() }

    /** The same page at 200% text on a 360 dp phone, at its top and scrolled to its end. */
    @Test
    fun appUnreadableAtLargeText() = compose.clearSnapshot("app_unreadable_stress", stress = true) { appUnreadablePage() }

    @Test
    fun appUnreadableAtLargeTextEnd() = compose.clearSnapshot("app_unreadable_stress_end", stress = true, beforeCapture = { scrollToTheEnd() }) {
        appUnreadablePage()
    }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun appUnreadableAtLargeTextNight() = compose.clearSnapshot("app_unreadable_night_stress", stress = true) { appUnreadablePage() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun appUnreadableAtLargeTextNightEnd() = compose.clearSnapshot(
        "app_unreadable_night_stress_end",
        stress = true,
        beforeCapture = { scrollToTheEnd() },
    ) { appUnreadablePage() }

    @Test
    fun walletDetailWithApps() = compose.clearSnapshot("wallet_detail_apps") { detailWithApps() }

    @Test
    fun walletDetailSingleKey() = compose.clearSnapshot("wallet_detail_single_key") {
        detailWallet(wallet = sampleWallets()[2], bitcoinAccounts = 0)
    }

    @Test
    fun ethereumAppWhileAddressesDerive() = compose.clearSnapshot("ethereum_app_deriving") {
        ethereumApp(wallet = sampleWallets()[0], addresses = null)
    }

    @Test
    fun ethereumAppWithAccounts() = compose.clearSnapshot("ethereum_app_accounts") {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }

    @Test
    fun ethereumAppAddingAnAccount() = compose.clearSnapshot("ethereum_app_adding") {
        ethereumApp(wallet = sampleWallets()[0].copy(accountCount = 4), addresses = sampleAddresses)
    }

    @Test
    fun bitcoinAppWithAccounts() = compose.clearSnapshot("bitcoin_app_accounts") {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts)
    }

    @Test
    fun bitcoinAppSingleKey() = compose.clearSnapshot("bitcoin_app_single_key") {
        bitcoinApp(wallet = sampleWallets()[2], accounts = emptyList())
    }

    @Test
    fun solanaAppWithAccounts() = compose.clearSnapshot("solana_app_accounts") {
        solanaApp(wallet = sampleWallets()[0], addresses = sampleSolanaAddresses)
    }

    @Test
    fun algorandAppWithAccounts() = compose.clearSnapshot("algorand_app_accounts") {
        algorandApp(wallet = sampleWallets()[0], addresses = sampleAlgorandAddresses)
    }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun ethereumAppWithAccountsNight() = compose.clearSnapshot("ethereum_app_accounts_night") {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun bitcoinAppWithAccountsNight() = compose.clearSnapshot("bitcoin_app_accounts_night") {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts)
    }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun solanaAppWithAccountsNight() = compose.clearSnapshot("solana_app_accounts_night") {
        solanaApp(wallet = sampleWallets()[0], addresses = sampleSolanaAddresses)
    }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun algorandAppWithAccountsNight() = compose.clearSnapshot("algorand_app_accounts_night") {
        algorandApp(wallet = sampleWallets()[0], addresses = sampleAlgorandAddresses)
    }

    /** The Wallets list, the wallet page and the account lists at 200% text on a 360 dp phone, and by night (2026-12-11 look, #3509). */
    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletsListWithFiveWalletsNight() = compose.clearSnapshot("wallets_five_wallets_night", settleMs = SETTLE_MS) { walletsFive() }

    @Test
    fun walletsListWithFiveWalletsAtLargeText() = compose.clearSnapshot("wallets_five_wallets_stress", settleMs = SETTLE_MS, stress = true) { walletsFive() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletsListWithFiveWalletsAtLargeTextNight() =
        compose.clearSnapshot("wallets_five_wallets_night_stress", settleMs = SETTLE_MS, stress = true) { walletsFive() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletDetailWithAppsNight() = compose.clearSnapshot("wallet_detail_apps_night") { detailWithApps() }

    @Test
    fun walletDetailWithAppsAtLargeText() = compose.clearSnapshot("wallet_detail_apps_stress", stress = true) { detailWithApps() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletDetailWithAppsAtLargeTextNight() = compose.clearSnapshot("wallet_detail_apps_night_stress", stress = true) { detailWithApps() }

    @Test
    fun walletDetailSingleKeyAtLargeText() = compose.clearSnapshot("wallet_detail_single_key_stress", stress = true) {
        detailWallet(wallet = sampleWallets()[2], bitcoinAccounts = 0)
    }

    @Test
    fun ethereumAppWithAccountsAtLargeText() = compose.clearSnapshot("ethereum_app_accounts_stress", stress = true) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun ethereumAppWithAccountsAtLargeTextNight() = compose.clearSnapshot("ethereum_app_accounts_night_stress", stress = true) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }

    @Test
    fun bitcoinAppWithAccountsAtLargeText() = compose.clearSnapshot("bitcoin_app_accounts_stress", stress = true) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts)
    }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun bitcoinAppWithAccountsAtLargeTextNight() = compose.clearSnapshot("bitcoin_app_accounts_night_stress", stress = true) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts)
    }

    @Test
    fun solanaAppWithAccountsAtLargeText() = compose.clearSnapshot("solana_app_accounts_stress", stress = true) {
        solanaApp(wallet = sampleWallets()[0], addresses = sampleSolanaAddresses)
    }

    @Test
    fun algorandAppWithAccountsAtLargeText() = compose.clearSnapshot("algorand_app_accounts_stress", stress = true) {
        algorandApp(wallet = sampleWallets()[0], addresses = sampleAlgorandAddresses)
    }

    /** Manage apps (HOME-6) and its uninstall dialog (HOME-7), by day, by night and at large text. */
    @Test
    fun manageApps() = compose.clearSnapshot("wallet_apps") { manageAppsPage() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun manageAppsNight() = compose.clearSnapshot("wallet_apps_night") { manageAppsPage() }

    @Test
    fun manageAppsAtLargeText() = compose.clearSnapshot("wallet_apps_stress", stress = true) { manageAppsPage() }

    @Test
    fun uninstallDialog() = compose.clearSnapshot("wallet_apps_uninstall") { uninstallDialogPage() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun uninstallDialogNight() = compose.clearSnapshot("wallet_apps_uninstall_night") { uninstallDialogPage() }

    @Test
    fun uninstallDialogAtLargeText() = compose.clearSnapshot("wallet_apps_uninstall_stress", stress = true) { uninstallDialogPage() }

    /** The sheets, drawn in place of their windows over the page they open on: wallet context (Wallets), wallet options and its warning (HOME-5), App options (HOME-8) and account options (HOME-13). */
    @Test
    fun walletContextSheet() = compose.clearSnapshot("wallets_context_sheet") { walletContextSheetPage() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletContextSheetNight() = compose.clearSnapshot("wallets_context_sheet_night") { walletContextSheetPage() }

    @Test
    fun walletOptionsSheet() = compose.clearSnapshot("wallet_options_sheet") { walletOptionsSheetPage(confirming = false) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletOptionsSheetNight() = compose.clearSnapshot("wallet_options_sheet_night") { walletOptionsSheetPage(confirming = false) }

    @Test
    fun walletOptionsSheetAtLargeText() = compose.clearSnapshot("wallet_options_sheet_stress", stress = true) { walletOptionsSheetPage(confirming = false) }

    @Test
    fun walletSecretWarning() = compose.clearSnapshot("wallet_options_reveal") { walletOptionsSheetPage(confirming = true) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun walletSecretWarningNight() = compose.clearSnapshot("wallet_options_reveal_night") { walletOptionsSheetPage(confirming = true) }

    @Test
    fun walletSecretWarningAtLargeText() = compose.clearSnapshot("wallet_options_reveal_stress", stress = true) { walletOptionsSheetPage(confirming = true) }

    @Test
    fun appOptionsSheet() = compose.clearSnapshot("app_options_sheet") { appOptionsSheetPage() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun appOptionsSheetNight() = compose.clearSnapshot("app_options_sheet_night") { appOptionsSheetPage() }

    @Test
    fun appOptionsSheetAtLargeText() = compose.clearSnapshot("app_options_sheet_stress", stress = true) { appOptionsSheetPage() }

    @Test
    fun accountOptionsSheet() = compose.clearSnapshot("account_options_sheet") { accountOptionsSheetPage() }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun accountOptionsSheetNight() = compose.clearSnapshot("account_options_sheet_night") { accountOptionsSheetPage() }

    @Test
    fun accountOptionsSheetAtLargeText() = compose.clearSnapshot("account_options_sheet_stress", stress = true) { accountOptionsSheetPage() }

    @Test
    fun bulkGenerateWithoutACount() = compose.snapshot("bulk_generate_empty") {
        bulk(digits = "")
    }

    @Test
    fun bulkGenerateReady() = compose.snapshot("bulk_generate_ready") {
        bulk(digits = "20")
    }

    @Test
    fun bulkGenerateRefusesAboveTheCap() = compose.snapshot("bulk_generate_refused") {
        bulk(digits = "5000")
    }

    @Test
    fun bulkGenerateWhileRunning() = compose.snapshot("bulk_generate_running") {
        bulk(digits = "50", running = true, derived = 18)
    }

    @Test
    fun bulkGenerateAfterAFailedRun() = compose.snapshot("bulk_generate_failed") {
        bulk(digits = "20", failure = "Run failed. Nothing was saved")
    }

    @Test
    fun bulkGenerateBitcoinOnTestnet() = compose.snapshot("bulk_generate_bitcoin_testnet") {
        val testnet = bitcoinManifest.networks.single { it.testnet }
        bulk(digits = "3", chain = DEFAULT_BITCOIN.copy(network = testnet, scriptType = ScriptType.TAPROOT))
    }

    @Test
    fun bulkGenerateBitcoinRefusedForASingleKey() = compose.snapshot("bulk_generate_bitcoin_single_key") {
        bulk(digits = "1", chain = DEFAULT_BITCOIN, bitcoinAllowed = false)
    }

    // The catalog import goldens (#3507): day and night, each also at 200% text on a 360 dp phone, under LenslyClearTheme.

    @Test
    fun registryImportIdle() = compose.clearSnapshot("registry_import_idle") { registry(ImportState.Idle) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportIdleNight() = compose.clearSnapshot("registry_import_idle_night") { registry(ImportState.Idle) }

    @Test
    fun registryImportIdleAtLargeText() = compose.clearSnapshot("registry_import_idle_stress", stress = true) { registry(ImportState.Idle) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportIdleAtLargeTextNight() = compose.clearSnapshot("registry_import_idle_night_stress", stress = true) { registry(ImportState.Idle) }

    @Test
    fun registryImportChecking() = compose.clearSnapshot("registry_import_checking") { registry(ImportState.Checking) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportCheckingNight() = compose.clearSnapshot("registry_import_checking_night") { registry(ImportState.Checking) }

    @Test
    fun registryImportCheckingAtLargeText() = compose.clearSnapshot("registry_import_checking_stress", stress = true) { registry(ImportState.Checking) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportCheckingAtLargeTextNight() = compose.clearSnapshot("registry_import_checking_night_stress", stress = true) { registry(ImportState.Checking) }

    @Test
    fun registryImportInstalled() = compose.clearSnapshot("registry_import_installed") { registry(installedPackage()) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportInstalledNight() = compose.clearSnapshot("registry_import_installed_night") { registry(installedPackage()) }

    @Test
    fun registryImportInstalledAtLargeText() = compose.clearSnapshot("registry_import_installed_stress", stress = true) { registry(installedPackage()) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportInstalledAtLargeTextNight() = compose.clearSnapshot("registry_import_installed_night_stress", stress = true) { registry(installedPackage()) }

    @Test
    fun registryImportRefused() = compose.clearSnapshot("registry_import_refused") { registry(refusedBadSignature()) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportRefusedNight() = compose.clearSnapshot("registry_import_refused_night") { registry(refusedBadSignature()) }

    @Test
    fun registryImportRefusedAtLargeText() = compose.clearSnapshot("registry_import_refused_stress", stress = true) { registry(refusedBadSignature()) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportRefusedAtLargeTextNight() = compose.clearSnapshot("registry_import_refused_night_stress", stress = true) { registry(refusedBadSignature()) }

    @Test
    fun registryImportRefusedForANewerLensly() = compose.clearSnapshot("registry_import_refused_newer_lensly") { registry(refusedNewerLensly()) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportRefusedForANewerLenslyNight() = compose.clearSnapshot("registry_import_refused_newer_lensly_night") { registry(refusedNewerLensly()) }

    @Test
    fun registryImportRefusedForANewerLenslyAtLargeText() = compose.clearSnapshot("registry_import_refused_newer_lensly_stress", stress = true) { registry(refusedNewerLensly()) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportRefusedForANewerLenslyAtLargeTextNight() = compose.clearSnapshot("registry_import_refused_newer_lensly_night_stress", stress = true) { registry(refusedNewerLensly()) }

    @Test
    fun registryImportInstalledAtLargeTextEnd() = compose.clearSnapshot(
        "registry_import_installed_stress_end",
        stress = true,
        beforeCapture = { scrollToTheEnd() },
    ) { registry(installedPackage()) }

    @Test
    @Config(qualifiers = NIGHT_QUALIFIERS)
    fun registryImportInstalledAtLargeTextNightEnd() = compose.clearSnapshot(
        "registry_import_installed_night_stress_end",
        stress = true,
        beforeCapture = { scrollToTheEnd() },
    ) { registry(installedPackage()) }

    private fun installedPackage() = ImportState.Installed(sequence = 7, networks = listOf(linea), tokens = listOf(usdc), chains = listOf(linea))

    private fun refusedBadSignature() =
        ImportState.Refused("Signature check failed. The file was altered, or it was not signed with the release key.")

    /** A package that needs a newer schema, refused with the reason the import flow shows for it. */
    private fun refusedNewerLensly() = ImportState.Refused(refusalReason(RegistryUpdateException.Incompatible(required = 4, supported = 3)))

    @Composable
    private fun home(
        wallets: List<WalletMeta>,
        profiles: Map<String, WalletProfile> = emptyMap(),
        recent: List<WalletReviewRecord> = sampleActivity(),
        debugNotice: String? = null,
        readiness: HomeReadiness = sampleReadiness,
        notice: String? = null,
    ) {
        WalletHomeScreen(
            wallets = wallets,
            profiles = profiles,
            accounts = wallets.associate { it.id to it.accountCount },
            recent = recent,
            readiness = readiness,
            nowMs = FIXED_NOW_MS,
            onOpen = {},
            onEdit = {},
            onPair = {},
            onCreate = {},
            onRestore = {},
            onScan = {},
            onActivity = {},
            onWallets = {},
            onSettings = {},
            onLock = {},
            onStartPairing = {},
            onNetworks = {},
            onTokens = {},
            onCatalog = {},
            onLockout = {},
            onBackup = {},
            debugNotice = debugNotice,
            notice = notice,
        )
    }

    /**
     * Records over the last thirty days, with all three outcomes and five networks, so the status mode has something to stack. A record names
     * no network for the App mode, so every one of them falls into Other there.
     */
    private fun chartActivity(): List<WalletReviewRecord> {
        val networks = listOf("Ethereum", "Monad", "BNB Chain", "Base", "Arbitrum One")
        return (0 until 60).map { index ->
            val outcome = when {
                index % 9 == 0 -> ReviewOutcome.REFUSED
                index % 13 == 0 -> ReviewOutcome.CANCELLED
                else -> ReviewOutcome.SIGNED
            }
            val atMs = FIXED_NOW_MS - (index * 7 % 30) * DAY_MS - (index % 20) * HOUR_MS
            WalletReviewRecord(
                walletId = if (index % 2 == 0) "w1" else "w2",
                record = sampleRecord(atMs, outcome, networkName = networks[index % networks.size]),
            )
        }
    }

    /** The readiness as an installed catalog package reports it, so the version tile shows a sequence. */
    private val sampleReadiness = HomeReadiness(
        networkCount = 12,
        tokenCount = 48,
        catalogSequence = 3L,
        lockout = FailureCapChoice.DEFAULT,
    )

    /**
     * Three records of the session's wallets: a transfer, a refusal whose reason wraps onto a second line and ends with an ellipsis, and
     * a message. They are listed out of order, so the screen has to sort them.
     */
    private fun sampleActivity(): List<WalletReviewRecord> = listOf(
        WalletReviewRecord("w1", sampleRecord(FIXED_NOW_MS - 12 * MINUTE_MS, ReviewOutcome.SIGNED, function = "transfer", amount = "0.0100 MON")),
        WalletReviewRecord(
            "w2",
            sampleRecord(
                FIXED_NOW_MS - 3 * HOUR_MS,
                ReviewOutcome.REFUSED,
                refusal = "Chain 999999 is not in the registry, so this request cannot be checked before it is signed.",
            ),
        ),
        WalletReviewRecord("w1", sampleRecord(FIXED_NOW_MS - 26 * HOUR_MS, ReviewOutcome.SIGNED, kind = ReviewKind.MESSAGE)),
    ).reversed()

    private fun sampleRecord(
        atMs: Long,
        outcome: ReviewOutcome,
        kind: ReviewKind = ReviewKind.TRANSACTION,
        function: String? = null,
        amount: String? = null,
        refusal: String? = null,
        networkName: String = "Ethereum",
    ): ReviewRecord = ReviewRecord(
        atMs = atMs,
        outcome = outcome,
        kind = kind,
        networkName = networkName,
        accountIndex = 0,
        address = "0x00000000000000000000000000000000000000AA",
        function = function,
        to = null,
        amount = amount,
        tokenContract = null,
        fee = emptyList(),
        params = emptyList(),
        origin = null,
        refusal = refusal,
        dataHash = "00",
    )

    @Composable
    private fun walletsFive() {
        val wallets = sampleWallets()
        WalletsScreen(
            wallets = wallets,
            profiles = sampleHomeProfiles,
            accounts = wallets.associate { it.id to it.accountCount },
            onOpen = {},
            onEdit = {},
            onPair = {},
            onAdd = {},
            onBack = {},
        )
    }

    @Composable
    private fun detailWithApps() = detailWallet(
        wallet = sampleWallets()[0],
        bitcoinAccounts = sampleBitcoinAccounts.size,
        walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")),
    )

    @Composable
    private fun manageAppsPage() = WalletAppsScreen(
        accounts = mapOf(WalletApp.BITCOIN to 4, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0),
        onBack = {},
        onInstall = {},
        onUninstall = {},
    )

    /** [under] with [panel] over it on the scrim, the way a sheet window sits on its page. */
    @Composable
    private fun SheetOver(under: @Composable () -> Unit, panel: @Composable ColumnScope.() -> Unit) {
        Box(modifier = Modifier.fillMaxSize()) {
            under()
            Box(
                modifier = Modifier.fillMaxSize().background(LenslyScrim).padding(top = 56.dp),
                contentAlignment = Alignment.BottomCenter,
            ) { LenslySheetPanel(content = panel) }
        }
    }

    @Composable
    private fun uninstallDialogPage() {
        Box(modifier = Modifier.fillMaxSize()) {
            manageAppsPage()
            Box(
                modifier = Modifier.fillMaxSize().background(LenslyScrim).padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                LenslyDialogPanel(
                    title = uninstallTitle(WalletApp.BITCOIN),
                    body = uninstallBody(4),
                    dismissLabel = "Cancel",
                    confirmLabel = "Uninstall",
                    onDismiss = {},
                    onConfirm = {},
                    confirm = DialogConfirm.RoseText,
                )
            }
        }
    }

    @Composable
    private fun walletContextSheetPage() = SheetOver(under = { walletsFive() }) {
        WalletContextOptions(wallet = sampleWallets()[0], onOpen = {}, onEdit = {}, onPair = {})
    }

    @Composable
    private fun walletOptionsSheetPage(confirming: Boolean) = SheetOver(under = { detailWithApps() }) {
        WalletOptionsContent(
            name = sampleWallets()[0].name,
            identity = visualIdentity(ProfileColour.ORANGE, ProfileIcon.HOME, 0),
            singleKey = false,
            confirmingSecret = confirming,
        )
    }

    @Composable
    private fun appOptionsSheetPage() = SheetOver(under = { ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles) }) {
        AppOptionsContent(app = WalletApp.ETHEREUM, onGenerate = {}, onSelect = {}, onPair = {}, onScan = {})
    }

    @Composable
    private fun accountOptionsSheetPage() = SheetOver(under = { ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles) }) {
        AccountOptionsContent(
            name = "Main",
            identity = visualIdentity(ProfileColour.ORANGE, ProfileIcon.HOME, 0),
            address = sampleAddresses[0],
            onExport = {},
            onEdit = {},
        )
    }

    @Composable
    private fun walletsWithAnUnreadableApp() {
        val wallets = sampleWallets().mapIndexed { index, wallet -> if (index == 0) wallet.copy(unreadableApps = setOf(WalletApp.BITCOIN)) else wallet }
        WalletsScreen(
            wallets = wallets,
            profiles = sampleHomeProfiles,
            accounts = wallets.associate { it.id to it.accountCount },
            onOpen = {},
            onEdit = {},
            onPair = {},
            onAdd = {},
            onBack = {},
        )
    }

    @Composable
    private fun detailWithAnUnreadableApp() = detailWallet(
        wallet = sampleWallets()[0].copy(unreadableApps = setOf(WalletApp.BITCOIN)),
        bitcoinAccounts = 0,
        walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")),
    )

    @Composable
    private fun appUnreadablePage() = AppUnreadableScreen(
        app = WalletApp.BITCOIN,
        walletName = "Seed wallet",
        onBack = {},
        onSetUpAgain = {},
        onDeleteWallet = {},
    )

    @Composable
    private fun detailWallet(
        wallet: WalletMeta,
        bitcoinAccounts: Int,
        walletProfile: WalletProfile = WalletProfile(),
    ) {
        WalletDetailScreen(
            wallet = wallet,
            walletProfile = walletProfile,
            walletPosition = 0,
            accounts = mapOf(
                WalletApp.BITCOIN to bitcoinAccounts,
                WalletApp.ETHEREUM to wallet.accountCount,
                WalletApp.SOLANA to 0,
                WalletApp.ALGORAND to 0,
            ),
            onBack = {},
            onOpenApp = {},
            onManageApps = {},
            onShowSecret = {},
            onHistory = {},
            onEditWallet = {},
            onDeleteWallet = {},
        )
    }

    @Composable
    private fun ethereumApp(
        wallet: WalletMeta,
        addresses: List<String>?,
        profiles: Map<Int, AccountProfile> = emptyMap(),
    ) {
        EthereumAccountsScreen(
            wallet = wallet,
            addresses = addresses,
            accountProfiles = profiles,
            onBack = {},
            onAddAccount = {},
            onBulkGenerate = {},
            onPair = {},
            onScan = {},
            onEditAccount = {},
            onExportAccounts = {},
            onRenameAccounts = {},
            onStyleAccounts = {},
            onResetAccountNames = {},
        )
    }

    @Composable
    private fun bitcoinApp(wallet: WalletMeta, accounts: List<BitcoinAccountRecord>) {
        BitcoinAccountsScreen(
            wallet = wallet,
            accounts = accounts,
            onBack = {},
            onGenerate = {},
            onPair = {},
            onScan = {},
            onEditAccount = {},
        )
    }

    @Composable
    private fun solanaApp(wallet: WalletMeta, addresses: List<String>) {
        SolanaAccountsScreen(
            wallet = wallet,
            addresses = addresses,
            onBack = {},
            onAddAccount = {},
            onBulkGenerate = {},
            onPair = {},
            onScan = {},
        )
    }

    @Composable
    private fun algorandApp(wallet: WalletMeta, addresses: List<String>) {
        AlgorandAccountsScreen(
            wallet = wallet,
            addresses = addresses,
            onBack = {},
            onAddAccount = {},
            onBulkGenerate = {},
            onPair = {},
            onScan = {},
        )
    }

    @Composable
    private fun bulk(
        digits: String,
        running: Boolean = false,
        derived: Int = 0,
        failure: String? = null,
        chain: BulkTarget = DEFAULT_EVM,
        bitcoinAllowed: Boolean = true,
    ) {
        BulkGenerateScreen(
            existingAccounts = 3,
            autoNameBase = "Seed wallet",
            cap = BulkCap.HUNDRED,
            digits = digits,
            running = running,
            derived = derived,
            failure = failure,
            onDigits = {},
            onGenerate = {},
            onBack = {},
            chain = chain,
            bitcoinAllowed = bitcoinAllowed,
        )
    }

    @Composable
    private fun registry(state: ImportState) {
        RegistryImportScreen(
            state = state,
            onChooseFile = {},
            onBack = {},
        )
    }

    private fun sampleWallets(): List<WalletMeta> = listOf(
        WalletMeta(
            id = "w1",
            name = "Seed wallet",
            createdAtMs = 0L,
            deviceGenerated = true,
            accountCount = 3,
            masterFingerprintHex = "1a2b3c4d",
            accountKeys = emptyList(),
            kind = WalletKind.MNEMONIC,
            autoNameBase = "Seed wallet",
        ),
        WalletMeta(
            id = "w2",
            name = "Savings and everyday spending wallet",
            createdAtMs = 0L,
            deviceGenerated = false,
            accountCount = 12,
            masterFingerprintHex = "9f8e7d6c",
            accountKeys = emptyList(),
            kind = WalletKind.MNEMONIC,
            autoNameBase = "Savings",
        ),
        WalletMeta(
            id = "w3",
            name = "Hardware key",
            createdAtMs = 0L,
            deviceGenerated = false,
            accountCount = 1,
            masterFingerprintHex = null,
            accountKeys = emptyList(),
            kind = WalletKind.SINGLE_KEY,
            autoNameBase = "Hardware key",
        ),
        WalletMeta(
            id = "w4",
            name = "Cold storage",
            createdAtMs = 0L,
            deviceGenerated = true,
            accountCount = 2,
            masterFingerprintHex = "5e6f7a8b",
            accountKeys = emptyList(),
            kind = WalletKind.MNEMONIC,
            autoNameBase = "Cold storage",
        ),
        WalletMeta(
            id = "w5",
            name = "Trip",
            createdAtMs = 0L,
            deviceGenerated = false,
            accountCount = 1,
            masterFingerprintHex = "c0ffee42",
            accountKeys = emptyList(),
            kind = WalletKind.MNEMONIC,
            autoNameBase = "Trip",
        ),
    )

    /** Two wallets with their own look, so the art of a card shows a chosen colour as well as a generated one. */
    private val sampleHomeProfiles = mapOf(
        "w1" to WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday"),
        "w4" to WalletProfile(colour = ProfileColour.TEAL),
    )

    /** Two accounts in the group "Home", one ungrouped, so the detail shows both kinds of section. */
    private val sampleProfiles = mapOf(
        0 to AccountProfile(name = "Main", colour = ProfileColour.BLUE, icon = ProfileIcon.STAR, label = "Everyday", group = "Home"),
        1 to AccountProfile(name = "Savings", colour = ProfileColour.GREEN, group = "Home"),
        2 to AccountProfile(colour = ProfileColour.PINK, label = "Rent"),
    )

    private val sampleAddresses = listOf(
        "0xF278A1B2C3D4E5F60718293A4B5C6D7E8F901CDB",
        "0x9A3B7C1D2E4F50617283940A1B2C3D4E5F60B7E2",
        "0x4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F",
    )

    /** One Bitcoin account of each Script Type on mainnet and one on testnet4, so the filter and the network badges have rows to show. */
    /** The account key of the sample Bitcoin accounts, which are shown and never read back: each row shows the address its sample gives. */
    private val fixtureAccountKey = ByteVector(ByteArray(65))

    private val sampleBitcoinAccounts = listOf(
        BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.LEGACY, 0, fixtureAccountKey, "1Lgcy0000000000000000000000000000000"),
        BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.NESTED_SEGWIT, 0, fixtureAccountKey, "3Nst00000000000000000000000000000000"),
        BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 0, fixtureAccountKey, "bc1qnat00000000000000000000000000000000"),
        BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.TAPROOT, 0, fixtureAccountKey, "bc1ptap0000000000000000000000000000000000000000000000000000"),
        BitcoinAccountRecord(BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0, fixtureAccountKey, "tb1qnat00000000000000000000000000000000"),
    )

    /** Three Solana accounts, each a base58 public key of 44 characters, so the rows wrap the way a real address does. */
    private val sampleSolanaAddresses = listOf(
        "7vGkQ2mWxR9tLpBc4HnYd8JsFe5KaZu3TqVo6NiSyP1X",
        "DLs3Hw8EyNr6TbQm2KfZc9VgXp4JuAo7RiMt5WeCk1Bn",
        "9Fq2Tn6ZkLwY3rPd8XmHcVb5JsGa4EuRt7QoNi1KxWyS",
    )

    /** Two Algorand accounts, each a base32 address of 58 characters. */
    private val sampleAlgorandAddresses = listOf(
        "QZ3MXK7TPLVB2HYRW6NCDJ4FGSE5UAOIA2YT7BWM3XKQLZ4VHJ6RP5NCD2",
        "EJ5HRNWQ2KD7ZTXC3PLG6VMYSB4FAU2OQ7WRKN5XTJ3MDLC6HZGVY4PAS2",
    )

    private val linea = NetworkEntry(59144L, "Linea", "ETH", 18, FeeModel.L2_ROLLUP, "Lineascan", false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null)
    private val usdc = TokenEntry(59144L, "0x176211869ca2b568f2a7d4ee941e073a821ee1ff", "USDC", "USD Coin", 6)

    @Test
    fun homeWithoutWalletsVarstress() = compose.snapshot("home_no_wallets_stress", settleMs = SETTLE_MS, frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        home(wallets = emptyList())
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun homeWithoutWalletsVarnight() = compose.snapshot("home_no_wallets_night", settleMs = SETTLE_MS) {
        home(wallets = emptyList())
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun homeWithoutWalletsVarnightstress() = compose.snapshot("home_no_wallets_night_stress", settleMs = SETTLE_MS, frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        home(wallets = emptyList())
    }
}

/**
 * Taps the node with [text] and lets the frame the tap changes draw. The clock does not run on its own in these tests, so without the
 * advance the capture would show the screen from before the tap.
 */
private fun ComposeContentTestRule.tap(text: String) {
    onNodeWithText(text).performClick()
    mainClock.advanceTimeBy(SETTLE_MS)
    waitForIdle()
}

/** Swipes the Home content up until it stops, so its last section sits above the dock. */
private fun ComposeContentTestRule.scrollHomeToEnd() {
    repeat(SCROLL_SWIPES) {
        onNodeWithTag(HOME_SCROLL_TAG).performTouchInput {
            swipeUp(startY = height * 0.8f, endY = height * 0.2f, durationMillis = 200)
        }
        mainClock.advanceTimeBy(FLING_MS)
        waitForIdle()
    }
}
