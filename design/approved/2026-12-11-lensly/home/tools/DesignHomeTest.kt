package app.lensly.ui.screenshot

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.update.RegistryUpdateException
import app.lensly.core.wallet.BulkCap
import app.lensly.ui.home.AlgorandAccountsScreen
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
import app.lensly.ui.home.WalletDetailScreen
import app.lensly.ui.home.WalletHomeScreen
import app.lensly.ui.home.WalletsScreen
import app.lensly.ui.home.refusalReason
import app.lensly.ui.settings.FailureCapChoice
import fr.acinq.bitcoin.ByteVector
import java.util.TimeZone
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.junit4.createComposeRule
import app.lensly.ui.home.ActivityScreen
import app.lensly.ui.home.WalletHistoryScreen
import app.lensly.ui.home.sampleActivity
import app.lensly.ui.home.sampleActivityProfiles
import app.lensly.ui.home.sampleHistory
import app.lensly.ui.home.sampleNetworks
import app.lensly.ui.home.sampleWallets
import java.util.Locale
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.addressKeyOf
import app.lensly.ui.settings.AddressBookField
import app.lensly.ui.settings.AddressBookFormScreen
import app.lensly.ui.settings.AddressBookScreen
import app.lensly.app.AccountDraft
import app.lensly.app.ProfileField
import app.lensly.app.StyleEdits
import app.lensly.app.StyleField
import app.lensly.app.TextEdit
import app.lensly.app.WalletProfileDraft
import app.lensly.ui.profile.AccountProfileScreen
import app.lensly.ui.profile.StyleAccountsScreen
import app.lensly.ui.profile.WalletProfileScreen
import app.lensly.app.export.AccountExportView
import app.lensly.core.registry.WalletEntry
import app.lensly.ui.flow.AccountExportScreen
import app.lensly.ui.flow.ConfirmPasswordScreen
import app.lensly.ui.flow.PairCode
import app.lensly.ui.flow.PairFormat
import app.lensly.ui.flow.PairLoading
import app.lensly.ui.flow.PairStep
import app.lensly.ui.flow.PairWizardScreen
import app.lensly.ui.shippedRegistry
import org.junit.Test
import org.junit.Rule
import org.junit.Before
import org.junit.runner.RunWith
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.theme.LumenTheme
import app.lensly.ui.wallet.PasswordStep
import app.lensly.ui.wallet.WalletNameScreen
import app.lensly.ui.qr.ScanFrame
import app.lensly.ui.home.WalletAppsScreen
import app.lensly.ui.home.sampleWallets as histWallets
import app.lensly.ui.home.sampleHistory as histRecords
import app.lensly.ui.home.sampleActivity as histActivity
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import java.io.File

private const val SETTLE_MS = 1_000L
private const val FIXED_NOW_MS = 1_800_000_000_000L
private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 3_600_000L
private const val DAY_MS = 86_400_000L

private const val CAROL_ADDRESS = "0x52908400098527886E0F7030069857D2E4169EE7"

private val listEntries = listOf(
    AddressBookEntry("entry-1", "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", "Alice", "Exchange deposit"),
    AddressBookEntry("entry-2", "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", "Bob", null),
    AddressBookEntry("entry-3", CAROL_ADDRESS, "Carol", "Cold storage"),
)



