package app.lensly.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.ui.gate.CreatePasswordScreen
import app.lensly.ui.gate.CreatePasswordState
import app.lensly.ui.gate.CreateStep
import app.lensly.ui.gate.PolicyError
import app.lensly.ui.gate.UnavailableScreen
import app.lensly.ui.gate.UnlockScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The gate screens, one snapshot per state: password creation (both steps, the hint, each rejection, and creating) and
 * unlock (idle and unlocking), and the unavailable screen. Record with :app:recordRoborazziDebug.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GateScreensScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun createPasswordFirstStepEmpty() = compose.snapshot("create_password_enter_empty", theme = coverTheme) {
        create(CreatePasswordState())
    }

    @Test
    fun createPasswordCountsDownToTheMinimum() = compose.snapshot("create_password_enter_hint", theme = coverTheme) {
        create(CreatePasswordState(length = 5))
    }

    @Test
    fun createPasswordRefusesAShortPassword() = compose.snapshot("create_password_enter_too_short", theme = coverTheme) {
        create(CreatePasswordState(error = PolicyError.TooShort))
    }

    @Test
    fun createPasswordRefusesAWeakPassword() = compose.snapshot("create_password_enter_too_weak", theme = coverTheme) {
        create(CreatePasswordState(error = PolicyError.TooWeak))
    }

    @Test
    fun createPasswordConfirmStep() = compose.snapshot("create_password_confirm", theme = coverTheme) {
        create(CreatePasswordState(step = CreateStep.Confirm, length = 6))
    }

    @Test
    fun createPasswordMismatch() = compose.snapshot("create_password_mismatch", theme = coverTheme) {
        create(CreatePasswordState(step = CreateStep.Confirm, error = PolicyError.Mismatch))
    }

    @Test
    fun createPasswordCreatingVault() = compose.snapshot("create_password_creating", theme = coverTheme) {
        create(CreatePasswordState(step = CreateStep.Confirm, length = 10), busy = true)
    }

    @Test
    fun unlockIdle() = compose.snapshot("unlock_idle", theme = coverTheme) {
        UnlockScreen(length = 6, busy = false, onKey = {}, onBackspace = {}, onSubmit = {})
    }

    @Test
    fun unlockWhileKeyIsDerived() = compose.snapshot("unlock_unlocking", theme = coverTheme) {
        UnlockScreen(length = 0, busy = true, onKey = {}, onBackspace = {}, onSubmit = {})
    }

    @Test
    fun unavailableVault() = compose.snapshot("unavailable_vault", theme = coverTheme) {
        UnavailableScreen(onClose = {})
    }

    /** The approved large-text frames (360 x 800 dp at font scale 2, 2 px per dp): the header scrolls, the field, status line and keyboard stay. */
    @Test
    fun createPasswordAtLargeText() = compose.snapshot(
        "create_password_large_text",
        theme = coverTheme,
        frame = DpSize(360.dp, 800.dp),
        fontScale = 2f,
        density = 2f,
    ) {
        create(CreatePasswordState(length = 6))
    }

    @Test
    fun unlockAtLargeText() = compose.snapshot(
        "unlock_large_text",
        theme = coverTheme,
        frame = DpSize(360.dp, 800.dp),
        fontScale = 2f,
        density = 2f,
    ) {
        UnlockScreen(length = 6, busy = false, warning = "3 tries left before this vault is erased", onKey = {}, onBackspace = {}, onSubmit = {})
    }

    @Composable
    private fun create(state: CreatePasswordState, busy: Boolean = false) {
        CreatePasswordScreen(
            state = state,
            onKey = {},
            onBackspace = {},
            onSubmit = {},
            busy = busy,
        )
    }

    @Test
    fun createPasswordFirstStepEmptyVarstress() = compose.snapshot("create_password_enter_empty_stress", theme = coverTheme, frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        create(CreatePasswordState())
    }

    @Test
    fun unlockIdleVarstress() = compose.snapshot("unlock_idle_stress", theme = coverTheme, frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        UnlockScreen(length = 6, busy = false, onKey = {}, onBackspace = {}, onSubmit = {})
    }
}
