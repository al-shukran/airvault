package app.lumio.ui.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.ui.components.typeOnKeyboard
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.config.AutoLock
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The notice of a cancelled device check fits one line of the Auto-Lock dialog, Lumio's narrowest password check, on a 360 dp phone (#4324). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceCheckNoticeWidthTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theNoticeFitsOneLineOfTheAutoLockDialog() {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AutoLockPasswordDialog(
                        choice = AutoLock.IMMEDIATELY,
                        checkPassword = { PasswordCheck.Cancelled },
                        triesLeft = { null },
                        onClose = {},
                        onAccepted = {},
                        onErased = {},
                    )
                }
            }
        }
        compose.typeOnKeyboard("password")
        compose.onNodeWithText("Change").performClick()
        compose.waitForIdle()

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(DEVICE_CHECK_NOTICE, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(1, layouts.single().lineCount)
    }
}
