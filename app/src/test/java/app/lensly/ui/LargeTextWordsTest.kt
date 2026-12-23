package app.lensly.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.R
import app.lensly.app.WalletApp
import app.lensly.ui.flow.ShredStep
import app.lensly.ui.home.AppUnreadableScreen
import app.lensly.ui.settings.ChangeCopy
import app.lensly.ui.settings.ChangePasswordScreen
import app.lensly.ui.settings.ChangePasswordState
import app.lensly.ui.settings.ChangeStep
import app.lensly.ui.theme.LumenTheme
import app.lensly.ui.wallet.MnemonicDisplayScreen
import app.lensly.ui.wallet.PasswordStep
import app.lensly.ui.wallet.RestoreEntryScreen
import app.lensly.ui.wallet.RestoreState
import app.lensly.ui.wallet.ShredCopy
import app.lensly.ui.wallet.ShredScreen
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Lensly screens of #3524 at 200% text on a 360 dp phone (and the recovery words and restore suggestions of #3506 in a narrow window too):
 * no word is cut, and the Set Duress Password keyboard stays on screen. A
 * text is cut when a line is ellipsized, when its lines overflow the height it was given, or when a line ends inside a word.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-port-420dpi")
class LargeTextWordsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theRestoreWordTilesShowEveryWordAndNumberWhole() {
        show {
            RestoreEntryScreen(
                state = RestoreState(words = LONG_WORDS, activeIndex = LONG_WORDS.size),
                onKey = {},
                onBackspace = {},
                onPickSuggestion = {},
                onEditWord = {},
                onSubmit = {},
            )
        }
        LONG_WORDS.forEach { word -> nodes(word).forEach(::assertShownWhole) }
        (1..24).forEach { number -> nodes("%02d".format(number)).forEach(::assertShownWhole) }
    }

    @Test
    fun theRestoreSuggestionsShowEveryWordWhole() = restoreSuggestions()

    /** A narrow window below font scale 1.5: the suggestions still take only as many columns as their widest word allows. */
    @Test
    @Config(qualifiers = "w260dp-h800dp-port-420dpi")
    fun theRestoreSuggestionsShowEveryWordWholeInANarrowWindow() = restoreSuggestions(fontScale = 1.3f)

    @Test
    fun theRecoveryWordsShowEveryWordWhole() = recoveryWords()

    /** A narrow window below font scale 1.5: the words take one column when two would cut the widest word. */
    @Test
    @Config(qualifiers = "w260dp-h800dp-port-420dpi")
    fun theRecoveryWordsShowEveryWordWholeInANarrowWindow() = recoveryWords(fontScale = 1.3f)

    private fun restoreSuggestions(fontScale: Float = 2f) {
        show(fontScale) {
            RestoreEntryScreen(
                state = RestoreState(prefix = "mu", suggestions = SUGGESTIONS),
                onKey = {},
                onBackspace = {},
                onPickSuggestion = {},
                onEditWord = {},
                onSubmit = {},
            )
        }
        SUGGESTIONS.forEach { word -> nodes(word).forEach(::assertShownWhole) }
    }

    private fun recoveryWords(fontScale: Float = 2f) {
        show(fontScale) { MnemonicDisplayScreen(words = LONG_WORDS + LONG_WORDS, onWrittenDown = {}) }
        LONG_WORDS.forEach { word -> nodes(word).forEach(::assertShownWhole) }
    }

    @Test
    fun theLineBeforeTheEraseShowsItsLastWord() {
        show {
            PasswordStep(
                busy = false,
                length = 0,
                onKey = {},
                onBackspace = {},
                onSubmit = {},
                onBack = {},
                modifier = androidx.compose.ui.Modifier,
                title = "Show Recovery Phrase",
                prompt = "Enter your Application Password.",
                stepCount = 2,
                warning = "2 tries left before this vault is erased",
            )
        }
        nodes("erased", substring = true).forEach(::assertShownWhole)
    }

    @Test
    fun theDeleteWalletConfirmationShowsItsButtonWhole() {
        show {
            ShredScreen(
                step = ShredStep.Confirm(busy = false),
                copy = DELETE_WALLET,
                passwordLength = 0,
                onKey = {},
                onBackspace = {},
                onSubmit = {},
                onConfirm = {},
                onBack = {},
            )
        }
        val labels = nodes("Delete Wallet", ignoreCase = true)
        assertEquals(2, labels.size, "the title and the button")
        labels.forEach(::assertShownWhole)
        nodes("Cancel", ignoreCase = true).forEach(::assertShownWhole)
    }

    @Test
    fun theAppUnreadablePageShowsDeleteWalletWhole() {
        show { AppUnreadableScreen(app = WalletApp.BITCOIN, walletName = "Seed wallet", onBack = {}, onSetUpAgain = {}, onDeleteWallet = {}) }
        nodes("Delete Wallet").forEach(::assertShownWhole)
    }

    @Test
    fun theSetDuressPasswordKeyboardStaysOnScreen() {
        show {
            ChangePasswordScreen(
                copy = ChangeCopy.DURESS_PASSWORD.copy(warning = stringResource(R.string.duress_password_warning)),
                state = ChangePasswordState(step = ChangeStep.New, length = 6),
                onKey = {},
                onBackspace = {},
                onSubmit = {},
                onBack = {},
                onDone = {},
            )
        }
        val screen = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        listOf("1", "q", "a", "z", "m", "Space").forEach { key ->
            val node = nodes(key).single()
            val bounds = node.boundsInRoot
            assertTrue(bounds.height >= node.size.height && bounds.bottom <= screen.bottom, "the key \"$key\" is off screen: $bounds")
            assertShownWhole(node)
        }
        nodes("New Password", ignoreCase = true).forEach(::assertShownWhole)
    }

    /** #3537: the shared top bar wraps the Duress Password title at 200% text instead of ending it in an ellipsis. */
    @Test
    fun theSetDuressPasswordTopBarTitleShowsEveryWord() {
        show {
            ChangePasswordScreen(
                copy = ChangeCopy.DURESS_PASSWORD.copy(warning = stringResource(R.string.duress_password_warning)),
                state = ChangePasswordState(step = ChangeStep.New, length = 6),
                onKey = {},
                onBackspace = {},
                onSubmit = {},
                onBack = {},
                onDone = {},
            )
        }
        val title = compose.onAllNodes(hasText("Duress Password", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsProperties.Heading) != null }
        assertTrue(title.isNotEmpty(), "no top bar title reads Duress Password")
        title.forEach(::assertShownWhole)
    }

    private fun show(fontScale: Float = 2f, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale)) {
                LumenTheme { content() }
            }
        }
        compose.waitForIdle()
    }

    private fun nodes(text: String, substring: Boolean = false, ignoreCase: Boolean = false): List<SemanticsNode> {
        val found = compose.onAllNodes(hasText(text, substring = substring, ignoreCase = ignoreCase), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null }
        assertTrue(found.isNotEmpty(), "no text reads \"$text\"")
        return found
    }

    private companion object {
        /** Twelve of the longest BIP39 words, each with 7 or 8 letters. */
        val LONG_WORDS = listOf(
            "abandon", "whatever", "mushroom", "withdraw", "umbrella", "multiply",
            "wrestle", "hamster", "mammal", "maximum", "network", "however",
        )

        /** Four BIP39 words that start with "mu", the longest of them 8 letters. */
        val SUGGESTIONS = listOf("multiply", "mushroom", "muscle", "museum")

        val DELETE_WALLET = ShredCopy(
            title = "Delete Wallet",
            prompt = "Enter your Application Password to delete this wallet.",
            warningTitle = "Cannot Be Recovered",
            warning = "This wallet and its accounts are erased from this device. It cannot be recovered without its backup: " +
                "the recovery phrase and passphrase, or the single key. Check that the backup is safe before you delete.",
            action = "Delete Wallet",
        )
    }
}

/** No line of the text is ellipsized, its lines fit the height it was given, and no line ends inside a word. */
private fun assertShownWhole(node: SemanticsNode) {
    val layouts = mutableListOf<TextLayoutResult>()
    node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
    val layout = layouts.single()
    val text = layout.layoutInput.text.text
    assertFalse((0 until layout.lineCount).any { layout.isLineEllipsized(it) }, "\"$text\" ends in an ellipsis")
    assertFalse(layout.didOverflowHeight, "\"$text\" is cut at the bottom")
    for (line in 0 until layout.lineCount) {
        val end = layout.getLineEnd(line, visibleEnd = true)
        if (end in 1 until text.length) {
            assertFalse(text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit(), "\"$text\" breaks inside a word")
        }
    }
    val last = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
    assertEquals(text.trimEnd().length, text.substring(0, last).trimEnd().length, "\"$text\" loses its end")
}
