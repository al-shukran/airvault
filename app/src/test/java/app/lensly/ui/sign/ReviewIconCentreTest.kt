package app.lensly.ui.sign

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.lookalikeWarningText
import app.lensly.ui.components.BannerTone
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LenslyClearTheme
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Under the approved Lensly look, the icon of the review's warning banner and of its lookalike warning is centred on the first line of the title
 * beside it, at the normal text size and at the largest (#3514). The test measures the pixels of the icon against the layout of the title and
 * fails for a difference over [TOLERANCE_DP].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewIconCentreTest {
    @get:Rule
    val compose = createComposeRule()

    private var density = 1f

    private fun show(fontScale: Float, content: @Composable () -> Unit) {
        compose.setContent {
            val base = LocalDensity.current
            density = base.density
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                LenslyClearTheme { Box(Modifier.width(340.dp).testTag(BOX)) { content() } }
            }
        }
        compose.waitForIdle()
    }

    private fun assertIconOnFirstLine(title: String, what: String) {
        val box = compose.onNodeWithTag(BOX)
        val boxBounds: Rect = box.fetchSemanticsNode().boundsInRoot
        val titleNode = compose.onNode(hasText(title), useUnmergedTree = true)
        val results = mutableListOf<TextLayoutResult>()
        titleNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val layout = results.first()
        val lineCentre = titleNode.fetchSemanticsNode().boundsInRoot.top - boxBounds.top + (layout.getLineTop(0) + layout.getLineBottom(0)) / 2f

        val map = box.captureToImage().toPixelMap()
        val background = map[(4 * density).toInt(), map.height / 2]
        var top = Int.MAX_VALUE
        var bottom = Int.MIN_VALUE
        // The icon sits in the left padding of the box: 14 dp of padding, then 18 dp of icon.
        // Only the rows down to the end of the first line of the title, so the text of the rows below does not count.
        val rows = (titleNode.fetchSemanticsNode().boundsInRoot.top - boxBounds.top + layout.getLineBottom(0) + 4 * density).toInt().coerceAtMost(map.height)
        for (y in 0 until rows) for (x in (14 * density).toInt() until (32 * density).toInt()) {
            if (differs(map[x, y], background)) {
                top = minOf(top, y)
                bottom = maxOf(bottom, y + 1)
            }
        }
        assertTrue(top != Int.MAX_VALUE, "$what: no icon drawn")
        val iconCentre = (top + bottom) / 2f
        assertTrue(abs(iconCentre - lineCentre) / density <= TOLERANCE_DP, "$what: icon centre $iconCentre px, first line centre $lineCentre px")
    }

    private fun differs(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > 0.3f

    private val banner = listOf(RiskItem("Call C is unknown.", BannerTone.Warning))
    private val saved = AddressBookEntry("entry-1", "0x9f8f3b21c44d09ae7f1c55d2a8b6e4917d0579a2", "Exchange deposit", null)

    @Test
    fun theWarningBannerIconIsOnTheFirstLineOfItsTitle() {
        show(1f) { RiskBanner(items = banner) }
        assertIconOnFirstLine("1 Warning — Review before Signing", "banner")
    }

    @Test
    fun theWarningBannerIconIsOnTheFirstLineOfItsTitleAtTheLargestText() {
        show(2f) { RiskBanner(items = banner) }
        assertIconOnFirstLine("1 Warning — Review before Signing", "banner at 2.0")
    }

    @Test
    fun theLookalikeWarningIconIsOnTheFirstLineOfItsTitle() {
        show(1f) { ClearLookalike(saved) }
        assertIconOnFirstLine(lookalikeWarningText(saved), "lookalike")
    }

    @Test
    fun theLookalikeWarningIconIsOnTheFirstLineOfItsTitleAtTheLargestText() {
        show(2f) { ClearLookalike(saved) }
        assertIconOnFirstLine(lookalikeWarningText(saved), "lookalike at 2.0")
    }

    private companion object {
        const val BOX = "review-icon-centre-box"
        const val TOLERANCE_DP = 1.0f
    }
}
