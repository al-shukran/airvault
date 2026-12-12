package app.lensly.ui.screenshot

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.DISPLAY_NAME_MAX_LENGTH
import app.lensly.core.wallet.LedgerPassphraseIssue
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.flow.RevealPart
import app.lensly.ui.flow.RevealStep
import app.lensly.ui.flow.RevealedSecret
import app.lensly.ui.wallet.Bip39Autocomplete
import app.lensly.ui.wallet.DEFAULT_WALLET_NAME
import app.lensly.ui.wallet.MnemonicDisplayScreen
import app.lensly.ui.wallet.PassphraseScreen
import app.lensly.ui.wallet.PassphraseState
import app.lensly.ui.wallet.PassphraseStep
import app.lensly.ui.wallet.RestoreEntryScreen
import app.lensly.ui.wallet.RestoreState
import app.lensly.ui.wallet.ShowSecretScreen
import app.lensly.ui.wallet.SkipWarningScreen
import app.lensly.ui.wallet.WalletNameScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * Test vectors only. The 24 words are the public BIP39 all-zero vector, and the key is the public Anvil dev key.
 * Neither is a real wallet, and no real seed is used here.
 */
private val TEST_WORDS = List(23) { "abandon" } + "art"
private val INVALID_WORDS = List(24) { "abandon" }
private val LONGEST_WORDS = listOf(
    "abandon", "broccoli", "champion", "congress", "december", "exercise",
    "hedgehog", "midnight", "mushroom", "question", "remember", "together",
)
private const val TEST_PASSPHRASE = "TREZOR"
private const val TEST_KEY_HEX = "ac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80"
private const val NAME_AT_LIMIT = "Cold storage, family vault 2026!"

/** The last word settles the phrase and the keyboard goes down: the clock runs on until its exit has finished, as it does in the app. */
private const val KEYBOARD_DOWN_MS = 1_000L

