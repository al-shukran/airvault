package app.lensly.ui.a11y

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.pressOutset
import app.lensly.ui.home.SelectionBar
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LumenTheme
import app.lensly.ui.wallet.FlowOutlineButton
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val clickTarget = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

/** Touch targets of Lensly controls are at least 48 dp, and an outset press area leaves the layout where it was. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-port-mdpi")
class TouchTargetTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun pressOutsetGivesA48DpTargetAndLeavesTheLayoutAlone() {
        compose.setContent {
            LumenTheme {
                Row {
                    Box(Modifier.pressOutset(Modifier.clickable {}, horizontal = 12.dp, vertical = 12.dp).size(24.dp))
                    Spacer(Modifier.size(10.dp).testTag("after"))
                }
            }
        }
        compose.onNode(clickTarget).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("after").assertLeftPositionInRootIsEqualTo(24.dp)
    }

    @Test
    fun flowOutlineButtonIsAtLeast48Dp() {
        compose.setContent { LenslyClearTheme { FlowOutlineButton(text = "Skip", onClick = {}) } }
        compose.onNode(clickTarget).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun selectionDoneIsAtLeast48Dp() {
        compose.setContent { LenslyClearTheme { SelectionBar(count = 2, onDone = {}) } }
        compose.onNode(clickTarget).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }
}
