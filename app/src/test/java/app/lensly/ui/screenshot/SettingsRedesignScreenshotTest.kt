package app.lensly.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.flow.ShredStep
import app.lensly.ui.navigation.CoverGateLook
import app.lensly.ui.navigation.REMOVE_DURESS_COPY
import app.lensly.ui.navigation.UnlockUi
import app.lensly.ui.settings.EntryGesturePracticeStep
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.wallet.PasswordStep
import app.lensly.ui.wallet.ShredScreen
import androidx.compose.ui.Modifier
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val CLEAR_THEME: @Composable (@Composable () -> Unit) -> Unit = { LenslyClearTheme(content = it) }

/**
 * The Settings screens that had no screenshot (#3517): Remove Duress Password (SET-4) in its two steps, and the change of the Hidden Entry
 * Gesture (SET-8) in its two steps, the App Password and the practice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsRedesignScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun removeDuressPassword() = compose.snapshot("remove_duress_password", theme = CLEAR_THEME) { RemoveDuress(ShredStep.Password(busy = false)) }

    @Test
    fun removeDuressWarning() = compose.snapshot("remove_duress_warning", theme = CLEAR_THEME) { RemoveDuress(ShredStep.Confirm(busy = false)) }

    @Test
    fun entryGestureChangePassword() = compose.snapshot("entry_gesture_change_password", theme = CLEAR_THEME) {
        PasswordStep(
            busy = false,
            length = 0,
            onKey = {},
            onBackspace = {},
            onSubmit = {},
            onBack = {},
            modifier = Modifier,
            title = "Hidden Entry Gesture",
            prompt = "Enter your Application Password to change the gesture.",
            stepCount = 2,
        )
    }

    /** The App Password asked again on the way back from the file picker: the same step, alone, so it has no step line. */
    @Test
    fun confirmPasswordAgain() = compose.snapshot("confirm_password_again", theme = { it() }) {
        CoverGateLook.ConfirmPassword(
            UnlockUi(
                length = 6,
                busy = false,
                refused = false,
                triesLeft = null,
                biometricOff = false,
                waitMs = null,
                onClose = {},
                onKey = {},
                onBackspace = {},
                onSubmit = {},
            ),
        )
    }

    @Test
    fun entryGesturePractice() = compose.snapshot("entry_gesture_practice", theme = CLEAR_THEME) {
        EntryGesturePracticeStep(gesture = EntryGesture.SWITCH_THEN_SHUTTER_HOLD, onPerformed = {}, onBack = {})
    }
}

@Composable
private fun RemoveDuress(step: ShredStep) {
    ShredScreen(
        step = step,
        copy = REMOVE_DURESS_COPY,
        passwordLength = 0,
        onKey = {},
        onBackspace = {},
        onSubmit = {},
        onConfirm = {},
        onBack = {},
    )
}
