package app.lensly.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import app.lensly.R
import app.lensly.ui.gate.PolicyError
import app.lensly.ui.theme.LenslyClearTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Duress Password set under LenslyClearTheme at double text size in a small window: the password field, its refusal and the keyboard fill most
 * of the screen, and the Duress warning above them can still be scrolled into view, as can the refusal.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h480dp-port-420dpi")
class ClearPasswordLargeTextTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theDuressWarningAndTheRefusalCanBeScrolledIntoView() {
        lateinit var warning: String
        compose.setContent {
            warning = stringResource(R.string.duress_password_warning)
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                LenslyClearTheme {
                    ChangePasswordScreen(
                        copy = ChangeCopy.DURESS_PASSWORD.copy(warning = warning),
                        state = ChangePasswordState(step = ChangeStep.New, length = 4, error = PolicyError.TooShort),
                        onKey = {},
                        onBackspace = {},
                        onSubmit = {},
                        onBack = {},
                        onDone = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(warning, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Use 12 or more characters.", substring = true, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
    }
}
