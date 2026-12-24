package app.lensly.ui.flow

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.CoverTheme
import app.lensly.ui.wallet.PasswordStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The App Password check before a signature says how many tries are left before the erase, and the progress row takes its place while busy. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class ConfirmPasswordWarningTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theTriesLeftShowUntilThePasswordIsChecked() {
        var busy by mutableStateOf(false)
        compose.setContent {
            CoverTheme {
                ConfirmPasswordScreen(length = 0, busy = busy, onKey = {}, onBackspace = {}, onSubmit = {}, warning = eraseWarning(2))
            }
        }

        compose.onNodeWithText("2 tries left before this vault is erased", useUnmergedTree = true).assertExists()

        busy = true
        compose.waitForIdle()

        compose.onNodeWithText("2 tries left before this vault is erased", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Checking", useUnmergedTree = true).assertExists()
    }

    /** The notice of a cancelled device check never hides how many tries are left (#4324). */
    @Test
    fun aCancelledDeviceCheckShowsItsNoticeWithTheTriesLeft() {
        compose.setContent {
            CoverTheme {
                ConfirmPasswordScreen(length = 0, busy = false, onKey = {}, onBackspace = {}, onSubmit = {}, warning = eraseWarning(1), cancelled = true)
            }
        }

        compose.onNodeWithText("Screen lock not confirmed. This try counts.", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(
            "1 try left before this vault is erased. Cancelling the screen lock erases it too.",
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    /** After a try during a Failure Delay the wait takes the notice's place, is spoken, and never hides how many tries are left (#4339). */
    @Test
    fun aDelayedTryShowsTheWaitWithTheTriesLeft() {
        compose.setContent {
            CoverTheme {
                ConfirmPasswordScreen(length = 0, busy = false, onKey = {}, onBackspace = {}, onSubmit = {}, warning = eraseWarning(2), waitMs = 38_000L)
            }
        }

        compose.onNodeWithText("Next try in 38 s", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Next try in 38 s").assertExists()
        compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).assertDoesNotExist()
        compose.onNodeWithText("2 tries left before this vault is erased", useUnmergedTree = true).assertIsDisplayed()
    }

    /** On a short 360 dp phone at the largest text the last try's warning ends above the keyboard, not under it (#4338). */
    @Test
    @Config(qualifiers = "w360dp-h592dp-port-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLastTrysWarningEndsAboveTheKeyboard() {
        compose.setContent {
            CoverTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    ConfirmPasswordScreen(
                        length = 0, busy = false, onKey = {}, onBackspace = {}, onSubmit = {}, warning = eraseWarning(1), cancelled = true,
                    )
                }
            }
        }

        val keyboardTop = compose.onNodeWithContentDescription("1").fetchSemanticsNode().positionInRoot.y
        val node = compose.onNodeWithText(eraseWarning(1), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val bottom = node.positionInRoot.y + layouts.single().multiParagraph.height
        assertTrue("the warning ends at $bottom px, under the keyboard at $keyboardTop px", bottom <= keyboardTop)
    }

    /**
     * With the system bars a 640 dp phone has about 568 dp to use, less than the last try's notices need at the largest text. The field block
     * then scrolls, so the warning can be read to its end above the keyboard (#4340).
     */
    @Test
    @Config(qualifiers = "w360dp-h568dp-port-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLastTrysWarningScrollsIntoViewInTheLeastRoom() {
        compose.setContent {
            CoverTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    ConfirmPasswordScreen(
                        length = 0, busy = false, onKey = {}, onBackspace = {}, onSubmit = {}, warning = eraseWarning(1), cancelled = true,
                    )
                }
            }
        }

        compose.onNodeWithText(eraseWarning(1), useUnmergedTree = true).performScrollTo()

        assertWholeAboveTheKeyboard(eraseWarning(1))
    }

    @Test
    fun aRefusedTryIsInTheAccessibilityTreeOfTheSignPage() = assertAnnounced {
        ConfirmPasswordScreen(length = 0, busy = false, onKey = {}, onBackspace = {}, onSubmit = {}, refused = true)
    }

    @Test
    fun aRefusedTryIsInTheAccessibilityTreeOfThePasswordStep() = assertAnnounced {
        PasswordStep(
            busy = false,
            length = 0,
            onKey = {},
            onBackspace = {},
            onSubmit = {},
            onBack = {},
            modifier = Modifier,
            title = "Show Secret",
            prompt = "Enter your Application Password.",
            stepCount = 2,
            refused = true,
        )
    }

    /** All lines of [text] are on screen: none is clipped away, and the last ends above the top row of keys. */
    private fun assertWholeAboveTheKeyboard(text: String) {
        val keyboardTop = compose.onNodeWithContentDescription("1").fetchSemanticsNode().boundsInRoot.top
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val full = layouts.single().multiParagraph.height
        val bounds = node.boundsInRoot
        assertTrue("\"$text\" shows ${bounds.height} px of $full px", bounds.height >= full)
        assertTrue("\"$text\" ends at ${bounds.bottom} px, under the keyboard at $keyboardTop px", bounds.bottom <= keyboardTop)
    }

    /** A screen reader reads the platform's accessibility tree, which leaves out a node with empty bounds. */
    private fun assertAnnounced(page: @Composable () -> Unit) {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            CoverTheme(page)
        }
        val id = compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).fetchSemanticsNode().id

        val info = compose.runOnIdle { view.accessibilityNodeProvider.createAccessibilityNodeInfo(id) }

        assertEquals(REFUSED_ANNOUNCEMENT, info?.contentDescription?.toString())
    }
}