/** Every screen of the wallet flow's second half, in each state it can show, rendered once for visual review. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WalletPartBScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun mnemonicDisplayScreen() = compose.snapshot("mnemonic_display_screen") {
        MnemonicDisplayScreen(words = TEST_WORDS, onWrittenDown = {})
    }

    @Test
    fun skipWarningScreen() = compose.snapshot("skip_warning_screen") {
        SkipWarningScreen(onConfirm = {}, onBack = {})
    }

    @Test
    fun passphraseAskScreen() = passphrase("passphrase_ask_screen", PassphraseState(step = PassphraseStep.Ask))

    @Test
    fun passphraseEnterScreen() = passphrase(
        "passphrase_enter_screen",
        PassphraseState(step = PassphraseStep.Enter, length = 7),
    )

    @Test
    fun passphraseEmptyEnterScreen() = passphrase(
        "passphrase_empty_enter_screen",
        PassphraseState(step = PassphraseStep.Enter, length = 0),
    )

    @Test
    fun passphraseMismatchScreen() = passphrase(
        "passphrase_mismatch_screen",
        PassphraseState(step = PassphraseStep.Confirm, length = 4, mismatch = true),
    )

    @Test
    fun passphraseLedgerWarningScreen() = passphrase(
        "passphrase_ledger_warning_screen",
        PassphraseState(step = PassphraseStep.Enter, length = 4, ledgerIssue = LedgerPassphraseIssue.UNTYPABLE),
    )

    @Test
    fun restoreEmptyScreen() = restore("restore_empty_screen", RestoreState())

    @Test
    fun restoreSuggestionsScreen() = restore(
        "restore_suggestions_screen",
        RestoreState(
            words = TEST_WORDS.take(5),
            activeIndex = 5,
            prefix = "ab",
            suggestions = Bip39Autocomplete().suggest("ab"),
        ),
    )

    @Test
    fun restoreNoMatchScreen() = restore(
        "restore_no_match_screen",
        RestoreState(words = TEST_WORDS.take(5), activeIndex = 5, prefix = "zq", suggestions = emptyList()),
    )

    @Test
    fun restoreInvalidChecksumScreen() = restore(
        "restore_invalid_checksum_screen",
        RestoreState(words = INVALID_WORDS, activeIndex = 24, invalidChecksum = true),
        settleMs = KEYBOARD_DOWN_MS,
    )

    @Test
    fun restoreCompleteScreen() = restore(
        "restore_complete_screen",
        RestoreState(words = TEST_WORDS, activeIndex = 24),
        settleMs = KEYBOARD_DOWN_MS,
    )

    /** The longest BIP39 words (8 letters) in the widest tiles, at the default font scale and at 1.3x. */
    @Test
    fun restoreLongestWordsScreen() = restore("restore_longest_words_screen", RestoreState(words = LONGEST_WORDS, activeIndex = 12))

    @Test
    fun restoreLongestWordsScreenLargeFont() = restore(
        "restore_longest_words_screen_font_1_3",
        RestoreState(words = LONGEST_WORDS, activeIndex = 12),
        fontScale = 1.3f,
    )

    @Test
    fun showSecretPasswordScreen() = showSecret(
        "show_secret_password_screen",
        RevealStep.Password(busy = false),
        passwordLength = 4,
    )

    @Test
    fun showSecretCheckingScreen() = showSecret(
        "show_secret_checking_screen",
        RevealStep.Password(busy = true),
        passwordLength = 8,
    )

    @Test
    fun showSecretWarningScreen() = showSecret("show_secret_warning_screen", RevealStep.Warning)

    @Test
    fun showSecretWordsScreen() = showSecret(
        "show_secret_words_screen",
        revealed(RevealedSecret.ofMnemonic(Mnemonic.of(TEST_WORDS), null), RevealPart.WORDS, index = 2, secondsLeft = 45),
    )

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun showSecretWordsScreenNight() = showSecret(
        "show_secret_words_screen_night",
        revealed(RevealedSecret.ofMnemonic(Mnemonic.of(TEST_WORDS), null), RevealPart.WORDS, index = 2, secondsLeft = 45),
    )

    @Test
    fun showSecretPassphraseScreen() = showSecret(
        "show_secret_passphrase_screen",
        revealed(RevealedSecret.ofMnemonic(Mnemonic.of(TEST_WORDS), TEST_PASSPHRASE), RevealPart.PASSPHRASE, index = 0, secondsLeft = 8),
    )

    @Test
    fun showSecretKeyScreen() = showSecret(
        "show_secret_key_screen",
        revealed(RevealedSecret.ofKey(testKeyBytes()), RevealPart.KEY, index = 0, secondsLeft = 30),
    )

    @Test
    fun walletNameEmptyScreen() = walletName(
        "wallet_name_empty_screen",
        name = "",
        placeholder = DEFAULT_WALLET_NAME,
    )

    @Test
    fun walletNameTypedScreen() = walletName(
        "wallet_name_typed_screen",
        name = "Savings",
        placeholder = DEFAULT_WALLET_NAME,
    )

    @Test
    fun walletNameFullScreen() = walletName(
        "wallet_name_full_screen",
        name = NAME_AT_LIMIT.take(DISPLAY_NAME_MAX_LENGTH),
        placeholder = DEFAULT_WALLET_NAME,
    )

    /** HOME-16: the rename of an account, as the Account Names route opens it. */
    @Test
    fun accountNamesBatchScreen() = compose.snapshot("rename_accounts") {
        WalletNameScreen(
            name = "",
            onKey = {},
            onBackspace = {},
            onDone = {},
            placeholder = "Base name",
            title = "Account Names",
            emptyHelp = "Leave empty to keep their names",
            maxLength = 30,
        )
    }

    @Test
    fun accountNameResetScreen() = compose.snapshot("account_name_reset_screen") {
        WalletNameScreen(
            name = "Trip",
            onKey = {},
            onBackspace = {},
            onDone = {},
            placeholder = "Account 2",
            onReset = {},
        )
    }

    private fun passphrase(name: String, state: PassphraseState, stress: Boolean = false) = compose.snapshot(name, frame = if (stress) STRESS_FRAME else null, fontScale = if (stress) 2f else 1f, density = if (stress) 2f else SCREEN_DENSITY) {
        PassphraseScreen(
            state = state,
            onYes = {},
            onSkip = {},
            onKey = {},
            onBackspace = {},
            onSubmit = {},
        )
    }

    private fun restore(name: String, state: RestoreState, fontScale: Float = 1f, settleMs: Long = 0L, stress: Boolean = false) =
        compose.snapshot(name, settleMs = settleMs, frame = if (stress) STRESS_FRAME else null, fontScale = if (stress) 2f else fontScale, density = if (stress) 2f else SCREEN_DENSITY) {
        RestoreEntryScreen(
            state = state,
            onKey = {},
            onBackspace = {},
            onPickSuggestion = {},
            onEditWord = {},
            onSubmit = {},
        )
    }

    private fun showSecret(name: String, step: RevealStep, passwordLength: Int = 0) = compose.snapshot(name) {
        ShowSecretScreen(
            step = step,
            passwordLength = passwordLength,
            onKey = {},
            onBackspace = {},
            onSubmit = {},
            onShow = {},
            onMove = {},
            onSelect = {},
            onDone = {},
        )
    }

    private fun walletName(snapshotName: String, name: String, placeholder: String?, stress: Boolean = false) =
        compose.snapshot(snapshotName, frame = if (stress) STRESS_FRAME else null, fontScale = if (stress) 2f else 1f, density = if (stress) 2f else SCREEN_DENSITY) {
        WalletNameScreen(
            name = name,
            onKey = {},
            onBackspace = {},
            onDone = {},
            placeholder = placeholder,
        )
    }

    private fun revealed(secret: RevealedSecret, part: RevealPart, index: Int, secondsLeft: Int) =
        RevealStep.Revealed(secret = secret, part = part, index = index, secondsLeft = secondsLeft)

    private fun testKeyBytes(): ByteArray =
        ByteArray(TEST_KEY_HEX.length / 2) { i -> TEST_KEY_HEX.substring(2 * i, 2 * i + 2).toInt(16).toByte() }

    @Test
    fun mnemonicDisplayScreenVarstress() = compose.snapshot("mnemonic_display_screen_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        MnemonicDisplayScreen(words = TEST_WORDS, onWrittenDown = {})
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun mnemonicDisplayScreenVarnight() = compose.snapshot("mnemonic_display_screen_night") {
        MnemonicDisplayScreen(words = TEST_WORDS, onWrittenDown = {})
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun mnemonicDisplayScreenVarnightstress() = compose.snapshot("mnemonic_display_screen_night_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        MnemonicDisplayScreen(words = TEST_WORDS, onWrittenDown = {})
    }

    @Test
    fun skipWarningScreenVarstress() = compose.snapshot("skip_warning_screen_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        SkipWarningScreen(onConfirm = {}, onBack = {})
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun skipWarningScreenVarnight() = compose.snapshot("skip_warning_screen_night") {
        SkipWarningScreen(onConfirm = {}, onBack = {})
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun skipWarningScreenVarnightstress() = compose.snapshot("skip_warning_screen_night_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        SkipWarningScreen(onConfirm = {}, onBack = {})
    }

    // The night and 200% text goldens of the passphrase, restore and name pages (#3520).

    @Test
    fun passphraseEnterScreenStress() = passphrase("passphrase_enter_screen_stress", PassphraseState(step = PassphraseStep.Enter, length = 7), stress = true)

    @Test
    fun passphraseLedgerWarningScreenStress() = passphrase(
        "passphrase_ledger_warning_screen_stress",
        PassphraseState(step = PassphraseStep.Enter, length = 4, ledgerIssue = LedgerPassphraseIssue.UNTYPABLE),
        stress = true,
    )

    @Test
    fun restoreEmptyScreenStress() = restore("restore_empty_screen_stress", RestoreState(), stress = true)

    @Test
    fun walletNameTypedScreenStress() = walletName("wallet_name_typed_screen_stress", name = "Savings", placeholder = DEFAULT_WALLET_NAME, stress = true)

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun passphraseEnterScreenNight() = passphrase("passphrase_enter_screen_night", PassphraseState(step = PassphraseStep.Enter, length = 7))

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun passphraseLedgerWarningScreenNight() = passphrase(
        "passphrase_ledger_warning_screen_night",
        PassphraseState(step = PassphraseStep.Enter, length = 4, ledgerIssue = LedgerPassphraseIssue.UNTYPABLE),
    )

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun restoreEmptyScreenNight() = restore("restore_empty_screen_night", RestoreState())

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun walletNameTypedScreenNight() = walletName("wallet_name_typed_screen_night", name = "Savings", placeholder = DEFAULT_WALLET_NAME)

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun passphraseEnterScreenNightStress() = passphrase("passphrase_enter_screen_night_stress", PassphraseState(step = PassphraseStep.Enter, length = 7), stress = true)

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun passphraseLedgerWarningScreenNightStress() = passphrase(
        "passphrase_ledger_warning_screen_night_stress",
        PassphraseState(step = PassphraseStep.Enter, length = 4, ledgerIssue = LedgerPassphraseIssue.UNTYPABLE),
        stress = true,
    )

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun restoreEmptyScreenNightStress() = restore("restore_empty_screen_night_stress", RestoreState(), stress = true)

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun walletNameTypedScreenNightStress() = walletName("wallet_name_typed_screen_night_stress", name = "Savings", placeholder = DEFAULT_WALLET_NAME, stress = true)

}

/** The stress frame of the approved designs: a 360 by 800 dp phone at 200% text. */
private val STRESS_FRAME = DpSize(360.dp, 800.dp)
