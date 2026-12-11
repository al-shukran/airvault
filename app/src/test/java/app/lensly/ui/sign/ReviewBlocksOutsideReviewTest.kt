package app.lensly.ui.sign

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LenslyClearTheme
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The review blocks take the approved review look only inside a review. The Activity record sheet draws a Bitcoin output's Script with
 * [ReviewField] under LenslyClearTheme, and it keeps its own look there: the label above the value (#3514 review).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class ReviewBlocksOutsideReviewTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(theme: @Composable (@Composable () -> Unit) -> Unit) {
        compose.setContent {
            theme { Box(Modifier.width(340.dp)) { ReviewField(label = LABEL, value = SCRIPT, logo = {}, isAddress = false) } }
        }
        compose.waitForIdle()
    }

    private fun valueIsUnderLabel(): Boolean {
        val label = compose.onNodeWithText(LABEL, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val value = compose.onNodeWithText(SCRIPT, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        return value.top >= label.bottom
    }

    @Test
    fun aFieldUnderTheThemeAloneKeepsItsLabelAboveItsValue() {
        show { LenslyClearTheme(content = it) }
        assertTrue(valueIsUnderLabel(), "a field outside a review keeps its label above its value")
    }

    @Test
    fun aFieldInsideAReviewTakesTheApprovedLook() {
        // The approved look sets a short value on its label's line, as a fact row.
        show { ClearReviewTheme(content = it) }
        assertTrue(!valueIsUnderLabel(), "a short field inside a review is a fact row")
    }

    private companion object {
        const val LABEL = "Script"
        const val SCRIPT = "6a0548656c6c6f"
    }
}
