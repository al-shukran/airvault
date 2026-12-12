package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.export.PairingPayload
import app.lensly.ui.components.groupAddress
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnly
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lensly.core.registry.TokenEntry
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.gate.PolicyError
import app.lensly.ui.settings.ChangePasswordScreen
import app.lensly.ui.settings.ChangePasswordState
import app.lensly.ui.settings.ChangeStep
import app.lumio.btc.BtcAccountRef
import app.lumio.data.config.AutoLock
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.FiatCurrency
import app.lumio.data.config.FinishItem
import app.lumio.data.config.FinishSetup
import app.lumio.data.config.LockSettings
import app.lumio.data.config.TransactionSettings
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.PricePoint
import app.lumio.data.price.PriceSeries
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.evm.ChainRpcs
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.home.TokenAsset
import app.lumio.pair.ADDRESS_BOOK_ALICE
import app.lumio.pair.BtcAddressKeys
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallet
import app.lumio.network.NetworkMode
import app.lumio.ui.kit.LumioTab
import app.lumio.ui.kit.WalletEmblemTone
import app.lumio.ui.network.PanelWallet
import app.lumio.ui.shell.LumioRootScreen
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.pair.PairReviewScreen
import app.lumio.ui.settings.AboutSettingsPage
import app.lumio.ui.settings.BiometricSwitch
import app.lumio.ui.settings.BitcoinServersSettings
import app.lumio.ui.settings.CommentBackupRows
import app.lumio.ui.settings.DataProvidersScreen
import app.lumio.ui.settings.DisplaySettingsPage
import app.lumio.ui.settings.EvmSettingsSection
import app.lumio.ui.settings.LumioSettingsScreen
import app.lumio.ui.settings.NetworksSettingsPage
import app.lumio.ui.settings.SettingsFrame
import app.lumio.ui.settings.ProviderRow
import app.lumio.ui.settings.ProviderStatus
import app.lumio.ui.settings.SecuritySettingsPage
import app.lumio.ui.settings.SettingsFacts
import app.lumio.ui.settings.TransactionsSettingsPage
import app.lumio.ui.settings.WalletsSettings
import app.lumio.ui.settings.WalletSettingsPage
import app.lumio.ui.settings.WalletsSettingsPage
import app.lumio.ui.settings.settingsRows
import java.io.File
import java.math.BigInteger
import kotlin.math.sin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of Lumio's screens, one per screen, in the Lensly dark theme at the owner's phone size. They are recorded with
 * `:lumio:recordRoborazziDebug` and checked with `:lumio:verifyRoborazziDebug`. Each screen shows its fullest common state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LumioScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
    private val base = EvmChain(8453L, "Base", "ETH", 18, false, "https://basescan.org")
    private val arbitrum = EvmChain(42161L, "Arbitrum", "ETH", 18, false, "https://arbiscan.io")
    private val optimism = EvmChain(10L, "Optimism", "ETH", 18, false, "https://optimistic.etherscan.io")
    private val monad = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")
    private val chains = listOf(ethereum, base, arbitrum, optimism, monad)
    private val address = "0x" + "a1".repeat(20)

    @Test
    fun bitcoinSendForm() = compose.lumioSnapshot("bitcoin_send_form") {
        SendAmountPage(
            symbol = "BTC",
            toTitle = groupAddress(BTC_RECIPIENT),
            toDetail = "",
            toAddress = BTC_RECIPIENT,
            fromTitle = "Native SegWit",
            fromDetail = "0.0150 BTC available",
            asset = null,
            onAsset = null,
            amount = "0.0001",
            onAmount = {},
            amountError = null,
            leaves = "Leaves 0.0148 BTC after the fee",
            onUseMax = null,
            networkName = "Bitcoin Mainnet",
            feeText = "0.00000208 BTC",
            onFee = {},
            note = null,
            canReview = true,
            onReview = {},
            onChangeRecipient = {},
            backLabel = "Recipient",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** The App Password change screen as Lumio opens it. The screen takes no input in a golden, so its callbacks do nothing. */
    @Composable
    private fun LumioChangePasswordScreen(state: ChangePasswordState) {
        ChangePasswordScreen(state = state, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, onDone = {})
    }

    /** The top-level list: one row per page with its state, and the Developer row last, as the debug build shows it. */
    @Test
    fun settings() = compose.lumioSnapshot("settings", frame = frameSize, content = settingsScreen)

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun settingsLight() = compose.lumioSnapshot("settings_light", frame = frameSize, content = settingsScreen)

    /** The approved frames: the Finish Setting Up checklist has its device protection and pairing ticked, and the duress password open (2 of 3). */
    private val settingsFinish = FinishSetup(done = setOf(FinishItem.DEVICE_PROTECTION, FinishItem.PAIR))

    /** The approved frames' size: 360 x 740 dp, with the app's top bar and bottom navigation where the frame draws them. */
    private val frameSize = DpSize(360.dp, 740.dp)

    /** The paired days of the Wallets frames: noon UTC on 21 Nov and 18 Nov 2026. */
    private val paired21Nov = 1_795_262_400_000L
    private val paired18Nov = 1_795_003_200_000L

    /** Air 1 of the Wallets frames: 30 accounts in 4 Lensly apps (10 Ethereum, 2 Bitcoin, 12 Solana, 6 Algorand), and 14 Address Book entries. */
    private fun airOne(): PairedWallet = BtcAddressKeys.inOneRead {
        PairedWallet(
            id = "wallet-Demo",
            name = "Air 1",
            fingerprint = 0x1a2b3c4dL,
            createdAtMs = paired21Nov,
            evmAccounts = PairFixtures.evmAccounts(10),
            bitcoin = PairFixtures.allAccounts(PairFixtures.seed).take(2),
            solana = List(12) { index -> ByteArray(32) { index.toByte() } },
            algorand = List(6) { index -> ByteArray(32) { index.toByte() } },
            addressBook = List(14) { ADDRESS_BOOK_ALICE.copy(id = "entry-$it") },
        )
    }

    private val settingsScreen: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) {
                LumioRootScreen(
                    tab = LumioTab.SETTINGS,
                    mode = NetworkMode.MAINNET,
                    onMode = {},
                    panelWallets = listOf(PanelWallet(id = "air-1", name = "Air 1", detail = "", tone = WalletEmblemTone.BLUE)),
                    activeWalletId = "air-1",
                    onWallet = {},
                    testNetworks = 0,
                    networkSentence = "",
                    offline = null,
                    onTab = {},
                    onScan = {},
                    onTestNetworks = {},
                    onPair = {},
                    onLock = {},
                    search = { _ -> },
                ) {
                    settingsList()
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    @Composable
    private fun settingsList() {
        LumioSettingsScreen(
            rows = settingsRows(
                facts = SettingsFacts(
                    display = DisplaySettings(),
                    transactions = TransactionSettings(),
                    chainsOn = 3,
                    customBitcoin = false,
                    providersOn = 9,
                    providersTotal = 11,
                    wallets = 1,
                    addresses = 2,
                    finish = settingsFinish,
                ),
                gesture = EntryGesture.DOUBLE_TAP_HOLD,
                version = "0.1.0",
            ),
            finish = settingsFinish,
            onFinish = {},
            onOpen = {},
            onReset = {},
        )
    }

    @Test
    fun settingsDisplay() = compose.lumioSnapshot("settings_display", frame = frameSize) {
        DisplaySettingsPage(
            settings = DisplaySettings(),
            notice = null,
            onShowTotal = {}, onShowAssets = {},
            onCurrency = {},
            onTheme = {},
            onSmallBalance = {},
            offline = null, onLock = {}, onBack = {},
        )
    }

    @Test
    fun settingsDisplayEuro() = compose.lumioSnapshot("settings_display_euro") {
        DisplaySettingsPage(
            settings = DisplaySettings(currency = FiatCurrency.EUR, smallBalanceUsd = 5.0),
            notice = null,
            onShowTotal = {}, onShowAssets = {},
            onCurrency = {},
            onTheme = {},
            onSmallBalance = {},
            offline = null, onLock = {}, onBack = {},
        )
    }

    /** The Currency and Theme sheets open over the Display page, with its scrim, as the mock draws them. */
    @Test
    fun settingsDisplayCurrencySheet() = compose.lumioSnapshot("settings_display_currency_sheet", frame = frameSize, beforeCapture = { openSheet("Currency") }) {
        DisplaySettingsPage(
            settings = DisplaySettings(), notice = null, onShowTotal = {}, onShowAssets = {}, onCurrency = {}, onTheme = {}, onSmallBalance = {},
            offline = null, onLock = {}, onBack = {},
        )
    }

    @Test
    fun settingsDisplayThemeSheet() = compose.lumioSnapshot("settings_display_theme_sheet", beforeCapture = { openSheet("Theme") }) {
        DisplaySettingsPage(
            settings = DisplaySettings(), notice = null, onShowTotal = {}, onShowAssets = {}, onCurrency = {}, onTheme = {}, onSmallBalance = {},
            offline = null, onLock = {}, onBack = {},
        )
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.openSheet(row: String) {
        onNodeWithText(row).performClick()
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun settingsTransactions() = compose.lumioSnapshot("settings_transactions", frame = frameSize) {
        TransactionsSettingsPage(
            settings = TransactionSettings(),
            notice = null,
            onHideSpam = {},
            onLastChance = {},
            offline = null, onLock = {}, onBack = {},
            comments = { CommentBackupRows(onExport = {}, onImport = {}, notice = null) },
        )
    }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun settingsTransactionsLight() = compose.lumioSnapshot("settings_transactions_light", frame = frameSize) {
        TransactionsSettingsPage(
            settings = TransactionSettings(),
            notice = null,
            onHideSpam = {},
            onLastChance = {},
            offline = null, onLock = {}, onBack = {},
            comments = { CommentBackupRows(onExport = {}, onImport = {}, notice = null) },
        )
    }

    @Test
    fun settingsTransactionsSpamShownWaitsForSendNow() = compose.lumioSnapshot("settings_transactions_spam_shown") {
        TransactionsSettingsPage(
            settings = TransactionSettings(hideSpam = false, lastChanceSeconds = 0),
            notice = null,
            onHideSpam = {},
            onLastChance = {},
            offline = null, onLock = {}, onBack = {},
            comments = { CommentBackupRows(onExport = {}, onImport = {}, notice = null) },
        )
    }

    @Test
    fun settingsNetworks() = compose.lumioSnapshot("settings_networks", frame = frameSize, content = networksScreen)

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun settingsNetworksLight() = compose.lumioSnapshot("settings_networks_light", frame = frameSize, content = networksScreen)

    /** The Networks page of the approved frames: Base has its own RPC, Optimism is off, and Monad Testnet is where Send starts. */
    private val networksScreen: @Composable () -> Unit = {
        NetworksSettingsPage(
            offline = null, onLock = {}, onBack = {},
        ) {
            EvmSettingsSection(
                settings = EvmSettings(
                    enabled = setOf(1L, 8453L, 42161L, 10143L),
                    rpc = mapOf(8453L to ChainRpcs(custom = listOf("https://base.example.org"), active = "https://base.example.org")),
                ),
                chains = chains,
                logos = chainLogos,
                busy = false,
                notice = null,
                onAddressCount = {},
                onEnabled = { _, _ -> },
                onNetwork = {},
                onAddNetwork = {},
                onBitcoin = {},
            )
        }
    }

    @Test
    fun settingsBitcoinServers() = compose.lumioSnapshot("settings_bitcoin_servers") {
        SettingsFrame(title = "Bitcoin Servers", offline = null, onBack = {}, onLock = {}, backLabel = "Networks") {
            BitcoinServersSettings(
                mainnet = "https://mempool.space/api",
                testnet4 = "https://mempool.space/testnet4/api",
                indexer = "",
                error = null,
                onApply = { _, _ -> },
                onIndexer = {},
                onReset = {},
            )
        }
    }

    @Test
    fun settingsWallets() = compose.lumioSnapshot("settings_wallets", frame = frameSize, content = walletsScreen)

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun settingsWalletsLight() = compose.lumioSnapshot("settings_wallets_light", frame = frameSize, content = walletsScreen)

    /** The Wallets page of the approved frames p2-45, dark and light: Air 1 is active, and Air 2 follows it. */
    private val walletsScreen: @Composable () -> Unit = {
        WalletsSettingsPage(
            offline = null, onLock = {}, onBack = {},
            wallets = {
                WalletsSettings(
                    wallets = listOf(
                        airOne(),
                        PairedWallet(id = "wallet-Two", name = "Air 2", fingerprint = 0x2b3c4d5eL, createdAtMs = paired18Nov, evmAccounts = PairFixtures.evmAccounts(3), bitcoin = emptyList()),
                    ),
                    activeId = "wallet-Demo",
                    onOpen = {},
                    onPair = {},
                )
            },
        )
    }

    @Test
    fun settingsWallet() = compose.lumioSnapshot("settings_wallet", frame = frameSize) {
        WalletSettingsPage(
            wallet = airOne(),
            tone = WalletEmblemTone.BLUE, offline = null, onRePair = {}, onRemove = {}, onBack = {}, onLock = {},
        )
    }

    @Test
    fun settingsSecurity() = compose.lumioSnapshot("settings_security", frame = frameSize) {
        SecuritySettingsPage(
            // The locked mockup frame shows After 1 Minute, which is not the default, so the frame names it.
            lock = LockSettings(AutoLock.AFTER_ONE_MINUTE),
            biometric = BiometricSwitch(on = true, canEnable = true),
            onEntryGesture = {},
            onChangePassword = {},
            duressSet = false,
            onDuress = {},
            onBiometric = {},
            checkPassword = { PasswordCheck.Accepted },
            triesLeft = { null },
            onAutoLock = {},
            offline = null, onLock = {}, onBack = {},
        )
    }

    /** The Security page once the Duress Password is set: its row reads "Set" in ink, where it reads "Not Set" in the spark's text colour before. */
    @Test
    fun settingsSecurityDuressSet() = compose.lumioSnapshot("settings_security_duress_set") {
        SecuritySettingsPage(
            lock = LockSettings(AutoLock.AFTER_ONE_MINUTE),
            biometric = BiometricSwitch(on = true, canEnable = true),
            onEntryGesture = {},
            onChangePassword = {},
            duressSet = true,
            onDuress = {},
            onBiometric = {},
            checkPassword = { PasswordCheck.Accepted },
            triesLeft = { null },
            onAutoLock = {},
            offline = null, onLock = {}, onBack = {},
        )
    }

    @Test
    fun settingsSecuritySwitching() = compose.lumioSnapshot("settings_security_switching") {
        SecuritySettingsPage(
            lock = LockSettings(AutoLock.IMMEDIATELY),
            biometric = BiometricSwitch(on = true, canEnable = true),
            onEntryGesture = {},
            onChangePassword = {},
            duressSet = false,
            onDuress = {},
            onBiometric = {},
            checkPassword = { PasswordCheck.Accepted },
            triesLeft = { null },
            onAutoLock = {},
            offline = null, onLock = {}, onBack = {},
        )
    }

    /** The Auto-Lock sheet opens over the Security page, with its scrim, as the Currency sheet does over Display. */
    @Test
    fun settingsSecurityAutoLockSheet() = compose.lumioSnapshot("settings_security_auto_lock_sheet", beforeCapture = { openSheet("Auto-Lock") }) {
        SecuritySettingsPage(
            lock = LockSettings(AutoLock.AFTER_ONE_MINUTE),
            biometric = BiometricSwitch(on = true, canEnable = true),
            onEntryGesture = {},
            onChangePassword = {},
            duressSet = false,
            onDuress = {},
            onBiometric = {},
            checkPassword = { PasswordCheck.Accepted },
            triesLeft = { null },
            onAutoLock = {},
            offline = null, onLock = {}, onBack = {},
        )
    }

    /** The App Password change that Security opens: its first step, a refused new password, and the finished change. */
    @Test
    fun settingsChangePassword() = compose.lumioSnapshot("settings_change_password") {
        LumioChangePasswordScreen(ChangePasswordState(step = ChangeStep.Current, length = 6))
    }

    @Test
    fun settingsChangePasswordRefused() = compose.lumioSnapshot("settings_change_password_refused") {
        LumioChangePasswordScreen(ChangePasswordState(step = ChangeStep.New, length = 4, error = PolicyError.TooShort))
    }

    @Test
    fun settingsChangePasswordChanged() = compose.lumioSnapshot("settings_change_password_changed") {
        LumioChangePasswordScreen(ChangePasswordState(changed = true))
    }

    @Test
    fun settingsAbout() = compose.lumioSnapshot("settings_about", frame = frameSize) {
        AboutSettingsPage(version = "0.1.0", onLicences = {}, onAirGap = {}, offline = null, onLock = {}, onBack = {})
    }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun settingsAboutLight() = compose.lumioSnapshot("settings_about_light", frame = frameSize) {
        AboutSettingsPage(version = "0.1.0", onLicences = {}, onAirGap = {}, offline = null, onLock = {}, onBack = {})
    }

    /** The Data providers page with the rows of the approved frame p2-44. The frame's Solana group is not built, so the page ends at the Bitcoin group. */
    private val dataProvidersScreen: @Composable () -> Unit = {
        DataProvidersScreen(
            data = listOf(
                providerRow("blockscout", acceptsKey = false, status = ProviderStatus.Ready),
                providerRow("publicnode", acceptsKey = false, status = ProviderStatus.Ready),
                providerRow("etherscan", acceptsKey = true, status = ProviderStatus.NeedsKey),
                providerRow("mempool", acceptsKey = false, status = ProviderStatus.CircuitOpen(retryInMs = 20_000L)),
                providerRow("blockstream", acceptsKey = false, status = ProviderStatus.Ready),
            ),
            rpc = emptyList(),
            offline = null,
            onBack = {},
            onLock = {},
            onOpen = {},
            onReorder = { _, _ -> },
        )
    }

    @Test
    fun dataProviders() = compose.lumioSnapshot("data_providers", frame = frameSize, content = dataProvidersScreen)

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun dataProvidersLight() = compose.lumioSnapshot("data_providers_light", frame = frameSize, content = dataProvidersScreen)

    /** The Prices group alone, first on screen so the capture shows it: CoinGecko needs its key, DefiLlama is keyless and healthy. */
    @Test
    fun dataProvidersPrices() = compose.lumioSnapshot("data_providers_prices") {
        DataProvidersScreen(
            data = emptyList(),
            prices = listOf(
                providerRow("coingecko", acceptsKey = true, status = ProviderStatus.NeedsKey),
                providerRow("defillama", acceptsKey = false, status = ProviderStatus.Healthy(95.0)),
            ),
            rpc = emptyList(),
            offline = null,
            onBack = {},
            onLock = {},
            onOpen = {},
            onReorder = { _, _ -> },
        )
    }

    @Test
    fun pairReview() = compose.lumioSnapshot("pair_review", frame = DpSize(360.dp, 740.dp)) {
        PairReviewScreen(
            pairing = PairingPayload(
                fingerprint = 0x1a2b3c4dL,
                name = "Demo",
                autoNameBase = "Demo",
                accounts = listOf(PairFixtures.ethereumAccount(0, "Demo 0")),
            ),
            alreadyPaired = false,
            error = null,
            onSave = {},
            onLock = {},
            onCancel = {},
        )
    }

    /** The Ethereum account of the demo wallet, which the asset page's Send and Receive take at once. */

    /** A wave of prices around [base], one every [spacingMs], for the chart fixtures. */
    private fun assetSeries(base: Double, amplitude: Double, points: Int, spacingMs: Long): PriceSeries = PriceSeries(
        (0 until points).map { i -> PricePoint(NOW - (points - 1 - i) * spacingMs, base + amplitude * sin(i / 4.0)) },
    )

    /** A transaction of the Ethereum coin, or of [asset], on the demo wallet's address. */
    private fun assetTx(
        id: Int,
        direction: TxDirection,
        amountBaseUnits: String,
        timestampMs: Long,
        asset: TxAsset = TxAsset(null, "ETH", "Ether", 18),
    ) = LumioTx(
        id = "tx-$id",
        network = NetworkId(Networks.evm(1), testnet = false),
        account = address,
        hash = "0x" + "%064x".format(id),
        timestampMs = timestampMs,
        asset = asset,
        amount = BigInteger(amountBaseUnits),
        direction = direction,
        fee = null,
        counterparty = "0x" + "b2".repeat(20),
        status = TxStatus.CONFIRMED,
        confirmations = 100,
        inputData = null,
        memo = null,
    )

    /** The USDC contract on Ethereum, which Home lists as a token. */
    private val usdcMainnet = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"

    /** The registry of the shared assets, read the way the registry tests read it, so Home's goldens show the logos the app ships. */
    private val homeRegistry: Registry = RegistryLoader.load { path ->
        listOf("../shared/src/main/assets", "../shared/src/debug/assets")
            .map { File(it, path) }
            .firstOrNull(File::isFile)
            ?.readText()
    }

    /** The registry's token entries by asset ID, as Home keeps them. */
    private val homeTokenEntries: Map<String, TokenEntry> = homeRegistry.tokens().associateBy {
        TokenAsset.idOf(NetworkId(Networks.evm(it.chainId), testnet = false), it.contract)
    }

    /** The registry's network entries of the sample chains, so the Networks page draws the logos the app ships. */
    private val chainLogos: Map<Long, NetworkEntry> = listOf(ethereum, base, arbitrum, optimism, monad).mapNotNull { chain ->
        homeRegistry.network(chain.chainId)?.let { chain.chainId to it }
    }.toMap()

    /** The Bitcoin accounts of [network]: the four script types of the seed. */
    private fun bitcoinAccounts(network: BtcNetwork): List<BtcWatchOnlyAccount> = BtcWatchOnly.accounts(PairFixtures.seed, network)

    private fun providerRow(
        id: String,
        acceptsKey: Boolean,
        status: ProviderStatus,
        apiKey: String? = null,
    ) = ProviderRow(
        id = id,
        acceptsKey = acceptsKey,
        enabled = true,
        apiKey = apiKey,
        status = status,
    )

    private companion object {
        /** A fixed time for the reads, so the goldens do not change from day to day. */
        const val NOW = 1_800_000_000_000L
    }
}

private const val BTC_RECIPIENT = "bc1q9h7w3kx0g2lz8f5y6v4r0d8qsm3p2a7kxw5e"
