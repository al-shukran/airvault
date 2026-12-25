package app.lensly.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.LayoutDirection
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * In a right-to-left layout the keyboard rows mirror, but the preview and the alternates strip are positioned with physical pixels
 * from the keyboard's left. Their displayed boxes must still sit over the held key, not at the mirrored position.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardRtlPositionTest {

    @get:Rule
    val compose = createComposeRule()

    private var stripColor: Color = Color.Unspecified
    private var selectedColor: Color = Color.Unspecified

    private fun setKeyboard(direction: LayoutDirection, onKey: (Char) -> Unit = {}) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                LumenTheme {
                    stripColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    selectedColor = MaterialTheme.colorScheme.onSurface
                    Box(Modifier.fillMaxSize().background(Color.White)) {
                        SecureKeyboard(
                            onKey = onKey,
                            onBackspace = {},
                            onDone = {},
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(16)
        compose.waitForIdle()
    }

    private fun advanceBy(ms: Long) {
        val target = compose.mainClock.currentTime + ms
        while (compose.mainClock.currentTime < target) compose.mainClock.advanceTimeBy(5)
    }

    /** The bounding box of the pixels that differ from the white background above [keyTop]. */
    private fun nonWhiteBoundsAbove(pixels: PixelMap, keyTop: Int): Rect {
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = -1
        var bottom = -1
        for (y in 0 until keyTop.coerceAtMost(pixels.height)) {
            for (x in 0 until pixels.width) {
                if (pixels[x, y] != Color.White) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        assertTrue(right >= left && bottom >= top, "no preview pixels were drawn above the key row")
        return Rect(left.toFloat(), top.toFloat(), (right + 1).toFloat(), (bottom + 1).toFloat())
    }

    /** The bounding box of the strip's background colour in the band where the open strip is drawn. */
    private fun stripBounds(pixels: PixelMap, bandTop: Int, bandBottom: Int): Rect {
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = -1
        var bottom = -1
        for (y in bandTop.coerceAtLeast(0) until bandBottom.coerceAtMost(pixels.height)) {
            for (x in 0 until pixels.width) {
                if (pixels[x, y] == stripColor) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        assertTrue(right >= left && bottom >= top, "no alternates strip was drawn")
        return Rect(left.toFloat(), top.toFloat(), (right + 1).toFloat(), (bottom + 1).toFloat())
    }

    /** Where the open strip of [chars] above [keyDescription] is drawn, in window pixels. */
    private data class StripGeometry(val left: Float, val top: Float, val cell: Float, val chars: String, val keyCentre: Offset) {
        fun cellCentre(index: Int): Offset = Offset(left + (index + 0.5f) * cell, top + cell / 2f)

        /** A point inside cell [index], away from its centred glyph, to read the cell's background colour. */
        fun samplePoint(index: Int): Pair<Int, Int> = Pair((left + index * cell + 4f).toInt(), (top + cell / 2f).toInt())
    }

    private fun stripGeometry(keyDescription: String, chars: String): StripGeometry {
        val key = compose.onNodeWithContentDescription(keyDescription).fetchSemanticsNode().boundsInRoot
        val density = compose.density
        val cell = with(density) { ALTERNATE_CELL.toPx() }
        val rootWidth = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
        val left = alternateStripLeft(key.center.x, chars.length * cell, rootWidth)
        val top = key.top + with(density) { (ROW_GAP / 2).toPx() } - cell
        return StripGeometry(left, top, cell, chars, key.center)
    }

    /** The cell index whose background is the selected accent colour, from the pixels in [pixels]. */
    private fun highlightedCell(pixels: PixelMap, geometry: StripGeometry): Int {
        val highlighted = geometry.chars.indices.filter { index ->
            val (x, y) = geometry.samplePoint(index)
            pixels[x, y] == selectedColor
        }
        assertEquals(1, highlighted.size, "expected one highlighted accent cell, found $highlighted with geometry $geometry")
        return highlighted.single()
    }

    @Test
    fun inRtlTheKeyPreviewSitsOverTheHeldKey() {
        setKeyboard(LayoutDirection.Rtl)
        // A digit key is on the top row, so its preview is drawn in the blank area above the keyboard rows.
        val key = compose.onNodeWithContentDescription("1").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("1").performTouchInput { down(center) }
        settle()

        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val preview = nonWhiteBoundsAbove(pixels, key.top.toInt())

        assertTrue(abs(preview.width - 44f) <= 2f, "preview width is ${preview.width}, expected 44")
        assertTrue(abs(preview.height - 56f) <= 2f, "preview height is ${preview.height}, expected 56")
        assertTrue(abs(preview.center.x - key.center.x) <= 1.5f, "preview centre ${preview.center.x} is not over key centre ${key.center.x} in RTL")
        compose.onNodeWithContentDescription("1").performTouchInput { up() }
        settle()
    }

    @Test
    fun inRtlTheAlternatesStripSitsOverTheHeldKey() {
        setKeyboard(LayoutDirection.Rtl)
        val key = compose.onNodeWithContentDescription("e").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("e").performTouchInput { down(center) }
        advanceBy(ALTERNATES_LONG_PRESS_MS + 20)
        compose.waitForIdle()

        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val bandTop = key.top.toInt() - 50
        val bandBottom = key.top.toInt() + 10
        val strip = stripBounds(pixels, bandTop, bandBottom)
        val cells = ALTERNATES.getValue('e').length
        val expectedWidth = cells * 44f
        val expectedLeft = alternateStripLeft(key.center.x, expectedWidth, pixels.width.toFloat())

        assertTrue(abs(strip.width - expectedWidth) <= 2f, "strip width is ${strip.width}, expected $expectedWidth")
        assertTrue(abs(strip.height - 44f) <= 2f, "strip height is ${strip.height}, expected 44")
        assertEquals(expectedLeft, strip.left, 2f, "strip left ${strip.left} is not over the held key in RTL")
        assertTrue(abs(strip.center.x - key.center.x) <= 2f, "strip centre ${strip.center.x} is not over key centre ${key.center.x} in RTL")
        compose.onNodeWithContentDescription("e").performTouchInput { up() }
        settle()
    }

    @Test
    fun inRtlDraggingOverTheStripHighlightsAndTypesTheAccentUnderTheFinger() {
        val typed = StringBuilder()
        setKeyboard(LayoutDirection.Rtl) { typed.append(it) }
        val chars = ALTERNATES.getValue('e')
        val geometry = stripGeometry("e", chars)

        for (index in listOf(0, chars.length - 1)) {
            typed.clear()
            compose.onRoot().performTouchInput { down(geometry.keyCentre) }
            advanceBy(ALTERNATES_LONG_PRESS_MS + 20)
            compose.onRoot().performTouchInput { moveTo(geometry.cellCentre(index)) }
            settle()
            settle()

            val pixels = compose.onRoot().captureToImage().toPixelMap()
            assertEquals(index, highlightedCell(pixels, geometry), "dragging over cell $index does not highlight the accent under the finger in RTL")

            compose.onRoot().performTouchInput { up() }
            settle()
            settle()
            assertEquals(chars[index].toString(), typed.toString(), "dragging over cell $index types the wrong accent in RTL")
            compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun inRtlDpadRightHighlightsAndTypesTheAccentOneCellToTheRight() {
        val typed = StringBuilder()
        setKeyboard(LayoutDirection.Rtl) { typed.append(it) }
        val chars = ALTERNATES.getValue('e')
        val geometry = stripGeometry("e", chars)

        compose.onNodeWithContentDescription("e").requestFocus()
        compose.onRoot().performKeyInput { keyDown(Key.Enter) }
        advanceBy(ALTERNATES_LONG_PRESS_MS + 20)
        settle()
        compose.onRoot().performKeyInput {
            keyDown(Key.DirectionRight)
            keyUp(Key.DirectionRight)
        }
        settle()
        settle()

        val pixels = compose.onRoot().captureToImage().toPixelMap()
        assertEquals(1, highlightedCell(pixels, geometry), "D-pad Right did not highlight the cell to the right in RTL")

        compose.onRoot().performKeyInput { keyUp(Key.Enter) }
        settle()
        settle()
        assertEquals(chars[1].toString(), typed.toString(), "D-pad Right chose the wrong accent in RTL")
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
    }
}
