package app.lensly.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.lensly.ui.camera.CameraMode
import app.lensly.ui.camera.GalleryThumbnail
import app.lensly.ui.camera.RoundControl
import app.lensly.ui.camera.ShutterButton
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A keyboard focus on a control with indication null draws its ring (#4122), and only a focused control does (#4254). The ring is pinned
 * by its drawn pixels, and by the semantics flag it sets where it is drawn.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class FocusRingTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var inputMode: InputModeManager

    /** Sets the content in touch input, where nothing is focused until a test asks for it. */
    private fun setTouchContent(content: @Composable () -> Unit) {
        compose.setContent {
            inputMode = LocalInputModeManager.current
            content()
        }
    }

    /** Switches to keyboard input, so that requestFocus takes focus as it does with a hardware keyboard. */
    private fun switchToKeyboard() {
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    /** Sets the content, then switches to keyboard input. Keyboard input focuses a control on its own, so only a test that wants that uses it. */
    private fun setKeyboardContent(content: @Composable () -> Unit) {
        setTouchContent(content)
        switchToKeyboard()
    }

    @Test
    fun pillButtonDrawsItsRingWhenFocused() {
        setKeyboardContent {
            LumenTheme { PillButton(text = "Continue", onClick = {}, modifier = Modifier.testTag(TAG)) }
        }
        compose.onNodeWithTag(TAG).requestFocus()
        compose.onNodeWithTag(TAG).assert(SemanticsMatcher.keyIsDefined(FocusRingShownKey))
    }

    @Test
    fun listRowDrawsItsRingWhenFocused() {
        setKeyboardContent {
            LumenTheme { ListRow(onClick = {}, modifier = Modifier.testTag(TAG)) { Text("Row") } }
        }
        compose.onNodeWithTag(TAG).requestFocus()
        compose.onNodeWithTag(TAG).assert(SemanticsMatcher.keyIsDefined(FocusRingShownKey))
    }

    @Test
    fun aFocusedPillButtonDrawsDifferentPixelsFromAnUnfocusedOne() {
        setTouchContent {
            LumenTheme { PillButton(text = "Continue", onClick = {}, modifier = Modifier.testTag(TAG)) }
        }
        val unfocused = compose.onNodeWithTag(TAG).captureToImage().asAndroidBitmap()
        switchToKeyboard()
        compose.onNodeWithTag(TAG).requestFocus()
        compose.waitForIdle()
        val focused = compose.onNodeWithTag(TAG).captureToImage().asAndroidBitmap()
        assertFalse(focused.sameAs(unfocused), "the focused button draws the same pixels as the unfocused one: no ring")
    }

    @Test
    fun anUnfocusedPillButtonDrawsNoRing() {
        setTouchContent {
            LumenTheme { PillButton(text = "Continue", onClick = {}, modifier = Modifier.testTag(TAG)) }
        }
        compose.onNodeWithTag(TAG).assert(SemanticsMatcher.keyNotDefined(FocusRingShownKey))
    }

    @Test
    fun aFocusedSecureKeyboardKeyDrawsItsRing() {
        setKeyboardContent {
            LumenTheme { SecureKeyboard(onKey = {}, onBackspace = {}, onDone = {}) }
        }
        compose.onAllNodes(
            isFocusable() and (hasContentDescription("x") or hasAnyAncestor(hasContentDescription("x"))),
            useUnmergedTree = true,
        ).onFirst().requestFocus()
        compose.onNode(
            SemanticsMatcher.keyIsDefined(FocusRingShownKey) and hasAnyAncestor(hasContentDescription("x")),
            useUnmergedTree = true,
        ).assertExists()
    }

    @Test
    fun aFocusedGalleryThumbnailDrawsItsRing() {
        setKeyboardContent {
            LumenTheme { GalleryThumbnail(onClick = {}, enabled = true, onPlaced = {}) }
        }
        compose.onNodeWithContentDescription("Open gallery").requestFocus()
        compose.onNodeWithContentDescription("Open gallery").assert(SemanticsMatcher.keyIsDefined(FocusRingShownKey))
    }

    @Test
    fun aFocusedShutterButtonDrawsItsRing() {
        setKeyboardContent {
            LumenTheme { ShutterButton(mode = CameraMode.PHOTO, recording = false, onClick = {}, onPlaced = {}) }
        }
        compose.onNodeWithContentDescription("Take photo").requestFocus()
        compose.onNodeWithContentDescription("Take photo").assert(SemanticsMatcher.keyIsDefined(FocusRingShownKey))
    }

    @Test
    fun aFocusedRoundControlDrawsItsRing() {
        setKeyboardContent {
            LumenTheme { RoundControl(size = 56.dp, contentDescription = "Switch camera", onClick = {}) {} }
        }
        compose.onNodeWithContentDescription("Switch camera").requestFocus()
        compose.onNodeWithContentDescription("Switch camera").assert(SemanticsMatcher.keyIsDefined(FocusRingShownKey))
    }

    private companion object {
        const val TAG = "focusable"
    }
}
