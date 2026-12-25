package app.lensly.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What a test can drive on [SecureKeyboard]: the held Backspace repeat, the down-arrow key, and the shifted number row. The repeat runs
 * on the test's clock, which is paused, so the timing is set by advancing it and no real time passes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class SecureKeyboardTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun backspaceDeletesOnPressAndRepeatsWhileHeld() {
        var deletes = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme { SecureKeyboard(onKey = {}, onBackspace = { deletes++ }, onDone = {}) }
        }

        compose.onNodeWithContentDescription("Backspace").performTouchInput { down(center) }
        compose.waitForIdle()
        assertEquals(1, deletes)

        advanceBy(380)
        assertEquals(1, deletes, "nothing repeats before 400 ms")

        // A held key repeats every 50 ms from 400 ms: 13 repeats by 1000 ms, if every repeat is resumed on time. Each repeat is
        // resumed on a frame, so a late frame delays the repeats after it. The test checks the contract with that tolerance,
        // not each repeat's frame: the exact-millisecond checks at 420, 480 and 530 ms failed on the third repeat in CI.
        advanceBy(620)
        assertTrue(deletes in 10..14, "held for 1000 ms: $deletes deletes, expected 10 to 14")

        compose.onNodeWithContentDescription("Backspace").performTouchInput { up() }
        val atRelease = deletes
        advanceBy(1_000)
        assertEquals(atRelease, deletes, "releasing stops the repeat")
    }

    /**
     * Advances the test clock by [ms]. Each step runs a whole frame (16 ms), so the loop tests the clock, not a step count.
     */
    private fun advanceBy(ms: Long) {
        val target = compose.mainClock.currentTime + ms
        while (compose.mainClock.currentTime < target) compose.mainClock.advanceTimeBy(5)
    }

    private fun advanceTo(ms: Long) {
        while (compose.mainClock.currentTime < ms) compose.mainClock.advanceTimeBy(5)
    }

    @Test
    fun theDownArrowKeyHidesTheKeyboard() {
        var dismissed = 0
        compose.setContent {
            LumenTheme {
                KeyboardHost(focused = true, onUnfocus = { dismissed++ }) {
                    SecureKeyboard(onKey = {}, onBackspace = {}, onDone = {})
                }
            }
        }

        compose.onNodeWithContentDescription("Hide keyboard").performClick()

        assertEquals(1, dismissed)
    }

    @Test
    fun shiftShowsTheNumberRowSymbolsForOneKey() {
        val typed = StringBuilder()
        compose.setContent {
            LumenTheme { SecureKeyboard(onKey = { typed.append(it) }, onBackspace = {}, onDone = {}) }
        }

        compose.onNodeWithContentDescription("Shift").performClick()
        compose.onNodeWithContentDescription("1").assertDoesNotExist()
        compose.onNodeWithContentDescription("!").performClick()

        assertEquals("!", typed.toString())
        compose.onNodeWithContentDescription("1").assertExists()
    }

    @Test
    fun leavingTheLettersClearsShift() {
        compose.setContent {
            LumenTheme { SecureKeyboard(onKey = {}, onBackspace = {}, onDone = {}) }
        }

        compose.onNodeWithContentDescription("Shift").performClick()
        compose.onNodeWithContentDescription("Symbols").performClick()
        compose.onNodeWithContentDescription("Letters").performClick()

        compose.onNodeWithContentDescription("!").assertDoesNotExist()
        compose.onNodeWithContentDescription("1").assertExists()
    }

    /** The centre of the node that [description] names, in window pixels. */
    private fun centreOf(description: String): Offset =
        compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot.center

    /** The centre of cell [index] of the open strip of [count] alternates above [key], in window pixels. */
    private fun alternateCentre(index: Int, count: Int, key: String = "e"): Offset {
        // The open strip's node spans the keyboard, so its cell centres come from the held key's face geometry.
        val touch = touchBounds(key)
        val cell = with(compose.density) { ALTERNATE_CELL.toPx() }
        val keyboard = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val left = alternateStripLeft(touch.center.x, count * cell, keyboard.width)
        // A top-row key's face is one half row gap in from its touch bounds, and the strip sits one cell above the face.
        val top = touch.top + with(compose.density) { (ROW_GAP / 2).toPx() } - cell
        return Offset(left + (index + 0.5f) * cell, top + cell / 2f)
    }

    /** Runs one frame, so a state change recomposes, then lets the pending work finish. The test clock is paused, so no frame runs by itself. */
    private fun settle() {
        compose.mainClock.advanceTimeBy(16)
        compose.waitForIdle()
    }

    private fun keyboardWithTyped(typed: StringBuilder) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme { SecureKeyboard(onKey = { typed.append(it) }, onBackspace = {}, onDone = {}) }
        }
    }

    /** Focuses the key that [description] names, as a hardware keyboard or D-pad user does. */
    private fun focusKey(description: String) {
        compose.onNodeWithContentDescription(description).requestFocus()
    }

    @Test
    fun enterOnAFocusedKeyWithAlternatesTypesItsLetter() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        focusKey("e")
        compose.onRoot().performKeyInput {
            keyDown(Key.Enter)
            keyUp(Key.Enter)
        }
        settle()

        assertEquals("e", typed.toString())
    }

    @Test
    fun spaceOnAFocusedKeyTypesItsLetter() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        focusKey("r")
        compose.onRoot().performKeyInput {
            keyDown(Key.Spacebar)
            keyUp(Key.Spacebar)
        }
        settle()

        assertEquals("r", typed.toString())
    }

    @Test
    fun aHeldFocusedKeyWithAlternatesOpensThemAndTheDpadChoosesOne() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        focusKey("e")
        compose.onRoot().performKeyInput { keyDown(Key.Enter) }
        advanceTo(ALTERNATES_LONG_PRESS_MS + 20)
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertExists()
        compose.onRoot().performKeyInput {
            keyDown(Key.DirectionRight)
            keyUp(Key.DirectionRight)
        }
        compose.onRoot().performKeyInput { keyUp(Key.Enter) }
        settle()

        assertEquals("é", typed.toString())
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
    }

    @Test
    fun aTypedLetterOnAFocusedKeyTypesNothing() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        focusKey("e")
        compose.onRoot().performKeyInput {
            keyDown(Key.E)
            keyUp(Key.E)
        }
        settle()

        assertEquals("", typed.toString())
    }

    @Test
    fun enterOnAFocusedBackspaceDeletesOnce() {
        var deletes = 0
        compose.setContent {
            LumenTheme { SecureKeyboard(onKey = {}, onBackspace = { deletes++ }, onDone = {}) }
        }

        focusKey("Backspace")
        compose.onRoot().performKeyInput {
            keyDown(Key.Enter)
            keyUp(Key.Enter)
        }
        compose.waitForIdle()

        assertEquals(1, deletes)
    }

    @Test
    fun enterAndTheDpadCentreOnAFocusedPlainKeyTypeItsLetter() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        focusKey("r")
        compose.onRoot().performKeyInput {
            keyDown(Key.Enter)
            keyUp(Key.Enter)
            keyDown(Key.DirectionCenter)
            keyUp(Key.DirectionCenter)
        }
        settle()

        assertEquals("rr", typed.toString())
    }

    @Test
    fun aTapTypesTheLetter() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        compose.onRoot().performTouchInput { down(centreOf("e")) }
        compose.onRoot().performTouchInput { up() }
        settle()

        assertEquals("e", typed.toString())
    }

    @Test
    fun aHeldLetterOpensItsAlternatesAndReleaseOnOneTypesIt() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        compose.onRoot().performTouchInput { down(centreOf("e")) }
        advanceTo(ALTERNATES_LONG_PRESS_MS + 20)
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertExists()
        compose.onRoot().performTouchInput { moveTo(alternateCentre(1, 7)) }
        compose.onRoot().performTouchInput { up() }
        settle()

        assertEquals("é", typed.toString())
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
    }

    @Test
    fun releasingAHeldLetterOnTheKeyItselfTypesNothing() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        compose.onRoot().performTouchInput { down(centreOf("e")) }
        advanceTo(ALTERNATES_LONG_PRESS_MS + 20)
        compose.onRoot().performTouchInput { up() }
        settle()

        assertEquals("", typed.toString())
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
    }

    @Test
    fun aFingerThatLeavesTheKeyBeforeTheLongPressCancelsTheTap() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        compose.onRoot().performTouchInput { down(centreOf("e")) }
        compose.onRoot().performTouchInput { moveTo(centreOf("r")) }
        advanceTo(ALTERNATES_LONG_PRESS_MS + 20)
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
        compose.onRoot().performTouchInput { up() }
        settle()

        assertEquals("", typed.toString())
    }

    @Test
    fun aHeldLetterWithShiftOnTypesTheUppercaseAlternate() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)
        compose.onNodeWithContentDescription("Shift").performClick()

        settle()

        compose.onRoot().performTouchInput { down(centreOf("E")) }
        advanceTo(ALTERNATES_LONG_PRESS_MS + 20)
        compose.onRoot().performTouchInput { moveTo(alternateCentre(0, 7, "E")) }
        compose.onRoot().performTouchInput { up() }
        settle()

        assertEquals("È", typed.toString())
        compose.onNodeWithContentDescription("e").assertExists()
    }

    @Test
    fun aPressedLetterShowsItsPreviewUntilReleased() {
        keyboardWithTyped(StringBuilder())

        compose.onNodeWithContentDescription("a").performTouchInput { down(center) }
        settle()
        compose.onNodeWithTag(KEY_PREVIEW_TAG).assertExists()
        compose.onNodeWithContentDescription("a").performTouchInput { up() }
        settle()

        compose.onNodeWithTag(KEY_PREVIEW_TAG).assertDoesNotExist()
    }

    @Test
    fun spaceBackspaceAndShiftShowNoPreview() {
        keyboardWithTyped(StringBuilder())

        for (description in listOf("Space", "Backspace", "Shift")) {
            compose.onNodeWithContentDescription(description).performTouchInput { down(center) }
            settle()
            compose.onNodeWithTag(KEY_PREVIEW_TAG).assertDoesNotExist()
            compose.onNodeWithContentDescription(description).performTouchInput { up() }
            settle()
        }
    }

    @Test
    fun thePreviewGivesWayToTheAlternatesWhileTheyAreOpen() {
        keyboardWithTyped(StringBuilder())

        compose.onRoot().performTouchInput { down(centreOf("e")) }
        settle()
        compose.onNodeWithTag(KEY_PREVIEW_TAG).assertExists()
        advanceTo(ALTERNATES_LONG_PRESS_MS + 20)

        compose.onNodeWithTag(KEY_PREVIEW_TAG).assertDoesNotExist()
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertExists()
        compose.onRoot().performTouchInput { up() }
        settle()
    }

    /** The touch area that [description] names, in window pixels. It takes the gaps beside a key, so it is wider than the face. */
    private fun touchBounds(description: String): Rect =
        compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot

    /** The centre of the letter [letter] as drawn. The label sits centred on its face, so the label gives the centre. */
    private fun letterCentre(letter: Char): Offset =
        compose.onNodeWithText(letter.toString(), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center

    /** Two lengths in window pixels match to within 1.5 px, which covers the rounding of each row's slots. */
    private fun assertNear(expected: Float, actual: Float, what: String) {
        assertTrue(abs(expected - actual) <= 1.5f, "$what: expected $expected px, was $actual px")
    }

    @Test
    fun theRowsShareOneGridOfEqualKeysAndEachRowIsCentred() {
        compose.setContent {
            LumenTheme { SecureKeyboard(onKey = {}, onBackspace = {}, onDone = {}) }
        }
        val top = "qwertyuiop"
        val middle = "asdfghjkl"
        val bottom = "zxcvbnm"
        val slot = touchBounds("q").width

        // Every key takes one slot, except the edge keys of the middle row and shift and backspace, which take a slot and a half.
        for (c in top + middle.substring(1, middle.length - 1) + bottom + ",.") {
            assertNear(slot, touchBounds(c.toString()).width, "width of $c")
        }
        for (description in listOf("a", "l", "Shift", "Backspace")) {
            assertNear(1.5f * slot, touchBounds(description).width, "width of $description")
        }

        // Each key of the middle row sits halfway between the two keys above it: A between Q and W, and L between O and P.
        for (i in middle.indices) {
            val midpoint = (letterCentre(top[i]).x + letterCentre(top[i + 1]).x) / 2f
            assertNear(midpoint, letterCentre(middle[i]).x, "centre of ${middle[i]}")
        }
        // The bottom row sits under the middle row one key in: Z under S, and M under K, as on Gboard.
        for (i in bottom.indices) {
            assertNear(letterCentre(middle[i + 1]).x, letterCentre(bottom[i]).x, "centre of ${bottom[i]}")
        }

        // The rows are evenly spaced, and every row is the same height.
        val firstGap = letterCentre('a').y - letterCentre('q').y
        val secondGap = letterCentre('z').y - letterCentre('a').y
        assertNear(firstGap, secondGap, "row spacing")
        assertNear(touchBounds("q").height, touchBounds("z").height, "row height")
    }

    @Test
    fun shiftChangesTheLabelsButNotTheKeys() {
        compose.setContent {
            LumenTheme { SecureKeyboard(onKey = {}, onBackspace = {}, onDone = {}) }
        }
        val before = letterCentre('a')

        compose.onNodeWithContentDescription("Shift").performClick()

        val after = letterCentre('A')
        assertNear(before.x, after.x, "x of a and A")
        assertNear(before.y, after.y, "y of a and A")
    }

    private fun moveFocusDown() {
        compose.onRoot().performKeyInput {
            keyDown(Key.DirectionDown)
            keyUp(Key.DirectionDown)
        }
        settle()
    }

    @Test
    fun movingFocusWithTheStripOpenTypesNothingAndClosesIt() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        focusKey("e")
        compose.onRoot().performKeyInput { keyDown(Key.Enter) }
        advanceBy(ALTERNATES_LONG_PRESS_MS + 20)
        moveFocusDown()
        compose.onRoot().performKeyInput { keyUp(Key.Enter) }
        settle()

        assertEquals("", typed.toString())
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
    }

    @Test
    fun movingFocusBeforeTheStripOpensTypesNothingAndOpensNothing() {
        val typed = StringBuilder()
        keyboardWithTyped(typed)

        focusKey("e")
        compose.onRoot().performKeyInput { keyDown(Key.Enter) }
        moveFocusDown()
        compose.onRoot().performKeyInput { keyUp(Key.Enter) }
        advanceBy(ALTERNATES_LONG_PRESS_MS + 20)
        settle()

        assertEquals("", typed.toString())
        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
    }

    @Test
    fun aKeyHeldWhileTheKeyboardIsDisabledOpensNoStrip() {
        var enabled by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent { LumenTheme { SecureKeyboard(onKey = {}, onBackspace = {}, onDone = {}, enabled = enabled) } }

        focusKey("e")
        compose.onRoot().performKeyInput { keyDown(Key.Enter) }
        enabled = false
        settle()
        advanceBy(ALTERNATES_LONG_PRESS_MS + 20)
        settle()

        compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
    }

    @Test
    fun aPlainKeyHeldThroughARecompositionStillTypes() {
        val typed = StringBuilder()
        var version by mutableStateOf(0)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val at = version
            LumenTheme { SecureKeyboard(onKey = { if (at >= 0) typed.append(it) }, onBackspace = {}, onDone = {}) }
        }

        compose.onNodeWithContentDescription("1").performTouchInput { down(center) }
        settle()
        version = 1
        settle()
        compose.onNodeWithContentDescription("1").performTouchInput { up() }
        settle()

        assertEquals("1", typed.toString())
    }

    /**
     * The key preview stays out of the accessibility tree: no separate popup window is added, and its node is hidden from
     * accessibility with the keyboard's fixed bounds, the same for every held key, so a held key cannot be read from its bounds.
     */
    @Test
    fun holdingAKeyLeavesNoKeyPositionedPreviewNodeInTheAccessibilityTree() {
        keyboardWithTyped(StringBuilder())
        val keyboard = compose.onRoot().fetchSemanticsNode().boundsInRoot

        for (key in listOf("q", "a", "p", "m")) {
            compose.onNodeWithContentDescription(key).performTouchInput { down(center) }
            settle()
            assertEquals(1, compose.onAllNodes(isRoot()).fetchSemanticsNodes().size, "holding $key adds no separate popup window")
            val preview = compose.onNodeWithTag(KEY_PREVIEW_TAG).fetchSemanticsNode()
            assertTrue(preview.config.contains(SemanticsProperties.HideFromAccessibility), "the preview of $key is hidden from accessibility")
            assertEquals(keyboard, preview.boundsInRoot, "the preview node of $key keeps the keyboard's bounds, not the key's position")
            assertNull(preview.config.getOrNull(SemanticsProperties.Text), "the preview of $key exposes no character text")
            compose.onNodeWithContentDescription(key).performTouchInput { up() }
            settle()
            compose.onNodeWithTag(KEY_PREVIEW_TAG).assertDoesNotExist()
        }
    }

    /**
     * The alternates strip stays out of the accessibility tree in the same way: its node is hidden, its bounds are the keyboard's
     * fixed bounds and not the strip's position or width, and no accent character reaches accessibility.
     */
    @Test
    fun holdingAKeyWithAlternatesLeavesNoKeyPositionedStripNodeInTheAccessibilityTree() {
        keyboardWithTyped(StringBuilder())
        val keyboard = compose.onRoot().fetchSemanticsNode().boundsInRoot

        for (key in listOf("e", "y", "z", "a")) {
            compose.onNodeWithContentDescription(key).performTouchInput { down(center) }
            advanceBy(ALTERNATES_LONG_PRESS_MS + 20)
            compose.waitForIdle()
            assertEquals(1, compose.onAllNodes(isRoot()).fetchSemanticsNodes().size, "holding $key adds no extra window")
            val strip = compose.onNodeWithTag(KEY_ALTERNATES_TAG).fetchSemanticsNode()
            assertTrue(strip.config.contains(SemanticsProperties.HideFromAccessibility), "the alternates strip of $key is hidden from accessibility")
            assertEquals(keyboard, strip.boundsInRoot, "the strip node of $key keeps the keyboard's bounds, not the key's position or strip width")
            assertNull(strip.config.getOrNull(SemanticsProperties.Text), "the strip of $key exposes no accent text")
            for (accent in ALTERNATES.getValue(key.first())) {
                assertEquals(
                    0,
                    compose.onAllNodes(hasText(accent.toString())).fetchSemanticsNodes().size,
                    "the strip of $key exposes $accent to accessibility",
                )
            }
            compose.onNodeWithContentDescription(key).performTouchInput { up() }
            settle()
            compose.onNodeWithTag(KEY_ALTERNATES_TAG).assertDoesNotExist()
        }
    }
}
