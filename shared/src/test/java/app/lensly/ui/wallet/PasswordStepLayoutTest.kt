package app.lensly.ui.wallet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.CoverTheme
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * After a cancelled device check the App Password step shows the notice and, near the erase, the tries left. On a 360 dp phone at large text
 * both show whole, in Lumio's look and in Lensly's: the words above the field give way (#4324).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PasswordStepLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-420dpi")
    fun lumioAt800DpAndFont200() = assertBothLinesWhole(lumio, fontScale = 2f)

    @Test
    @Config(qualifiers = "w360dp-h740dp-port-420dpi")
    fun lumioAt740DpAndFont180() = assertBothLinesWhole(lumio, fontScale = 1.8f)

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-420dpi")
    fun lumioAt640DpAndFont130() = assertBothLinesWhole(lumio, fontScale = 1.3f)

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-420dpi")
    fun lenslyAt640DpAndFont140() = assertBothLinesWhole(lensly, fontScale = 1.4f)

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-420dpi")
    fun lenslyAt640DpAndFont145() = assertBothLinesWhole(lensly, fontScale = 1.45f)

    @Test
    @Config(qualifiers = "w360dp-h592dp-port-420dpi")
    fun lenslyAt592DpAndFont130() = assertBothLinesWhole(lensly, fontScale = 1.3f)

    @Test
    @Config(qualifiers = "w360dp-h592dp-port-420dpi")
    fun lenslyAt592DpAndFont145() = assertBothLinesWhole(lensly, fontScale = 1.45f)

    /**
     * The smallest room: here the words above the field have to give up all of it. The sentence that the last try's warning adds does not
     * fit whole here (#4340), so only the tries left before it must show.
     */
    @Test
    @Config(qualifiers = "w360dp-h592dp-port-420dpi")
    fun lenslyAt592DpAndFont200() = assertBothLinesWhole(lensly, fontScale = 2f, warningShown = "1 try left before this vault is erased.")

    private val lumio: @Composable (@Composable () -> Unit) -> Unit = { content -> LumenTheme { ClearAirTheme(content) } }
    private val lensly: @Composable (@Composable () -> Unit) -> Unit = { content -> CoverTheme { LenslyClearTheme(content = content) } }

    private fun assertBothLinesWhole(
        theme: @Composable (@Composable () -> Unit) -> Unit,
        fontScale: Float,
        warningShown: String = eraseWarning(1),
    ) {
        compose.setContent {
            theme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    PasswordStep(
                        busy = false,
                        length = 0,
                        onKey = {},
                        onBackspace = {},
                        onSubmit = {},
                        onBack = {},
                        modifier = Modifier,
                        title = "Device Protection",
                        prompt = "Enter your Application Password to turn on Biometric Unlock.",
                        stepCount = 2,
                        warning = eraseWarning(1),
                        cancelled = true,
                    )
                }
            }
        }
        assertShown(DEVICE_CHECK_NOTICE)
        assertShown(eraseWarning(1), warningShown)
    }

    /** The visible height of [text] holds every line down to the end of [start], by default all of it: none is squeezed or clipped away. */
    private fun assertShown(text: String, start: String = text) {
        val node = compose.onNodeWithText(text, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        val needed = if (start == text) layout.multiParagraph.height else layout.getLineBottom(layout.getLineForOffset(start.length - 1))
        assertTrue(node.boundsInRoot.height >= needed, "\"$start\" shows ${node.boundsInRoot.height} px of $needed px")
    }
}