@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesignHomeTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun fix() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        java.util.Locale.setDefault(java.util.Locale.US)
    }

    private fun walk(n: SemanticsNode, out: StringBuilder) {
        val text = n.config.getOrNull(SemanticsProperties.EditableText)?.text ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" | ") { it.text }
        val desc = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" | ")
        val p = n.positionOnScreen
        val shown = n.boundsInRoot
        val dx = p.x - n.positionInRoot.x
        val dy = p.y - n.positionInRoot.y
        val click = n.config.getOrNull(SemanticsActions.OnClick) != null
        if (text != null || desc != null || click) {
            var style = ""
            val results = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            results.firstOrNull()?.let {
                val s = it.layoutInput.style
                style = "size=" + s.fontSize + " lh=" + s.lineHeight + " w=" + s.fontWeight?.weight + " color=" + s.color.value.toString(16).take(8) + " lines=" + it.lineCount
            }
            out.append("[" + (shown.left + dx).toInt() + "," + (shown.top + dy).toInt() + "," + (shown.right + dx).toInt() + "," + (shown.bottom + dy).toInt() + "] " + (if (click) "CLICK " else "") + (text?.let { "T=" + it.replace("\n", "\\n") } ?: "") + (desc?.let { " D=" + it } ?: "") + " " + style + "\n")
        }
        n.children.forEach { walk(it, out) }
    }

    private fun settle() {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) {
        val out = StringBuilder()
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        out.append("ROOTS " + roots.size + "\n")
        roots.forEach { walk(it, out) }
        File("shots").mkdirs()
        File("shots/$name.txt").writeText(out.toString())
        captureScreenRoboImage("shots/$name.png")
    }

    private fun shot(name: String, steps: List<ComposeContentTestRule.() -> Unit>, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    CompositionLocalProvider(LocalVaultLock provides {}) { content() }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
        steps.forEach { step ->
            compose.mainClock.autoAdvance = true
            compose.step()
            settle()
        }
        capture(name)
        val scrollable = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        var moved = false
        compose.mainClock.autoAdvance = true
        repeat(4) {
            val count = compose.onAllNodes(scrollable).fetchSemanticsNodes().size
            for (i in 0 until count) {
                val node = compose.onAllNodes(scrollable).fetchSemanticsNodes().getOrNull(i) ?: continue
                val range = node.config[SemanticsProperties.VerticalScrollAxisRange]
                if (range.maxValue() > range.value() + 4f) {
                    node.config.getOrNull(SemanticsActions.ScrollBy)?.action?.let { a -> compose.runOnUiThread { a(0f, 100_000f) } }
                    moved = true
                }
            }
            compose.waitForIdle()
        }
        if (moved) {
            settle()
            capture(name + "-end")
        }
    }

    @Composable
    private fun home(
        wallets: List<WalletMeta>,
        profiles: Map<String, WalletProfile> = emptyMap(),
        recent: List<WalletReviewRecord> = sampleActivity(),
        debugNotice: String? = null,
        readiness: HomeReadiness = sampleReadiness,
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
        WalletReviewRecord("w1", sampleRecord(FIXED_NOW_MS - 12 * MINUTE_MS, ReviewOutcome.SIGNED)),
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

    @Composable
    private fun pairWizard(
        step: PairStep,
        wallet: WalletMeta? = pairWallets.first(),
        format: PairFormat? = null,
        walletEntry: WalletEntry? = null,
        frames: List<String>? = null,
    ) {
        PairWizardScreen(
            step = step,
            wallets = pairWallets,
            profiles = emptyMap(),
            accounts = pairWallets.associate { it.id to it.accountCount },
            wallet = wallet,
            format = format,
            walletEntry = walletEntry,
            code = frames?.let { PairCode.Frames(it) },
            onPickWallet = {},
            onPickFormat = {},
            onShowCode = {},
            onDone = {},
            onBack = {},
        )
    }

    /** Two Mnemonic wallets and a Single Key. The picker lists all three, and the single-key notice uses the last. */
    private val pairWallets = listOf(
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
            name = "Savings",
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
    )

    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun hmany_d() = shot("hmany-d", listOf()) {
        home(wallets = sampleWallets().map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun hmany_n() = shot("hmany-n", listOf()) {
        home(wallets = sampleWallets().map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun hmany_s() = shot("hmany-s", listOf()) {
        home(wallets = sampleWallets().map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun hmany_sn() = shot("hmany-sn", listOf()) {
        home(wallets = sampleWallets().map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun hdebug_d() = shot("hdebug-d", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, debugNotice = "Software keystore")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun hdebug_n() = shot("hdebug-n", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, debugNotice = "Software keystore")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun hdebug_s() = shot("hdebug-s", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, debugNotice = "Software keystore")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun hdebug_sn() = shot("hdebug-sn", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, debugNotice = "Software keystore")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun hfirst_d() = shot("hfirst-d", listOf()) {
        home(wallets = sampleWallets().take(1).map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles, recent = emptyList())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun hfirst_n() = shot("hfirst-n", listOf()) {
        home(wallets = sampleWallets().take(1).map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles, recent = emptyList())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun hfirst_s() = shot("hfirst-s", listOf()) {
        home(wallets = sampleWallets().take(1).map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles, recent = emptyList())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun hfirst_sn() = shot("hfirst-sn", listOf()) {
        home(wallets = sampleWallets().take(1).map { it.copy(seedBackedUp = false) }, profiles = sampleHomeProfiles, recent = emptyList())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun hready_d() = shot("hready-d", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, readiness = sampleReadiness.copy(lockout = FailureCapChoice.TEN_SECONDS))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun hready_n() = shot("hready-n", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, readiness = sampleReadiness.copy(lockout = FailureCapChoice.TEN_SECONDS))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun hready_s() = shot("hready-s", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, readiness = sampleReadiness.copy(lockout = FailureCapChoice.TEN_SECONDS))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun hready_sn() = shot("hready-sn", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, readiness = sampleReadiness.copy(lockout = FailureCapChoice.TEN_SECONDS))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun hpaired_d() = shot("hpaired-d", listOf()) {
        WalletHomeScreen(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, accounts = sampleWallets().take(2).associate { it.id to it.accountCount }, recent = sampleActivity(), readiness = sampleReadiness, nowMs = FIXED_NOW_MS, onOpen = {}, onEdit = {}, onPair = {}, onCreate = {}, onRestore = {}, onScan = {}, onActivity = {}, onWallets = {}, onSettings = {}, onLock = {}, onStartPairing = {}, onNetworks = {}, onTokens = {}, onCatalog = {}, onLockout = {}, onBackup = {}, notice = "Wallet Paired")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun hpaired_n() = shot("hpaired-n", listOf()) {
        WalletHomeScreen(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, accounts = sampleWallets().take(2).associate { it.id to it.accountCount }, recent = sampleActivity(), readiness = sampleReadiness, nowMs = FIXED_NOW_MS, onOpen = {}, onEdit = {}, onPair = {}, onCreate = {}, onRestore = {}, onScan = {}, onActivity = {}, onWallets = {}, onSettings = {}, onLock = {}, onStartPairing = {}, onNetworks = {}, onTokens = {}, onCatalog = {}, onLockout = {}, onBackup = {}, notice = "Wallet Paired")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun hpaired_s() = shot("hpaired-s", listOf()) {
        WalletHomeScreen(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, accounts = sampleWallets().take(2).associate { it.id to it.accountCount }, recent = sampleActivity(), readiness = sampleReadiness, nowMs = FIXED_NOW_MS, onOpen = {}, onEdit = {}, onPair = {}, onCreate = {}, onRestore = {}, onScan = {}, onActivity = {}, onWallets = {}, onSettings = {}, onLock = {}, onStartPairing = {}, onNetworks = {}, onTokens = {}, onCatalog = {}, onLockout = {}, onBackup = {}, notice = "Wallet Paired")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun hpaired_sn() = shot("hpaired-sn", listOf()) {
        WalletHomeScreen(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, accounts = sampleWallets().take(2).associate { it.id to it.accountCount }, recent = sampleActivity(), readiness = sampleReadiness, nowMs = FIXED_NOW_MS, onOpen = {}, onEdit = {}, onPair = {}, onCreate = {}, onRestore = {}, onScan = {}, onActivity = {}, onWallets = {}, onSettings = {}, onLock = {}, onStartPairing = {}, onNetworks = {}, onTokens = {}, onCatalog = {}, onLockout = {}, onBackup = {}, notice = "Wallet Paired")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun cempty_d() = shot("cempty-d", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = emptyList())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun cempty_n() = shot("cempty-n", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = emptyList())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun cempty_s() = shot("cempty-s", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = emptyList())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun cempty_sn() = shot("cempty-sn", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = emptyList())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun cstatus_d() = shot("cstatus-d", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun cstatus_n() = shot("cstatus-n", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun cstatus_s() = shot("cstatus-s", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun cstatus_sn() = shot("cstatus-sn", listOf()) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun capp_d() = shot("capp-d", listOf({ onAllNodesWithText("App").onFirst().performClick(); Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun capp_n() = shot("capp-n", listOf({ onAllNodesWithText("App").onFirst().performClick(); Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun capp_s() = shot("capp-s", listOf({ onAllNodesWithText("App").onFirst().performClick(); Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun capp_sn() = shot("capp-sn", listOf({ onAllNodesWithText("App").onFirst().performClick(); Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun cweek_d() = shot("cweek-d", listOf({ onAllNodesWithText("7 days").onFirst().performClick(); Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun cweek_n() = shot("cweek-n", listOf({ onAllNodesWithText("7 days").onFirst().performClick(); Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun cweek_s() = shot("cweek-s", listOf({ onAllNodesWithText("7 days").onFirst().performClick(); Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun cweek_sn() = shot("cweek-sn", listOf({ onAllNodesWithText("7 days").onFirst().performClick(); Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles, recent = chartActivity())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun ctx_d() = shot("ctx-d", listOf({ onAllNodesWithText("Seed wallet").onLast().performScrollTo(); Unit }, { onAllNodesWithText("Seed wallet").onLast().performTouchInput { longClick() }; Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun ctx_n() = shot("ctx-n", listOf({ onAllNodesWithText("Seed wallet").onLast().performScrollTo(); Unit }, { onAllNodesWithText("Seed wallet").onLast().performTouchInput { longClick() }; Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun ctx_s() = shot("ctx-s", listOf({ onAllNodesWithText("Seed wallet").onLast().performScrollTo(); Unit }, { onAllNodesWithText("Seed wallet").onLast().performTouchInput { longClick() }; Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun ctx_sn() = shot("ctx-sn", listOf({ onAllNodesWithText("Seed wallet").onLast().performScrollTo(); Unit }, { onAllNodesWithText("Seed wallet").onLast().performTouchInput { longClick() }; Unit })) {
        home(wallets = sampleWallets().take(2), profiles = sampleHomeProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun wallets_d() = shot("wallets-d", listOf()) {
        WalletsScreen(wallets = sampleWallets(), profiles = sampleHomeProfiles, accounts = sampleWallets().associate { it.id to it.accountCount }, onOpen = {}, onEdit = {}, onPair = {}, onAdd = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun wallets_n() = shot("wallets-n", listOf()) {
        WalletsScreen(wallets = sampleWallets(), profiles = sampleHomeProfiles, accounts = sampleWallets().associate { it.id to it.accountCount }, onOpen = {}, onEdit = {}, onPair = {}, onAdd = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun wallets_s() = shot("wallets-s", listOf()) {
        WalletsScreen(wallets = sampleWallets(), profiles = sampleHomeProfiles, accounts = sampleWallets().associate { it.id to it.accountCount }, onOpen = {}, onEdit = {}, onPair = {}, onAdd = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun wallets_sn() = shot("wallets-sn", listOf()) {
        WalletsScreen(wallets = sampleWallets(), profiles = sampleHomeProfiles, accounts = sampleWallets().associate { it.id to it.accountCount }, onOpen = {}, onEdit = {}, onPair = {}, onAdd = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun walletsbad_d() = shot("walletsbad-d", listOf()) {
        walletsWithAnUnreadableApp()
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun walletsbad_n() = shot("walletsbad-n", listOf()) {
        walletsWithAnUnreadableApp()
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun walletsbad_s() = shot("walletsbad-s", listOf()) {
        walletsWithAnUnreadableApp()
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun walletsbad_sn() = shot("walletsbad-sn", listOf()) {
        walletsWithAnUnreadableApp()
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun detail_d() = shot("detail-d", listOf()) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun detail_n() = shot("detail-n", listOf()) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun detail_s() = shot("detail-s", listOf()) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun detail_sn() = shot("detail-sn", listOf()) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun detailkey_d() = shot("detailkey-d", listOf()) {
        detailWallet(wallet = sampleWallets()[2], bitcoinAccounts = 0)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun detailkey_n() = shot("detailkey-n", listOf()) {
        detailWallet(wallet = sampleWallets()[2], bitcoinAccounts = 0)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun detailkey_s() = shot("detailkey-s", listOf()) {
        detailWallet(wallet = sampleWallets()[2], bitcoinAccounts = 0)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun detailkey_sn() = shot("detailkey-sn", listOf()) {
        detailWallet(wallet = sampleWallets()[2], bitcoinAccounts = 0)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun detailbad_d() = shot("detailbad-d", listOf()) {
        detailWithAnUnreadableApp()
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun detailbad_n() = shot("detailbad-n", listOf()) {
        detailWithAnUnreadableApp()
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun detailbad_s() = shot("detailbad-s", listOf()) {
        detailWithAnUnreadableApp()
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun detailbad_sn() = shot("detailbad-sn", listOf()) {
        detailWithAnUnreadableApp()
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun detailnone_d() = shot("detailnone-d", listOf()) {
        WalletDetailScreen(wallet = sampleWallets()[0], walletProfile = WalletProfile(), walletPosition = 0, accounts = emptyMap(), onBack = {}, onOpenApp = {}, onManageApps = {}, onShowSecret = {}, onHistory = {}, onEditWallet = {}, onDeleteWallet = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun detailnone_n() = shot("detailnone-n", listOf()) {
        WalletDetailScreen(wallet = sampleWallets()[0], walletProfile = WalletProfile(), walletPosition = 0, accounts = emptyMap(), onBack = {}, onOpenApp = {}, onManageApps = {}, onShowSecret = {}, onHistory = {}, onEditWallet = {}, onDeleteWallet = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun detailnone_s() = shot("detailnone-s", listOf()) {
        WalletDetailScreen(wallet = sampleWallets()[0], walletProfile = WalletProfile(), walletPosition = 0, accounts = emptyMap(), onBack = {}, onOpenApp = {}, onManageApps = {}, onShowSecret = {}, onHistory = {}, onEditWallet = {}, onDeleteWallet = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun detailnone_sn() = shot("detailnone-sn", listOf()) {
        WalletDetailScreen(wallet = sampleWallets()[0], walletProfile = WalletProfile(), walletPosition = 0, accounts = emptyMap(), onBack = {}, onOpenApp = {}, onManageApps = {}, onShowSecret = {}, onHistory = {}, onEditWallet = {}, onDeleteWallet = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun wopts_d() = shot("wopts-d", listOf({ onAllNodesWithContentDescription("Wallet options").onFirst().performClick(); Unit })) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun wopts_n() = shot("wopts-n", listOf({ onAllNodesWithContentDescription("Wallet options").onFirst().performClick(); Unit })) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun wopts_s() = shot("wopts-s", listOf({ onAllNodesWithContentDescription("Wallet options").onFirst().performClick(); Unit })) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun wopts_sn() = shot("wopts-sn", listOf({ onAllNodesWithContentDescription("Wallet options").onFirst().performClick(); Unit })) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun wsecret_d() = shot("wsecret-d", listOf({ onAllNodesWithContentDescription("Wallet options").onFirst().performClick(); Unit }, { onAllNodesWithText("Show Secret Phrase").onFirst().performClick(); Unit })) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun wsecret_n() = shot("wsecret-n", listOf({ onAllNodesWithContentDescription("Wallet options").onFirst().performClick(); Unit }, { onAllNodesWithText("Show Secret Phrase").onFirst().performClick(); Unit })) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun wsecret_s() = shot("wsecret-s", listOf({ onAllNodesWithContentDescription("Wallet options").onFirst().performClick(); Unit }, { onAllNodesWithText("Show Secret Phrase").onFirst().performClick(); Unit })) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun wsecret_sn() = shot("wsecret-sn", listOf({ onAllNodesWithContentDescription("Wallet options").onFirst().performClick(); Unit }, { onAllNodesWithText("Show Secret Phrase").onFirst().performClick(); Unit })) {
        detailWallet(wallet = sampleWallets()[0], bitcoinAccounts = sampleBitcoinAccounts.size, walletProfile = WalletProfile(colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Everyday", groups = listOf("Work")))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun apps_d() = shot("apps-d", listOf()) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun apps_n() = shot("apps-n", listOf()) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun apps_s() = shot("apps-s", listOf()) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun apps_sn() = shot("apps-sn", listOf()) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun uninstall_d() = shot("uninstall-d", listOf({ onAllNodesWithText("Uninstall").onFirst().performClick(); Unit })) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun uninstall_n() = shot("uninstall-n", listOf({ onAllNodesWithText("Uninstall").onFirst().performClick(); Unit })) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun uninstall_s() = shot("uninstall-s", listOf({ onAllNodesWithText("Uninstall").onFirst().performClick(); Unit })) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun uninstall_sn() = shot("uninstall-sn", listOf({ onAllNodesWithText("Uninstall").onFirst().performClick(); Unit })) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun appopts_d() = shot("appopts-d", listOf({ onAllNodesWithContentDescription("App options").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun appopts_n() = shot("appopts-n", listOf({ onAllNodesWithContentDescription("App options").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun appopts_s() = shot("appopts-s", listOf({ onAllNodesWithContentDescription("App options").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun appopts_sn() = shot("appopts-sn", listOf({ onAllNodesWithContentDescription("App options").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun evm_d() = shot("evm-d", listOf()) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun evm_n() = shot("evm-n", listOf()) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun evm_s() = shot("evm-s", listOf()) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun evm_sn() = shot("evm-sn", listOf()) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun evmadd_d() = shot("evmadd-d", listOf()) {
        ethereumApp(wallet = sampleWallets()[0].copy(accountCount = 4), addresses = sampleAddresses)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun evmadd_n() = shot("evmadd-n", listOf()) {
        ethereumApp(wallet = sampleWallets()[0].copy(accountCount = 4), addresses = sampleAddresses)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun evmadd_s() = shot("evmadd-s", listOf()) {
        ethereumApp(wallet = sampleWallets()[0].copy(accountCount = 4), addresses = sampleAddresses)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun evmadd_sn() = shot("evmadd-sn", listOf()) {
        ethereumApp(wallet = sampleWallets()[0].copy(accountCount = 4), addresses = sampleAddresses)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun evmder_d() = shot("evmder-d", listOf()) {
        ethereumApp(wallet = sampleWallets()[0], addresses = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun evmder_n() = shot("evmder-n", listOf()) {
        ethereumApp(wallet = sampleWallets()[0], addresses = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun evmder_s() = shot("evmder-s", listOf()) {
        ethereumApp(wallet = sampleWallets()[0], addresses = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun evmder_sn() = shot("evmder-sn", listOf()) {
        ethereumApp(wallet = sampleWallets()[0], addresses = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun evmsel_d() = shot("evmsel-d", listOf({ onAllNodesWithContentDescription("App options").onFirst().performClick(); Unit }, { onAllNodesWithText("Select Accounts").onFirst().performClick(); Unit }, { onAllNodesWithText("Main").onFirst().performClick(); Unit }, { onAllNodesWithText("Savings").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun evmsel_n() = shot("evmsel-n", listOf({ onAllNodesWithContentDescription("App options").onFirst().performClick(); Unit }, { onAllNodesWithText("Select Accounts").onFirst().performClick(); Unit }, { onAllNodesWithText("Main").onFirst().performClick(); Unit }, { onAllNodesWithText("Savings").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun evmsel_s() = shot("evmsel-s", listOf({ onAllNodesWithContentDescription("App options").onFirst().performClick(); Unit }, { onAllNodesWithText("Select Accounts").onFirst().performClick(); Unit }, { onAllNodesWithText("Main").onFirst().performClick(); Unit }, { onAllNodesWithText("Savings").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun evmsel_sn() = shot("evmsel-sn", listOf({ onAllNodesWithContentDescription("App options").onFirst().performClick(); Unit }, { onAllNodesWithText("Select Accounts").onFirst().performClick(); Unit }, { onAllNodesWithText("Main").onFirst().performClick(); Unit }, { onAllNodesWithText("Savings").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun evmkey_d() = shot("evmkey-d", listOf()) {
        ethereumApp(wallet = sampleWallets()[2], addresses = sampleAddresses.take(1))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun evmkey_n() = shot("evmkey-n", listOf()) {
        ethereumApp(wallet = sampleWallets()[2], addresses = sampleAddresses.take(1))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun evmkey_s() = shot("evmkey-s", listOf()) {
        ethereumApp(wallet = sampleWallets()[2], addresses = sampleAddresses.take(1))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun evmkey_sn() = shot("evmkey-sn", listOf()) {
        ethereumApp(wallet = sampleWallets()[2], addresses = sampleAddresses.take(1))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun btc_d() = shot("btc-d", listOf()) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun btc_n() = shot("btc-n", listOf()) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun btc_s() = shot("btc-s", listOf()) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun btc_sn() = shot("btc-sn", listOf()) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun btcnone_d() = shot("btcnone-d", listOf({ onAllNodesWithText("Taproot BIP86").onFirst().performScrollTo().performClick(); Unit })) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts.take(1))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun btcnone_n() = shot("btcnone-n", listOf({ onAllNodesWithText("Taproot BIP86").onFirst().performScrollTo().performClick(); Unit })) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts.take(1))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun btcnone_s() = shot("btcnone-s", listOf({ onAllNodesWithText("Taproot BIP86").onFirst().performScrollTo().performClick(); Unit })) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts.take(1))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun btcnone_sn() = shot("btcnone-sn", listOf({ onAllNodesWithText("Taproot BIP86").onFirst().performScrollTo().performClick(); Unit })) {
        bitcoinApp(wallet = sampleWallets()[0], accounts = sampleBitcoinAccounts.take(1))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun btckey_d() = shot("btckey-d", listOf()) {
        bitcoinApp(wallet = sampleWallets()[2], accounts = emptyList())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun btckey_n() = shot("btckey-n", listOf()) {
        bitcoinApp(wallet = sampleWallets()[2], accounts = emptyList())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun btckey_s() = shot("btckey-s", listOf()) {
        bitcoinApp(wallet = sampleWallets()[2], accounts = emptyList())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun btckey_sn() = shot("btckey-sn", listOf()) {
        bitcoinApp(wallet = sampleWallets()[2], accounts = emptyList())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun sol_d() = shot("sol-d", listOf()) {
        solanaApp(wallet = sampleWallets()[0], addresses = sampleSolanaAddresses)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun sol_n() = shot("sol-n", listOf()) {
        solanaApp(wallet = sampleWallets()[0], addresses = sampleSolanaAddresses)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun sol_s() = shot("sol-s", listOf()) {
        solanaApp(wallet = sampleWallets()[0], addresses = sampleSolanaAddresses)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun sol_sn() = shot("sol-sn", listOf()) {
        solanaApp(wallet = sampleWallets()[0], addresses = sampleSolanaAddresses)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun algo_d() = shot("algo-d", listOf()) {
        algorandApp(wallet = sampleWallets()[0], addresses = sampleAlgorandAddresses)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun algo_n() = shot("algo-n", listOf()) {
        algorandApp(wallet = sampleWallets()[0], addresses = sampleAlgorandAddresses)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun algo_s() = shot("algo-s", listOf()) {
        algorandApp(wallet = sampleWallets()[0], addresses = sampleAlgorandAddresses)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun algo_sn() = shot("algo-sn", listOf()) {
        algorandApp(wallet = sampleWallets()[0], addresses = sampleAlgorandAddresses)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun solkey_d() = shot("solkey-d", listOf()) {
        solanaApp(wallet = sampleWallets()[2], addresses = emptyList())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun solkey_n() = shot("solkey-n", listOf()) {
        solanaApp(wallet = sampleWallets()[2], addresses = emptyList())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun solkey_s() = shot("solkey-s", listOf()) {
        solanaApp(wallet = sampleWallets()[2], addresses = emptyList())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun solkey_sn() = shot("solkey-sn", listOf()) {
        solanaApp(wallet = sampleWallets()[2], addresses = emptyList())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun acctopts_d() = shot("acctopts-d", listOf({ onAllNodesWithText("Main").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun acctopts_n() = shot("acctopts-n", listOf({ onAllNodesWithText("Main").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun acctopts_s() = shot("acctopts-s", listOf({ onAllNodesWithText("Main").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun acctopts_sn() = shot("acctopts-sn", listOf({ onAllNodesWithText("Main").onFirst().performClick(); Unit })) {
        ethereumApp(wallet = sampleWallets()[0], addresses = sampleAddresses, profiles = sampleProfiles)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun bulk_d() = shot("bulk-d", listOf()) {
        bulk(digits = "20")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun bulk_n() = shot("bulk-n", listOf()) {
        bulk(digits = "20")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun bulk_s() = shot("bulk-s", listOf()) {
        bulk(digits = "20")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun bulk_sn() = shot("bulk-sn", listOf()) {
        bulk(digits = "20")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun bulkempty_d() = shot("bulkempty-d", listOf()) {
        bulk(digits = "")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun bulkempty_n() = shot("bulkempty-n", listOf()) {
        bulk(digits = "")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun bulkempty_s() = shot("bulkempty-s", listOf()) {
        bulk(digits = "")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun bulkempty_sn() = shot("bulkempty-sn", listOf()) {
        bulk(digits = "")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun bulkrefused_d() = shot("bulkrefused-d", listOf()) {
        bulk(digits = "5000")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun bulkrefused_n() = shot("bulkrefused-n", listOf()) {
        bulk(digits = "5000")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun bulkrefused_s() = shot("bulkrefused-s", listOf()) {
        bulk(digits = "5000")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun bulkrefused_sn() = shot("bulkrefused-sn", listOf()) {
        bulk(digits = "5000")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun bulkrun_d() = shot("bulkrun-d", listOf()) {
        bulk(digits = "50", running = true, derived = 18)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun bulkrun_n() = shot("bulkrun-n", listOf()) {
        bulk(digits = "50", running = true, derived = 18)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun bulkrun_s() = shot("bulkrun-s", listOf()) {
        bulk(digits = "50", running = true, derived = 18)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun bulkrun_sn() = shot("bulkrun-sn", listOf()) {
        bulk(digits = "50", running = true, derived = 18)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun bulkfail_d() = shot("bulkfail-d", listOf()) {
        bulk(digits = "20", failure = "Run failed. Nothing was saved")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun bulkfail_n() = shot("bulkfail-n", listOf()) {
        bulk(digits = "20", failure = "Run failed. Nothing was saved")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun bulkfail_s() = shot("bulkfail-s", listOf()) {
        bulk(digits = "20", failure = "Run failed. Nothing was saved")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun bulkfail_sn() = shot("bulkfail-sn", listOf()) {
        bulk(digits = "20", failure = "Run failed. Nothing was saved")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun bulkbtc_d() = shot("bulkbtc-d", listOf()) {
        bulk(digits = "3", chain = DEFAULT_BITCOIN.copy(network = bitcoinManifest.networks.single { it.testnet }, scriptType = ScriptType.TAPROOT))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun bulkbtc_n() = shot("bulkbtc-n", listOf()) {
        bulk(digits = "3", chain = DEFAULT_BITCOIN.copy(network = bitcoinManifest.networks.single { it.testnet }, scriptType = ScriptType.TAPROOT))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun bulkbtc_s() = shot("bulkbtc-s", listOf()) {
        bulk(digits = "3", chain = DEFAULT_BITCOIN.copy(network = bitcoinManifest.networks.single { it.testnet }, scriptType = ScriptType.TAPROOT))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun bulkbtc_sn() = shot("bulkbtc-sn", listOf()) {
        bulk(digits = "3", chain = DEFAULT_BITCOIN.copy(network = bitcoinManifest.networks.single { it.testnet }, scriptType = ScriptType.TAPROOT))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun bulkbtckey_d() = shot("bulkbtckey-d", listOf()) {
        bulk(digits = "1", chain = DEFAULT_BITCOIN, bitcoinAllowed = false)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun bulkbtckey_n() = shot("bulkbtckey-n", listOf()) {
        bulk(digits = "1", chain = DEFAULT_BITCOIN, bitcoinAllowed = false)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun bulkbtckey_s() = shot("bulkbtckey-s", listOf()) {
        bulk(digits = "1", chain = DEFAULT_BITCOIN, bitcoinAllowed = false)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun bulkbtckey_sn() = shot("bulkbtckey-sn", listOf()) {
        bulk(digits = "1", chain = DEFAULT_BITCOIN, bitcoinAllowed = false)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pacct_d() = shot("pacct-d", listOf()) {
        AccountProfileScreen(draft = AccountDraft(name = "Savings", colour = ProfileColour.GREEN, icon = ProfileIcon.STAR, label = "Rent", group = "Home", focus = ProfileField.NAME), autoName = "Seed wallet 1", groups = listOf("Home", "Work"), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onPickGroup = {}, onResetName = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pacct_n() = shot("pacct-n", listOf()) {
        AccountProfileScreen(draft = AccountDraft(name = "Savings", colour = ProfileColour.GREEN, icon = ProfileIcon.STAR, label = "Rent", group = "Home", focus = ProfileField.NAME), autoName = "Seed wallet 1", groups = listOf("Home", "Work"), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onPickGroup = {}, onResetName = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pacct_s() = shot("pacct-s", listOf()) {
        AccountProfileScreen(draft = AccountDraft(name = "Savings", colour = ProfileColour.GREEN, icon = ProfileIcon.STAR, label = "Rent", group = "Home", focus = ProfileField.NAME), autoName = "Seed wallet 1", groups = listOf("Home", "Work"), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onPickGroup = {}, onResetName = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pacct_sn() = shot("pacct-sn", listOf()) {
        AccountProfileScreen(draft = AccountDraft(name = "Savings", colour = ProfileColour.GREEN, icon = ProfileIcon.STAR, label = "Rent", group = "Home", focus = ProfileField.NAME), autoName = "Seed wallet 1", groups = listOf("Home", "Work"), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onPickGroup = {}, onResetName = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pidle_d() = shot("pidle-d", listOf()) {
        AccountProfileScreen(draft = AccountDraft(name = "Savings", colour = ProfileColour.GREEN, icon = ProfileIcon.STAR, label = "Rent", group = "Home"), autoName = "Seed wallet 1", groups = listOf("Home", "Work"), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onPickGroup = {}, onResetName = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pidle_n() = shot("pidle-n", listOf()) {
        AccountProfileScreen(draft = AccountDraft(name = "Savings", colour = ProfileColour.GREEN, icon = ProfileIcon.STAR, label = "Rent", group = "Home"), autoName = "Seed wallet 1", groups = listOf("Home", "Work"), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onPickGroup = {}, onResetName = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pidle_s() = shot("pidle-s", listOf()) {
        AccountProfileScreen(draft = AccountDraft(name = "Savings", colour = ProfileColour.GREEN, icon = ProfileIcon.STAR, label = "Rent", group = "Home"), autoName = "Seed wallet 1", groups = listOf("Home", "Work"), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onPickGroup = {}, onResetName = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pidle_sn() = shot("pidle-sn", listOf()) {
        AccountProfileScreen(draft = AccountDraft(name = "Savings", colour = ProfileColour.GREEN, icon = ProfileIcon.STAR, label = "Rent", group = "Home"), autoName = "Seed wallet 1", groups = listOf("Home", "Work"), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onPickGroup = {}, onResetName = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pwallet_d() = shot("pwallet-d", listOf()) {
        WalletProfileScreen(draft = WalletProfileDraft(name = "Everyday", colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Family", groups = listOf("Work", "Home"), pendingGroup = "Car", focus = ProfileField.GROUP), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onRemoveGroup = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pwallet_n() = shot("pwallet-n", listOf()) {
        WalletProfileScreen(draft = WalletProfileDraft(name = "Everyday", colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Family", groups = listOf("Work", "Home"), pendingGroup = "Car", focus = ProfileField.GROUP), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onRemoveGroup = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pwallet_s() = shot("pwallet-s", listOf()) {
        WalletProfileScreen(draft = WalletProfileDraft(name = "Everyday", colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Family", groups = listOf("Work", "Home"), pendingGroup = "Car", focus = ProfileField.GROUP), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onRemoveGroup = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pwallet_sn() = shot("pwallet-sn", listOf()) {
        WalletProfileScreen(draft = WalletProfileDraft(name = "Everyday", colour = ProfileColour.ORANGE, icon = ProfileIcon.HOME, label = "Family", groups = listOf("Work", "Home"), pendingGroup = "Car", focus = ProfileField.GROUP), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onRemoveGroup = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pstyle_d() = shot("pstyle-d", listOf()) {
        StyleAccountsScreen(count = 4, edits = StyleEdits(colour = ProfileColour.TEAL, label = TextEdit.Set("Rent"), group = TextEdit.Clear, focus = StyleField.LABEL), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onClear = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pstyle_n() = shot("pstyle-n", listOf()) {
        StyleAccountsScreen(count = 4, edits = StyleEdits(colour = ProfileColour.TEAL, label = TextEdit.Set("Rent"), group = TextEdit.Clear, focus = StyleField.LABEL), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onClear = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pstyle_s() = shot("pstyle-s", listOf()) {
        StyleAccountsScreen(count = 4, edits = StyleEdits(colour = ProfileColour.TEAL, label = TextEdit.Set("Rent"), group = TextEdit.Clear, focus = StyleField.LABEL), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onClear = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pstyle_sn() = shot("pstyle-sn", listOf()) {
        StyleAccountsScreen(count = 4, edits = StyleEdits(colour = ProfileColour.TEAL, label = TextEdit.Set("Rent"), group = TextEdit.Clear, focus = StyleField.LABEL), onFocus = {}, onKey = {}, onBackspace = {}, onPickColour = {}, onPickIcon = {}, onClear = {}, onResetStyle = {}, onSave = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun rename_d() = shot("rename-d", listOf()) {
        WalletNameScreen(name = "", title = "Account Names", placeholder = "Base name", emptyHelp = "Leave empty to keep their names", maxLength = 30, onKey = {}, onBackspace = {}, onDone = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun rename_n() = shot("rename-n", listOf()) {
        WalletNameScreen(name = "", title = "Account Names", placeholder = "Base name", emptyHelp = "Leave empty to keep their names", maxLength = 30, onKey = {}, onBackspace = {}, onDone = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun rename_s() = shot("rename-s", listOf()) {
        WalletNameScreen(name = "", title = "Account Names", placeholder = "Base name", emptyHelp = "Leave empty to keep their names", maxLength = 30, onKey = {}, onBackspace = {}, onDone = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun rename_sn() = shot("rename-sn", listOf()) {
        WalletNameScreen(name = "", title = "Account Names", placeholder = "Base name", emptyHelp = "Leave empty to keep their names", maxLength = 30, onKey = {}, onBackspace = {}, onDone = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun activity_d() = shot("activity-d", listOf()) {
        ActivityScreen(records = histActivity(), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun activity_n() = shot("activity-n", listOf()) {
        ActivityScreen(records = histActivity(), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun activity_s() = shot("activity-s", listOf()) {
        ActivityScreen(records = histActivity(), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun activity_sn() = shot("activity-sn", listOf()) {
        ActivityScreen(records = histActivity(), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun actfilter_d() = shot("actfilter-d", listOf({ onAllNodesWithText("Refused").onFirst().performClick(); Unit })) {
        ActivityScreen(records = histActivity().take(1), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun actfilter_n() = shot("actfilter-n", listOf({ onAllNodesWithText("Refused").onFirst().performClick(); Unit })) {
        ActivityScreen(records = histActivity().take(1), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun actfilter_s() = shot("actfilter-s", listOf({ onAllNodesWithText("Refused").onFirst().performClick(); Unit })) {
        ActivityScreen(records = histActivity().take(1), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun actfilter_sn() = shot("actfilter-sn", listOf({ onAllNodesWithText("Refused").onFirst().performClick(); Unit })) {
        ActivityScreen(records = histActivity().take(1), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun actempty_d() = shot("actempty-d", listOf()) {
        ActivityScreen(records = emptyList(), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun actempty_n() = shot("actempty-n", listOf()) {
        ActivityScreen(records = emptyList(), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun actempty_s() = shot("actempty-s", listOf()) {
        ActivityScreen(records = emptyList(), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun actempty_sn() = shot("actempty-sn", listOf()) {
        ActivityScreen(records = emptyList(), wallets = histWallets(), profiles = sampleActivityProfiles(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun history_d() = shot("history-d", listOf()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun history_n() = shot("history-n", listOf()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun history_s() = shot("history-s", listOf()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun history_sn() = shot("history-sn", listOf()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun histempty_d() = shot("histempty-d", listOf()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = emptyList(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun histempty_n() = shot("histempty-n", listOf()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = emptyList(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun histempty_s() = shot("histempty-s", listOf()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = emptyList(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun histempty_sn() = shot("histempty-sn", listOf()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = emptyList(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun record_d() = shot("record-d", listOf({ onAllNodesWithText("Request").onFirst().performClick(); Unit })) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun record_n() = shot("record-n", listOf({ onAllNodesWithText("Request").onFirst().performClick(); Unit })) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun record_s() = shot("record-s", listOf({ onAllNodesWithText("Request").onFirst().performClick(); Unit })) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun record_sn() = shot("record-sn", listOf({ onAllNodesWithText("Request").onFirst().performClick(); Unit })) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun recref_d() = shot("recref-d", listOf({ onAllNodesWithText("This request is for a different wallet").onFirst().performClick(); Unit })) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun recref_n() = shot("recref-n", listOf({ onAllNodesWithText("This request is for a different wallet").onFirst().performClick(); Unit })) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun recref_s() = shot("recref-s", listOf({ onAllNodesWithText("This request is for a different wallet").onFirst().performClick(); Unit })) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun recref_sn() = shot("recref-sn", listOf({ onAllNodesWithText("This request is for a different wallet").onFirst().performClick(); Unit })) {
        WalletHistoryScreen(walletName = "Seed wallet", records = histRecords(), networks = sampleNetworks, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun ab_d() = shot("ab-d", listOf()) {
        AddressBookScreen(entries = listEntries, onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun ab_n() = shot("ab-n", listOf()) {
        AddressBookScreen(entries = listEntries, onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun ab_s() = shot("ab-s", listOf()) {
        AddressBookScreen(entries = listEntries, onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun ab_sn() = shot("ab-sn", listOf()) {
        AddressBookScreen(entries = listEntries, onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun abempty_d() = shot("abempty-d", listOf()) {
        AddressBookScreen(entries = emptyList(), onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun abempty_n() = shot("abempty-n", listOf()) {
        AddressBookScreen(entries = emptyList(), onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun abempty_s() = shot("abempty-s", listOf()) {
        AddressBookScreen(entries = emptyList(), onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun abempty_sn() = shot("abempty-sn", listOf()) {
        AddressBookScreen(entries = emptyList(), onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun aberr_d() = shot("aberr-d", listOf()) {
        AddressBookScreen(entries = emptyList(), onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = "The Address Book could not be read.")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun aberr_n() = shot("aberr-n", listOf()) {
        AddressBookScreen(entries = emptyList(), onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = "The Address Book could not be read.")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun aberr_s() = shot("aberr-s", listOf()) {
        AddressBookScreen(entries = emptyList(), onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = "The Address Book could not be read.")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun aberr_sn() = shot("aberr-sn", listOf()) {
        AddressBookScreen(entries = emptyList(), onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = "The Address Book could not be read.")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun abadd_d() = shot("abadd-d", listOf()) {
        AddressBookFormScreen(title = "Add Address", address = CAROL_ADDRESS, name = "Carol", group = "", label = "", notes = "", focused = AddressBookField.LABEL, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = false)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun abadd_n() = shot("abadd-n", listOf()) {
        AddressBookFormScreen(title = "Add Address", address = CAROL_ADDRESS, name = "Carol", group = "", label = "", notes = "", focused = AddressBookField.LABEL, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = false)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun abadd_s() = shot("abadd-s", listOf()) {
        AddressBookFormScreen(title = "Add Address", address = CAROL_ADDRESS, name = "Carol", group = "", label = "", notes = "", focused = AddressBookField.LABEL, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = false)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun abadd_sn() = shot("abadd-sn", listOf()) {
        AddressBookFormScreen(title = "Add Address", address = CAROL_ADDRESS, name = "Carol", group = "", label = "", notes = "", focused = AddressBookField.LABEL, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = false)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun abnew_d() = shot("abnew-d", listOf()) {
        AddressBookFormScreen(title = "Add Address", address = "", name = "", group = "", label = "", notes = "", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = false)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun abnew_n() = shot("abnew-n", listOf()) {
        AddressBookFormScreen(title = "Add Address", address = "", name = "", group = "", label = "", notes = "", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = false)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun abnew_s() = shot("abnew-s", listOf()) {
        AddressBookFormScreen(title = "Add Address", address = "", name = "", group = "", label = "", notes = "", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = false)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun abnew_sn() = shot("abnew-sn", listOf()) {
        AddressBookFormScreen(title = "Add Address", address = "", name = "", group = "", label = "", notes = "", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = false)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun abedit_d() = shot("abedit-d", listOf()) {
        AddressBookFormScreen(title = "Edit Address", address = CAROL_ADDRESS, name = "Carol", group = "Cold", label = "Cold storage", notes = "Hardware wallet, seed kept offline", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = true, onDelete = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun abedit_n() = shot("abedit-n", listOf()) {
        AddressBookFormScreen(title = "Edit Address", address = CAROL_ADDRESS, name = "Carol", group = "Cold", label = "Cold storage", notes = "Hardware wallet, seed kept offline", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = true, onDelete = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun abedit_s() = shot("abedit-s", listOf()) {
        AddressBookFormScreen(title = "Edit Address", address = CAROL_ADDRESS, name = "Carol", group = "Cold", label = "Cold storage", notes = "Hardware wallet, seed kept offline", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = true, onDelete = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun abedit_sn() = shot("abedit-sn", listOf()) {
        AddressBookFormScreen(title = "Edit Address", address = CAROL_ADDRESS, name = "Carol", group = "Cold", label = "Cold storage", notes = "Hardware wallet, seed kept offline", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = true, onDelete = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun abdel_d() = shot("abdel-d", listOf()) {
        AddressBookFormScreen(title = "Edit Address", address = CAROL_ADDRESS, name = "Carol", group = "Cold", label = "Cold storage", notes = "Hardware wallet, seed kept offline", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = true, onDelete = {})
        AlertDialog(onDismissRequest = {}, title = { Text("Delete This Address?") }, text = { Text("It is removed from the Address Book on this device. Review Records are not changed.") }, confirmButton = { TextButton(onClick = {}) { Text("Delete") } }, dismissButton = { TextButton(onClick = {}) { Text("Cancel") } })
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun abdel_n() = shot("abdel-n", listOf()) {
        AddressBookFormScreen(title = "Edit Address", address = CAROL_ADDRESS, name = "Carol", group = "Cold", label = "Cold storage", notes = "Hardware wallet, seed kept offline", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = true, onDelete = {})
        AlertDialog(onDismissRequest = {}, title = { Text("Delete This Address?") }, text = { Text("It is removed from the Address Book on this device. Review Records are not changed.") }, confirmButton = { TextButton(onClick = {}) { Text("Delete") } }, dismissButton = { TextButton(onClick = {}) { Text("Cancel") } })
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun abdel_s() = shot("abdel-s", listOf()) {
        AddressBookFormScreen(title = "Edit Address", address = CAROL_ADDRESS, name = "Carol", group = "Cold", label = "Cold storage", notes = "Hardware wallet, seed kept offline", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = true, onDelete = {})
        AlertDialog(onDismissRequest = {}, title = { Text("Delete This Address?") }, text = { Text("It is removed from the Address Book on this device. Review Records are not changed.") }, confirmButton = { TextButton(onClick = {}) { Text("Delete") } }, dismissButton = { TextButton(onClick = {}) { Text("Cancel") } })
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun abdel_sn() = shot("abdel-sn", listOf()) {
        AddressBookFormScreen(title = "Edit Address", address = CAROL_ADDRESS, name = "Carol", group = "Cold", label = "Cold storage", notes = "Hardware wallet, seed kept offline", focused = null, onFocus = {}, onKey = {}, onBackspace = {}, onSave = {}, onBack = {}, addressFixed = true, onDelete = {})
        AlertDialog(onDismissRequest = {}, title = { Text("Delete This Address?") }, text = { Text("It is removed from the Address Book on this device. Review Records are not changed.") }, confirmButton = { TextButton(onClick = {}) { Text("Delete") } }, dismissButton = { TextButton(onClick = {}) { Text("Cancel") } })
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun abscan_d() = shot("abscan-d", listOf()) {
        ScanFrame(title = "Add by Scanning", progress = null, statusText = "Hold the camera over the code that Lumio shows.", onCancel = {}) { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) }
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun abscan_n() = shot("abscan-n", listOf()) {
        ScanFrame(title = "Add by Scanning", progress = null, statusText = "Hold the camera over the code that Lumio shows.", onCancel = {}) { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) }
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun abscan_s() = shot("abscan-s", listOf()) {
        ScanFrame(title = "Add by Scanning", progress = null, statusText = "Hold the camera over the code that Lumio shows.", onCancel = {}) { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) }
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun abscan_sn() = shot("abscan-sn", listOf()) {
        ScanFrame(title = "Add by Scanning", progress = null, statusText = "Hold the camera over the code that Lumio shows.", onCancel = {}) { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) }
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair1_d() = shot("pair1-d", listOf()) {
        pairWizard(step = PairStep.WALLET)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair1_n() = shot("pair1-n", listOf()) {
        pairWizard(step = PairStep.WALLET)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair1_s() = shot("pair1-s", listOf()) {
        pairWizard(step = PairStep.WALLET)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair1_sn() = shot("pair1-sn", listOf()) {
        pairWizard(step = PairStep.WALLET)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair2_d() = shot("pair2-d", listOf()) {
        pairWizard(step = PairStep.APP)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair2_n() = shot("pair2-n", listOf()) {
        pairWizard(step = PairStep.APP)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair2_s() = shot("pair2-s", listOf()) {
        pairWizard(step = PairStep.APP)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair2_sn() = shot("pair2-sn", listOf()) {
        pairWizard(step = PairStep.APP)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair2key_d() = shot("pair2key-d", listOf()) {
        pairWizard(step = PairStep.APP, wallet = pairWallets.last())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair2key_n() = shot("pair2key-n", listOf()) {
        pairWizard(step = PairStep.APP, wallet = pairWallets.last())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair2key_s() = shot("pair2key-s", listOf()) {
        pairWizard(step = PairStep.APP, wallet = pairWallets.last())
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair2key_sn() = shot("pair2key-sn", listOf()) {
        pairWizard(step = PairStep.APP, wallet = pairWallets.last())
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair3_d() = shot("pair3-d", listOf()) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair3_n() = shot("pair3-n", listOf()) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair3_s() = shot("pair3-s", listOf()) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair3_sn() = shot("pair3-sn", listOf()) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair3entry_d() = shot("pair3entry-d", listOf()) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY, walletEntry = shippedRegistry().walletEntries().single { it.name == "Rabby" })
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair3entry_n() = shot("pair3entry-n", listOf()) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY, walletEntry = shippedRegistry().walletEntries().single { it.name == "Rabby" })
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair3entry_s() = shot("pair3entry-s", listOf()) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY, walletEntry = shippedRegistry().walletEntries().single { it.name == "Rabby" })
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair3entry_sn() = shot("pair3entry-sn", listOf()) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY, walletEntry = shippedRegistry().walletEntries().single { it.name == "Rabby" })
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair4_d() = shot("pair4-d", listOf()) {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, frames = listOf(SAMPLE_UR))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair4_n() = shot("pair4-n", listOf()) {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, frames = listOf(SAMPLE_UR))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair4_s() = shot("pair4-s", listOf()) {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, frames = listOf(SAMPLE_UR))
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair4_sn() = shot("pair4-sn", listOf()) {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, frames = listOf(SAMPLE_UR))
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair4noapp_d() = shot("pair4noapp-d", listOf()) {
        PairWizardScreen(step = PairStep.CODE, wallets = pairWallets, profiles = emptyMap(), wallet = pairWallets.first(), format = PairFormat.RABBY, code = PairCode.Missing(WalletApp.ETHEREUM), onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair4noapp_n() = shot("pair4noapp-n", listOf()) {
        PairWizardScreen(step = PairStep.CODE, wallets = pairWallets, profiles = emptyMap(), wallet = pairWallets.first(), format = PairFormat.RABBY, code = PairCode.Missing(WalletApp.ETHEREUM), onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair4noapp_s() = shot("pair4noapp-s", listOf()) {
        PairWizardScreen(step = PairStep.CODE, wallets = pairWallets, profiles = emptyMap(), wallet = pairWallets.first(), format = PairFormat.RABBY, code = PairCode.Missing(WalletApp.ETHEREUM), onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair4noapp_sn() = shot("pair4noapp-sn", listOf()) {
        PairWizardScreen(step = PairStep.CODE, wallets = pairWallets, profiles = emptyMap(), wallet = pairWallets.first(), format = PairFormat.RABBY, code = PairCode.Missing(WalletApp.ETHEREUM), onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pairload_d() = shot("pairload-d", listOf()) {
        PairLoading(label = "Loading Wallets", onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pairload_n() = shot("pairload-n", listOf()) {
        PairLoading(label = "Loading Wallets", onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pairload_s() = shot("pairload-s", listOf()) {
        PairLoading(label = "Loading Wallets", onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pairload_sn() = shot("pairload-sn", listOf()) {
        PairLoading(label = "Loading Wallets", onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pairpw_d() = shot("pairpw-d", listOf()) {
        PasswordStep(busy = false, length = 6, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, modifier = Modifier, title = "Pair Wallet", prompt = "Enter your Application Password to show the pairing code.", stepCount = 4, step = 4)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pairpw_n() = shot("pairpw-n", listOf()) {
        PasswordStep(busy = false, length = 6, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, modifier = Modifier, title = "Pair Wallet", prompt = "Enter your Application Password to show the pairing code.", stepCount = 4, step = 4)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pairpw_s() = shot("pairpw-s", listOf()) {
        PasswordStep(busy = false, length = 6, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, modifier = Modifier, title = "Pair Wallet", prompt = "Enter your Application Password to show the pairing code.", stepCount = 4, step = 4)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pairpw_sn() = shot("pairpw-sn", listOf()) {
        PasswordStep(busy = false, length = 6, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, modifier = Modifier, title = "Pair Wallet", prompt = "Enter your Application Password to show the pairing code.", stepCount = 4, step = 4)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun export_d() = shot("export-d", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun export_n() = shot("export-n", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun export_s() = shot("export-s", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun export_sn() = shot("export-sn", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun exporttext_d() = shot("exporttext-d", listOf({ onAllNodesWithText("Text").onFirst().performClick(); Unit })) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun exporttext_n() = shot("exporttext-n", listOf({ onAllNodesWithText("Text").onFirst().performClick(); Unit })) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun exporttext_s() = shot("exporttext-s", listOf({ onAllNodesWithText("Text").onFirst().performClick(); Unit })) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun exporttext_sn() = shot("exporttext-sn", listOf({ onAllNodesWithText("Text").onFirst().performClick(); Unit })) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun export2_d() = shot("export2-d", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3")), AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun export2_n() = shot("export2-n", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3")), AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun export2_s() = shot("export2-s", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3")), AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun export2_sn() = shot("export2-sn", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3")), AccountExportView(address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", derivationPath = "m/44'/60'/1'/0/0", parts = listOf(SAMPLE_UR), fields = listOf("Derivation Path" to "m/44'/60'/1'/0/0", "Depth" to "5", "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b", "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819", "Parent Fingerprint" to "d32e4508", "Master Fingerprint" to "e9181cf3"))), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun exportkey_d() = shot("exportkey-d", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0x2c7536E3605D9C16a7a3D7b1898e529396a65c23", derivationPath = null, parts = listOf("0x2c7536E3605D9C16a7a3D7b1898e529396a65c23"), fields = emptyList())), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun exportkey_n() = shot("exportkey-n", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0x2c7536E3605D9C16a7a3D7b1898e529396a65c23", derivationPath = null, parts = listOf("0x2c7536E3605D9C16a7a3D7b1898e529396a65c23"), fields = emptyList())), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun exportkey_s() = shot("exportkey-s", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0x2c7536E3605D9C16a7a3D7b1898e529396a65c23", derivationPath = null, parts = listOf("0x2c7536E3605D9C16a7a3D7b1898e529396a65c23"), fields = emptyList())), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun exportkey_sn() = shot("exportkey-sn", listOf()) {
        AccountExportScreen(accounts = listOf(AccountExportView(address = "0x2c7536E3605D9C16a7a3D7b1898e529396a65c23", derivationPath = null, parts = listOf("0x2c7536E3605D9C16a7a3D7b1898e529396a65c23"), fields = emptyList())), onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun exportpw_d() = shot("exportpw-d", listOf()) {
        PasswordStep(busy = false, length = 6, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, modifier = Modifier, title = "Export 2 Accounts", prompt = "Enter your Application Password to show the export.", stepCount = 2, step = 1)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun exportpw_n() = shot("exportpw-n", listOf()) {
        PasswordStep(busy = false, length = 6, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, modifier = Modifier, title = "Export 2 Accounts", prompt = "Enter your Application Password to show the export.", stepCount = 2, step = 1)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun exportpw_s() = shot("exportpw-s", listOf()) {
        PasswordStep(busy = false, length = 6, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, modifier = Modifier, title = "Export 2 Accounts", prompt = "Enter your Application Password to show the export.", stepCount = 2, step = 1)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun exportpw_sn() = shot("exportpw-sn", listOf()) {
        PasswordStep(busy = false, length = 6, onKey = {}, onBackspace = {}, onSubmit = {}, onBack = {}, modifier = Modifier, title = "Export 2 Accounts", prompt = "Enter your Application Password to show the export.", stepCount = 2, step = 1)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun appsref_d() = shot("appsref-d", listOf()) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = "This wallet's Apps cannot be changed.")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun appsref_n() = shot("appsref-n", listOf()) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = "This wallet's Apps cannot be changed.")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun appsref_s() = shot("appsref-s", listOf()) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = "This wallet's Apps cannot be changed.")
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun appsref_sn() = shot("appsref-sn", listOf()) {
        WalletAppsScreen(accounts = mapOf(WalletApp.BITCOIN to 5, WalletApp.ETHEREUM to 3, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), onBack = {}, onInstall = {}, onUninstall = {}, refusal = "This wallet's Apps cannot be changed.")
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun evmref_d() = shot("evmref-d", listOf()) {
        EthereumAccountsScreen(wallet = sampleWallets()[0], addresses = sampleAddresses, accountProfiles = sampleProfiles, refusal = "A wallet keeps at most " + app.lensly.app.export.PairingCodec.MAX_ETHEREUM_ACCOUNTS + " Ethereum accounts.", onBack = {}, onAddAccount = {}, onBulkGenerate = {}, onPair = {}, onScan = {}, onEditAccount = {}, onExportAccounts = {}, onRenameAccounts = {}, onStyleAccounts = {}, onResetAccountNames = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun evmref_n() = shot("evmref-n", listOf()) {
        EthereumAccountsScreen(wallet = sampleWallets()[0], addresses = sampleAddresses, accountProfiles = sampleProfiles, refusal = "A wallet keeps at most " + app.lensly.app.export.PairingCodec.MAX_ETHEREUM_ACCOUNTS + " Ethereum accounts.", onBack = {}, onAddAccount = {}, onBulkGenerate = {}, onPair = {}, onScan = {}, onEditAccount = {}, onExportAccounts = {}, onRenameAccounts = {}, onStyleAccounts = {}, onResetAccountNames = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun evmref_s() = shot("evmref-s", listOf()) {
        EthereumAccountsScreen(wallet = sampleWallets()[0], addresses = sampleAddresses, accountProfiles = sampleProfiles, refusal = "A wallet keeps at most " + app.lensly.app.export.PairingCodec.MAX_ETHEREUM_ACCOUNTS + " Ethereum accounts.", onBack = {}, onAddAccount = {}, onBulkGenerate = {}, onPair = {}, onScan = {}, onEditAccount = {}, onExportAccounts = {}, onRenameAccounts = {}, onStyleAccounts = {}, onResetAccountNames = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun evmref_sn() = shot("evmref-sn", listOf()) {
        EthereumAccountsScreen(wallet = sampleWallets()[0], addresses = sampleAddresses, accountProfiles = sampleProfiles, refusal = "A wallet keeps at most " + app.lensly.app.export.PairingCodec.MAX_ETHEREUM_ACCOUNTS + " Ethereum accounts.", onBack = {}, onAddAccount = {}, onBulkGenerate = {}, onPair = {}, onScan = {}, onEditAccount = {}, onExportAccounts = {}, onRenameAccounts = {}, onStyleAccounts = {}, onResetAccountNames = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun abcap_d() = shot("abcap-d", listOf()) {
        AddressBookScreen(entries = listEntries + (1..499).map { AddressBookEntry("more-" + it, "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", "Zed " + it.toString().padStart(3, '0'), null) }, onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun abcap_n() = shot("abcap-n", listOf()) {
        AddressBookScreen(entries = listEntries + (1..499).map { AddressBookEntry("more-" + it, "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", "Zed " + it.toString().padStart(3, '0'), null) }, onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun abcap_s() = shot("abcap-s", listOf()) {
        AddressBookScreen(entries = listEntries + (1..499).map { AddressBookEntry("more-" + it, "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", "Zed " + it.toString().padStart(3, '0'), null) }, onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun abcap_sn() = shot("abcap-sn", listOf()) {
        AddressBookScreen(entries = listEntries + (1..499).map { AddressBookEntry("more-" + it, "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", "Zed " + it.toString().padStart(3, '0'), null) }, onOpen = {}, onAdd = {}, onScan = {}, onBack = {}, error = null)
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair4none_d() = shot("pair4none-d", listOf()) {
        PairWizardScreen(step = PairStep.CODE, wallets = pairWallets, profiles = emptyMap(), wallet = pairWallets.first(), format = PairFormat.LUMIO, code = PairCode.NoApps, onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair4none_n() = shot("pair4none-n", listOf()) {
        PairWizardScreen(step = PairStep.CODE, wallets = pairWallets, profiles = emptyMap(), wallet = pairWallets.first(), format = PairFormat.LUMIO, code = PairCode.NoApps, onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair4none_s() = shot("pair4none-s", listOf()) {
        PairWizardScreen(step = PairStep.CODE, wallets = pairWallets, profiles = emptyMap(), wallet = pairWallets.first(), format = PairFormat.LUMIO, code = PairCode.NoApps, onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair4none_sn() = shot("pair4none-sn", listOf()) {
        PairWizardScreen(step = PairStep.CODE, wallets = pairWallets, profiles = emptyMap(), wallet = pairWallets.first(), format = PairFormat.LUMIO, code = PairCode.NoApps, onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-280dpi", fontScale = 1f)
    fun pair1empty_d() = shot("pair1empty-d", listOf()) {
        PairWizardScreen(step = PairStep.WALLET, wallets = emptyList(), profiles = emptyMap(), wallet = null, format = null, code = null, onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w411dp-h914dp-port-night-280dpi", fontScale = 1f)
    fun pair1empty_n() = shot("pair1empty-n", listOf()) {
        PairWizardScreen(step = PairStep.WALLET, wallets = emptyList(), profiles = emptyMap(), wallet = null, format = null, code = null, onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xhdpi", fontScale = 2f)
    fun pair1empty_s() = shot("pair1empty-s", listOf()) {
        PairWizardScreen(step = PairStep.WALLET, wallets = emptyList(), profiles = emptyMap(), wallet = null, format = null, code = null, onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-night-xhdpi", fontScale = 2f)
    fun pair1empty_sn() = shot("pair1empty-sn", listOf()) {
        PairWizardScreen(step = PairStep.WALLET, wallets = emptyList(), profiles = emptyMap(), wallet = null, format = null, code = null, onPickWallet = {}, onPickFormat = {}, onShowCode = {}, onDone = {}, onBack = {})
    }
}
