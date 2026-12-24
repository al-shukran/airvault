package app.lensly.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.theme.CoverTheme
import app.lensly.ui.theme.LenslyClearTheme
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** On a 360 by 592 dp phone the current step of a change closes up its field, so the headline above it is not cut (#4340). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h592dp-port-420dpi")
class ChangePasswordShortWindowTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theAppPasswordHeadlineShowsWholeAtFont130() = assertHeadlineWhole(ChangeCopy.APP_PASSWORD)

    @Test
    fun theDuressPasswordHeadlineShowsWholeAtFont130() = assertHeadlineWhole(ChangeCopy.DURESS_PASSWORD)

    private fun assertHeadlineWhole(copy: ChangeCopy) {
        compose.setContent {
            CoverTheme {
                LenslyClearTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                        ChangePasswordScreen(
                            state = ChangePasswordState(),
                            onKey = {},
                            onBackspace = {},
                            onSubmit = {},
                            onBack = {},
                            onDone = {},
                            copy = copy,
                        )
                    }
                }
            }
        }

        val node = compose.onNodeWithText("Current", useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val full = layouts.single().multiParagraph.height
        assertTrue(node.boundsInRoot.height >= full, "the headline shows ${node.boundsInRoot.height} px of $full px")
    }
}
