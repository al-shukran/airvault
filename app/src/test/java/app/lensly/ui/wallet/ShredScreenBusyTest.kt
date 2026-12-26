package app.lensly.ui.wallet

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import app.lensly.ui.flow.ShredStep
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Robolectric's mark for "no haptic was played on this view". */
private const val NO_HAPTIC = -1

/**
 * While the erase runs, Cancel and the red action of a destructive screen take no tap: they read as disabled, a tap reaches neither
 * callback, and no key haptic plays (#3519). Before the erase both take a tap and play the haptic.
 */
@RunWith(RobolectricTestRunner::class)
class ShredScreenBusyTest {
    @get:Rule
    val compose = createComposeRule()

    private var confirms = 0
    private var backs = 0
    private lateinit var view: View

    private fun show(busy: Boolean) = compose.setContent {
        view = LocalView.current
        ShredScreen(
            step = ShredStep.Confirm(busy = busy),
            copy = COPY,
            passwordLength = 0,
            onKey = {},
            onBackspace = {},
            onSubmit = {},
            onConfirm = { confirms++ },
            onBack = { backs++ },
        )
    }

    /** The button labelled [label]; the title can carry the same word, so the match also needs a click action. */
    private fun button(label: String): SemanticsNodeInteraction = compose.onNode(hasText(label) and hasClickAction())

    @Test
    fun busyButtonsTakeNoTapAndPlayNoHaptic() {
        show(busy = true)
        button("Cancel").assertIsNotEnabled().performClick()
        button(COPY.action).assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals(0, confirms, "the action fired while the erase runs")
        assertEquals(0, backs, "Cancel fired while the erase runs")
        assertEquals(NO_HAPTIC, shadowOf(view).lastHapticFeedbackPerformed(), "a busy button played the key haptic")
    }

    @Test
    fun idleButtonsTakeTheTap() {
        show(busy = false)
        button(COPY.action).assertIsEnabled().performClick()
        button("Cancel").assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(1, confirms)
        assertEquals(1, backs)
        assertEquals(HapticFeedbackConstants.KEYBOARD_TAP, shadowOf(view).lastHapticFeedbackPerformed())
    }

    private companion object {
        val COPY = ShredCopy(title = "Wipe", prompt = "Prompt", warningTitle = "Erases Everything", warning = "Warning", action = "Wipe")
    }
}
