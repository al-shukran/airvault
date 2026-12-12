package app.lensly.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.WalletApp
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.app.export.AccountExportView
import app.lensly.core.registry.WalletEntry
import app.lensly.ui.flow.AccountExportGate
import app.lensly.ui.flow.AccountExportScreen
import app.lensly.ui.flow.ConfirmPasswordScreen
import app.lensly.ui.flow.PairCode
import app.lensly.ui.flow.PairFormat
import app.lensly.ui.flow.PairLoading
import app.lensly.ui.flow.PairStep
import app.lensly.ui.flow.PairWizard
import app.lensly.ui.flow.PairWizardScreen
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.shippedRegistry
import app.lensly.ui.theme.LenslyClearTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Sign confirmation, the pairing wizard's four steps and its notices, and the account export. The password screen never shows an error, and the test keeps that rule.
 * The pairing and export goldens are drawn under LenslyClearTheme (#3512): day, night, and at 200% text on a 360 dp phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun confirmPassword() = compose.snapshot("confirm_password") {
        ConfirmPasswordScreen(length = 6, busy = false, onKey = {}, onBackspace = {}, onSubmit = {})
    }

    /** The password check at 200% text on a 360 dp phone, as the closing pass of #3520 checks it against the approved frame. */
    @Test
    fun confirmPasswordLarge() = compose.snapshotFramed("confirm_password_large", DpSize(360.dp, 800.dp), 2f, {}) {
        ConfirmPasswordScreen(length = 6, busy = false, onKey = {}, onBackspace = {}, onSubmit = {})
    }

    @Test
    fun confirmPasswordChecking() = compose.snapshot("confirm_password_checking") {
        ConfirmPasswordScreen(length = 6, busy = true, onKey = {}, onBackspace = {}, onSubmit = {})
    }

    @Test
    fun confirmPasswordWarnsBeforeTheErase() = compose.snapshot("confirm_password_warning") {
        ConfirmPasswordScreen(length = 0, busy = false, onKey = {}, onBackspace = {}, onSubmit = {}, warning = eraseWarning(3))
    }

    @Test
    fun pairWizardChoosesAWallet() = compose.clearSnapshot("pair_wizard_step1_wallets") {
        pairWizard(step = PairStep.WALLET)
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardChoosesAWalletNight() = compose.clearSnapshot("pair_wizard_step1_wallets_night") {
        pairWizard(step = PairStep.WALLET)
    }

    @Test
    fun pairWizardChoosesAWalletAtLargeText() = compose.clearSnapshot("pair_wizard_step1_wallets_stress", stress = true) {
        pairWizard(step = PairStep.WALLET)
    }

    @Test
    fun pairWizardChoosesAnApp() = compose.clearSnapshot("pair_wizard_step2_apps") {
        pairWizard(step = PairStep.APP)
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardChoosesAnAppNight() = compose.clearSnapshot("pair_wizard_step2_apps_night") {
        pairWizard(step = PairStep.APP)
    }

    @Test
    fun pairWizardChoosesAnAppAtLargeText() = compose.clearSnapshot("pair_wizard_step2_apps_stress", stress = true) {
        pairWizard(step = PairStep.APP)
    }

    @Test
    fun pairWizardExplainsASingleKey() = compose.clearSnapshot("pair_wizard_step2_single_key") {
        pairWizard(step = PairStep.APP, wallet = wallets.last())
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardExplainsASingleKeyNight() = compose.clearSnapshot("pair_wizard_step2_single_key_night") {
        pairWizard(step = PairStep.APP, wallet = wallets.last())
    }

    @Test
    fun pairWizardExplainsASingleKeyAtLargeText() = compose.clearSnapshot("pair_wizard_step2_single_key_stress", stress = true) {
        pairWizard(step = PairStep.APP, wallet = wallets.last())
    }

    @Test
    fun pairWizardShowsTheAppSteps() = compose.clearSnapshot("pair_wizard_step3_instructions") {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY)
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardShowsTheAppStepsNight() = compose.clearSnapshot("pair_wizard_step3_instructions_night") {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY)
    }

    @Test
    fun pairWizardShowsTheAppStepsAtLargeText() = compose.clearSnapshot("pair_wizard_step3_instructions_stress", stress = true) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY)
    }

    @Test
    fun pairWizardShowsTheWalletEntry() = compose.clearSnapshot("pair_wizard_step3_wallet_entry") {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY, walletEntry = rabbyEntry())
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardShowsTheWalletEntryNight() = compose.clearSnapshot("pair_wizard_step3_wallet_entry_night") {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY, walletEntry = rabbyEntry())
    }

    @Test
    fun pairWizardShowsTheWalletEntryAtLargeText() = compose.clearSnapshot("pair_wizard_step3_wallet_entry_stress", stress = true) {
        pairWizard(step = PairStep.INSTRUCTIONS, format = PairFormat.RABBY, walletEntry = rabbyEntry())
    }

    @Test
    fun pairWizardShowsTheCode() = compose.clearSnapshot("pair_wizard_step4_code") {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, frames = listOf(SAMPLE_UR))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardShowsTheCodeNight() = compose.clearSnapshot("pair_wizard_step4_code_night") {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, frames = listOf(SAMPLE_UR))
    }

    @Test
    fun pairWizardShowsTheCodeAtLargeText() = compose.clearSnapshot("pair_wizard_step4_code_stress", stress = true) {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, frames = listOf(SAMPLE_UR))
    }

    @Test
    fun pairWizardShowsTheMissingApp() = compose.clearSnapshot("pair_wizard_step4_app_missing") {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, code = PairCode.Missing(WalletApp.ETHEREUM))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardShowsTheMissingAppNight() = compose.clearSnapshot("pair_wizard_step4_app_missing_night") {
        pairWizard(step = PairStep.CODE, format = PairFormat.RABBY, code = PairCode.Missing(WalletApp.ETHEREUM))
    }

    @Test
    fun pairWizardShowsNoAppInstalled() = compose.clearSnapshot("pair_wizard_step4_no_app") {
        pairWizard(step = PairStep.CODE, format = PairFormat.LUMIO, code = PairCode.NoApps)
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardShowsNoAppInstalledNight() = compose.clearSnapshot("pair_wizard_step4_no_app_night") {
        pairWizard(step = PairStep.CODE, format = PairFormat.LUMIO, code = PairCode.NoApps)
    }

    @Test
    fun pairLoading() = compose.clearSnapshot("pair_wallet_loading") {
        PairLoading(label = "Loading Wallets", onBack = {})
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairLoadingNight() = compose.clearSnapshot("pair_wallet_loading_night") {
        PairLoading(label = "Loading Wallets", onBack = {})
    }

    @Test
    fun pairLoadingAtLargeText() = compose.clearSnapshot("pair_wallet_loading_stress", stress = true) {
        PairLoading(label = "Loading Wallets", onBack = {})
    }

    @Test
    fun accountExport() = compose.clearSnapshot("account_export_screen") {
        AccountExportScreen(accounts = listOf(mnemonicAccount()), onDone = {}, onBack = {})
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun accountExportNight() = compose.clearSnapshot("account_export_screen_night") {
        AccountExportScreen(accounts = listOf(mnemonicAccount()), onDone = {}, onBack = {})
    }

    @Test
    fun accountExportAtLargeText() = compose.clearSnapshot("account_export_screen_stress", stress = true) {
        AccountExportScreen(accounts = listOf(mnemonicAccount()), onDone = {}, onBack = {})
    }

    @Test
    fun accountExportSingleKey() = compose.clearSnapshot("account_export_single_key") {
        AccountExportScreen(accounts = listOf(singleKeyAccount()), onDone = {}, onBack = {})
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun accountExportSingleKeyNight() = compose.clearSnapshot("account_export_single_key_night") {
        AccountExportScreen(accounts = listOf(singleKeyAccount()), onDone = {}, onBack = {})
    }

    @Test
    fun accountExportSingleKeyAtLargeText() = compose.clearSnapshot("account_export_single_key_stress", stress = true) {
        AccountExportScreen(accounts = listOf(singleKeyAccount()), onDone = {}, onBack = {})
    }

    @Test
    fun accountExportText() = compose.clearSnapshot("account_export_text", beforeCapture = { showTheText() }) {
        AccountExportScreen(accounts = listOf(mnemonicAccount()), onDone = {}, onBack = {})
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun accountExportTextNight() = compose.clearSnapshot("account_export_text_night", beforeCapture = { showTheText() }) {
        AccountExportScreen(accounts = listOf(mnemonicAccount()), onDone = {}, onBack = {})
    }

    @Test
    fun accountExportTextAtLargeText() = compose.clearSnapshot("account_export_text_stress", stress = true, beforeCapture = { showTheText() }) {
        AccountExportScreen(accounts = listOf(mnemonicAccount()), onDone = {}, onBack = {})
    }

    @Test
    fun accountExportTwoAccounts() = compose.clearSnapshot("account_export_two_accounts") {
        AccountExportScreen(accounts = listOf(mnemonicAccount(), singleKeyAccount()), onDone = {}, onBack = {})
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun accountExportTwoAccountsNight() = compose.clearSnapshot("account_export_two_accounts_night") {
        AccountExportScreen(accounts = listOf(mnemonicAccount(), singleKeyAccount()), onDone = {}, onBack = {})
    }

    @Test
    fun accountExportTwoAccountsAtLargeText() = compose.clearSnapshot("account_export_two_accounts_stress", stress = true) {
        AccountExportScreen(accounts = listOf(mnemonicAccount(), singleKeyAccount()), onDone = {}, onBack = {})
    }

    @Test
    fun pairWizardAsksThePassword() = compose.clearSnapshot("pair_wizard_step4_password", beforeCapture = { openThePairPassword() }) {
        pairWizardFromTheApps()
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun pairWizardAsksThePasswordNight() = compose.clearSnapshot("pair_wizard_step4_password_night", beforeCapture = { openThePairPassword() }) {
        pairWizardFromTheApps()
    }

    @Test
    fun pairWizardAsksThePasswordAtLargeText() = compose.clearSnapshot("pair_wizard_step4_password_stress", stress = true, beforeCapture = { openThePairPassword() }) {
        pairWizardFromTheApps()
    }

    @Test
    fun accountExportAsksThePassword() = compose.clearSnapshot("account_export_password", beforeCapture = { typeThePassword() }) {
        accountExportGate()
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun accountExportAsksThePasswordNight() = compose.clearSnapshot("account_export_password_night", beforeCapture = { typeThePassword() }) {
        accountExportGate()
    }

    /** The wizard from its App step, taken to the password it asks before the code: the online wallet chosen, Show Code pressed, six keys typed. */
    private fun ComposeContentTestRule.openThePairPassword() {
        press { onNodeWithText("LUMIO (AIRVAULT COMPANION)") }
        press { onNodeWithText("Show Code") }
        typeThePassword()
    }

    private fun ComposeContentTestRule.typeThePassword() {
        PASSWORD.forEach { key -> press { onNodeWithContentDescription(key.toString()) } }
    }

    private fun ComposeContentTestRule.showTheText() = press { onNodeWithText("Text") }

    /** Presses a node by its click action, as the ripple of a real tap would be mid-fade in a capture, then lets the screen settle. */
    private fun ComposeContentTestRule.press(node: ComposeContentTestRule.() -> SemanticsNodeInteraction) {
        node().performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
    }

    /** The pairing wizard from its App step, with every callback left empty. */
    @Composable
    private fun pairWizardFromTheApps() {
        PairWizard(wallets = wallets, profiles = emptyMap(), preselected = wallets.first(), onDone = {}, onLeave = {})
    }

    /** The export of one account, behind the App Password it asks first. */
    @Composable
    private fun accountExportGate() {
        AccountExportGate(
            count = 1,
            checkPassword = { PasswordCheck.Rejected },
            load = { listOf(mnemonicAccount()) },
            onUnavailable = {},
            onErased = {},
            onDone = {},
            onBack = {},
        )
    }

    private fun rabbyEntry(): WalletEntry = shippedRegistry().walletEntries().single { it.name == "Rabby" }

    // A fixed code and fields, as the pair wizard's screenshot uses SAMPLE_UR. The live encoder is covered by unit tests.
    private fun mnemonicAccount() = AccountExportView(
        address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb",
        derivationPath = "m/44'/60'/1'/0/0",
        parts = listOf(SAMPLE_UR),
        fields = listOf(
            "Derivation Path" to "m/44'/60'/1'/0/0",
            "Depth" to "5",
            "Public Key" to "02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b",
            "Chain Code" to "d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819",
            "Parent Fingerprint" to "d32e4508",
            "Master Fingerprint" to "e9181cf3",
        ),
    )

    private fun singleKeyAccount() = AccountExportView(
        address = "0x2c7536E3605D9C16a7a3D7b1898e529396a65c23",
        derivationPath = null,
        parts = listOf("0x2c7536E3605D9C16a7a3D7b1898e529396a65c23"),
        fields = emptyList(),
    )

    @Composable
    private fun pairWizard(
        step: PairStep,
        wallet: WalletMeta? = wallets.first(),
        format: PairFormat? = null,
        walletEntry: WalletEntry? = null,
        frames: List<String>? = null,
        code: PairCode? = frames?.let { PairCode.Frames(it) },
    ) {
        PairWizardScreen(
            step = step,
            wallets = wallets,
            profiles = emptyMap(),
            accounts = wallets.associate { it.id to it.accountCount },
            wallet = wallet,
            format = format,
            walletEntry = walletEntry,
            code = code,
            onPickWallet = {},
            onPickFormat = {},
            onShowCode = {},
            onDone = {},
            onBack = {},
        )
    }

    /** Two Mnemonic wallets and a Single Key. The picker lists all three, and the single-key notice uses the last. */
    private val wallets = listOf(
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
    fun confirmPasswordVarstress() = compose.snapshot("confirm_password_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        ConfirmPasswordScreen(length = 6, busy = false, onKey = {}, onBackspace = {}, onSubmit = {})
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun confirmPasswordVarnight() = compose.snapshot("confirm_password_night") {
        ConfirmPasswordScreen(length = 6, busy = false, onKey = {}, onBackspace = {}, onSubmit = {})
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun confirmPasswordVarnightstress() = compose.snapshot("confirm_password_night_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        ConfirmPasswordScreen(length = 6, busy = false, onKey = {}, onBackspace = {}, onSubmit = {})
    }
}

/** The pairing and export goldens are drawn in the Lensly look approved on 2026-12-11. */
private val CLEAR_THEME: @Composable (@Composable () -> Unit) -> Unit = { LenslyClearTheme(content = it) }

/** The stress frame of the approved designs: a 360 by 800 dp phone at 200% text. */
private val STRESS_FRAME = DpSize(360.dp, 800.dp)

/** The time the paused clock is advanced for a step change or a key press to land. */
private const val SETTLE_MS = 600L

/** The six keys typed into the password goldens. */
private const val PASSWORD = "sesame"

private fun ComposeContentTestRule.clearSnapshot(
    name: String,
    stress: Boolean = false,
    beforeCapture: ComposeContentTestRule.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    if (stress) {
        snapshot(name, 0L, beforeCapture, CLEAR_THEME, STRESS_FRAME, fontScale = 2f, density = 2f, content = content)
    } else {
        snapshot(name, 0L, beforeCapture, CLEAR_THEME, content = content)
    }
}
