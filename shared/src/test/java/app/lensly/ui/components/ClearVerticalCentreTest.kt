package app.lensly.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
 * Under the Lensly Clear look, the text of a box has as much room above its line as below it, and an icon beside it is centred on its first line
 * (#3557). The test measures the layout bounds of each text against the box it sits in, and the pixels of a note's icon against its first line,
 * and fails for any difference over [TOLERANCE_DP].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearVerticalCentreTest {

    @get:Rule
    val compose = createComposeRule()

    private var density = 1f

    private fun show(fontScale: Float = 1f, width: Int = 340, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            val base = LocalDensity.current
            density = base.density
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                LenslyClearTheme { Box(Modifier.width(width.dp).testTag(BOX)) { content() } }
            }
        }
        compose.waitForIdle()
    }

    private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot

    /** The room above and below the text's line inside [boxTag] is equal. */
    private fun assertTextCentred(text: String, boxTag: String = BOX, what: String = text) {
        val box = bounds(compose.onNodeWithTag(boxTag))
        val line = bounds(compose.onNode(hasText(text), useUnmergedTree = true))
        val above = (line.top - box.top) / density
        val below = (box.bottom - line.bottom) / density
        assertTrue(abs(above - below) <= TOLERANCE_DP, "$what: $above dp above the text, $below dp below")
    }

    /** The icon of a note, found by its pixels in the left padding, is centred on the first line of its text. */
    private fun assertIconOnFirstLine(firstText: String, what: String) {
        val note = compose.onNodeWithTag(NOTE)
        val noteBounds = bounds(note)
        val textNode = compose.onNode(hasText(firstText), useUnmergedTree = true)
        val results = mutableListOf<TextLayoutResult>()
        textNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val layout = results.first()
        val lineCentre = bounds(textNode).top - noteBounds.top + (layout.getLineTop(0) + layout.getLineBottom(0)) / 2f

        val map = note.captureToImage().toPixelMap()
        val background = map[(4 * density).toInt(), map.height / 2]
        val from = (ICON_FROM_DP * density).toInt()
        val to = (ICON_TO_DP * density).toInt()
        var top = Int.MAX_VALUE
        var bottom = Int.MIN_VALUE
        for (y in 0 until map.height) for (x in from until to) {
            if (differs(map[x, y], background)) {
                top = minOf(top, y)
                bottom = maxOf(bottom, y + 1)
            }
        }
        assertTrue(top != Int.MAX_VALUE, "$what: no icon drawn")
        val iconCentre = (top + bottom) / 2f
        assertTrue(
            abs(iconCentre - lineCentre) / density <= TOLERANCE_DP,
            "$what: icon $top..$bottom px (centre $iconCentre), first line centre $lineCentre px, line 0 ${layout.getLineTop(0)}..${layout.getLineBottom(0)}, density $density, note $noteBounds",
        )
    }

    private fun differs(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > 0.3f

    private fun note(message: String, tone: BannerTone, title: String? = null) = @androidx.compose.runtime.Composable {
        Box(Modifier.testTag(NOTE)) { InlineBanner(message = message, tone = tone, title = title) }
    }

    @Test
    fun theWarningNoteOfTheKeyScreenIsCentred() {
        show(content = note(WARNING, BannerTone.Warning))
        assertTextCentred(WARNING, NOTE, "warning note")
        assertIconOnFirstLine(WARNING, "warning note")
    }

    @Test
    fun theErrorNoteOfTheKeyScreenIsCentred() {
        show(content = note(ERROR, BannerTone.Error))
        assertTextCentred(ERROR, NOTE, "error note")
        assertIconOnFirstLine(ERROR, "error note")
    }

    @Test
    fun theInfoNoteWithATitleIsCentredOnItsTitleLine() {
        show(content = note(ERROR, BannerTone.Info, title = "Heads up"))
        assertIconOnFirstLine("Heads up", "info note with a title")
    }

    @Test
    fun aNoteOfSeveralLinesHasEqualRoomAndItsIconIsOnTheFirstLine() {
        show(width = 220, content = note(LONG, BannerTone.Warning))
        assertTextCentred(LONG, NOTE, "multi-line note")
        assertIconOnFirstLine(LONG, "multi-line note")
    }

    @Test
    fun aNoteAtDoubleTextSizeHasEqualRoomAndItsIconIsOnTheFirstLine() {
        show(fontScale = 2f, content = note(WARNING, BannerTone.Warning))
        assertTextCentred(WARNING, NOTE, "note at 200%")
        assertIconOnFirstLine(WARNING, "note at 200%")
    }

    @Test
    fun aFilterChipsLabelIsCentredInItsTouchTarget() {
        show { FilterChips(items = listOf("Filter"), selected = 0, onSelect = {}) }
        assertTextCentred("Filter", what = "chip")
    }

    @Test
    fun theLabelOfThePrimaryCapsuleIsCentred() {
        show { PillButton(text = "Continue", onClick = {}, accent = true) }
        assertTextCentred("Continue", what = "primary capsule")
    }

    @Test
    fun theLabelOfTheDestructiveCapsuleIsCentredAtDoubleTextSize() {
        show(fontScale = 2f) { DestructiveButton(text = "Erase", onClick = {}) }
        assertTextCentred("Erase", what = "destructive capsule at 200%")
    }

    @Test
    fun aTextFieldsValueIsCentredInTheField() {
        show { LenslyTextField(value = "0xabc") }
        assertTextCentred("0xabc", what = "text field")
    }

    @Test
    fun aCheckboxLabelIsCentredInItsRow() {
        show { LenslyCheckbox(label = "I wrote it down", checked = true, onCheckedChange = {}) }
        assertTextCentred("I wrote it down", what = "checkbox row")
    }

    private companion object {
        const val BOX = "box"
        const val NOTE = "note"
        const val TOLERANCE_DP = 1f
        const val ICON_FROM_DP = 14f
        const val ICON_TO_DP = 32f
        const val WARNING = "A lost key is lost funds. Lensly cannot make this key again."
        const val ERROR = "Not a private key. Check the 64 hex digits."
        const val LONG = "A lost key is lost funds. Lensly cannot make this key again, and nobody else can make it for you either."
    }
}
