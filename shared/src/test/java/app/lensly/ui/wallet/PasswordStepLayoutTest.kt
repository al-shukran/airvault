package app.lensly.ui.wallet

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.gate.waitNotice
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.CoverTheme
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LumenTheme
import kotlin.math.roundToInt
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * After a cancelled device check the App Password step shows the notice and, near the erase, the tries left. On a 360 dp phone at large text
 * both show whole, in Lumio's look and in Lensly's: the words above the field give way (#4324). So does the wait that takes the notice's place after
 * a try made during a Failure Delay, at its longest (#4339).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PasswordStepLayoutTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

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

    /** The smallest room: here the words above the field have to give up all of it. */
    @Test
    @Config(qualifiers = "w360dp-h592dp-port-420dpi")
    fun lenslyAt592DpAndFont200() = assertBothLinesWhole(lensly, fontScale = 2f)

    /** A 664 dp window with a 24 dp status bar and a 48 dp navigation bar leaves 592 dp, so the field block closes up there too (#4340). */
    @Test
    @Config(qualifiers = "w360dp-h664dp-port-420dpi")
    fun lenslyAt664DpWithSystemBarsAndFont200() = assertBothLinesWhole(lensly, fontScale = 2f, systemBars = true)

    private val lumio: @Composable (@Composable () -> Unit) -> Unit = { content -> LumenTheme { ClearAirTheme(content) } }
    private val lensly: @Composable (@Composable () -> Unit) -> Unit = { content -> CoverTheme { LenslyClearTheme(content = content) } }

    private fun assertBothLinesWhole(theme: @Composable (@Composable () -> Unit) -> Unit, fontScale: Float, systemBars: Boolean = false) {
        var waitMs by mutableStateOf<Long?>(null)
        if (systemBars) compose.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false) }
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
                        cancelled = waitMs == null,
                        waitMs = waitMs,
                    )
                }
            }
        }
        if (systemBars) showSystemBars()
        assertWhole(DEVICE_CHECK_NOTICE)
        assertWhole(eraseWarning(1))

        waitMs = LONGEST_WAIT_MS
        compose.waitForIdle()
        assertWhole(waitNotice(LONGEST_WAIT_MS))
        assertWhole(eraseWarning(1))
    }

    /** Gives the window the bars of a phone: a 24 dp status bar and a 48 dp navigation bar. */
    private fun showSystemBars() {
        compose.runOnUiThread {
            val density = compose.activity.resources.displayMetrics.density
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (24 * density).roundToInt(), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (48 * density).roundToInt()))
                .build()
            ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets)
        }
        compose.waitForIdle()
    }

    /** The visible height of [text] is the height of all its lines: nothing is squeezed or clipped away. */
    private fun assertWhole(text: String) {
        val node = compose.onNodeWithText(text, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val full = layouts.single().multiParagraph.height
        assertTrue(node.boundsInRoot.height >= full, "\"$text\" shows ${node.boundsInRoot.height} px of $full px")
    }

    private companion object {
        /** 59 min 59 s, just under the longest Failure Delay. */
        const val LONGEST_WAIT_MS = 3_599_000L
    }
}
