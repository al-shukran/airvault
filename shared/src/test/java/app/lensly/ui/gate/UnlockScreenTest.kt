package app.lensly.ui.gate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.waitUntilKeyboardHidden
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.CoverTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The unlock keyboard. It is up when the screen opens, a tap outside the password field hides it, and a tap on the field brings it
 * back. Typing reaches the screen both before and after it hides.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class UnlockScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val typed = StringBuilder()

    @Test
    fun theWarningOfTheLastTrySaysWhatACancelDoes() {
        assertEquals("2 tries left before this vault is erased", eraseWarning(2))
        assertEquals("1 try left before this vault is erased. Cancelling the screen lock erases it too.", eraseWarning(1))
    }

    @Test
    fun aRefusedTryIsAnnouncedPoliteAndDrawsNothing() {
        setUnlock(refused = true)

        compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText(REFUSED_ANNOUNCEMENT).assertDoesNotExist()
    }

    @Test
    fun theRefusalIsInTheAccessibilityTreeAScreenReaderReads() {
        lateinit var view: android.view.View
        compose.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            CoverTheme { UnlockScreen(length = 0, busy = false, refused = true, onKey = {}, onBackspace = {}, onSubmit = {}) }
        }
        val id = compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).fetchSemanticsNode().id

        val info = compose.runOnIdle { view.accessibilityNodeProvider.createAccessibilityNodeInfo(id) }

        assertEquals(REFUSED_ANNOUNCEMENT, info?.contentDescription?.toString())
    }

    @Test
    fun noRefusalIsAnnouncedBeforeAnyTryIsRefused() {
        setUnlock()

        compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).assertDoesNotExist()
    }

    @Test
    fun theKeyboardIsUpWhenTheScreenOpens() {
        setUnlock()

        compose.onNodeWithContentDescription("Done").assertExists()
    }

    @Test
    fun aTapOutsideHidesTheKeyboardAndATapOnTheFieldBringsItBack() {
        setUnlock()

        compose.onNodeWithText("APPLICATION PASSWORD").performClick()
        compose.waitUntilKeyboardHidden()

        compose.onNodeWithContentDescription("Password empty").performClick()
        compose.onNodeWithContentDescription("Done").assertExists()
    }

    @Test
    fun typingStillReachesTheScreenBeforeAndAfterTheKeyboardHides() {
        setUnlock()
        compose.onNodeWithContentDescription("a").performClick()

        compose.onNodeWithText("APPLICATION PASSWORD").performClick()
        compose.waitUntilKeyboardHidden()

        compose.onNodeWithContentDescription("1 characters entered").performClick()
        compose.onNodeWithContentDescription("b").performClick()

        assertEquals("ab", typed.toString())
        compose.onNodeWithContentDescription("2 characters entered").assertExists()
    }

    @Test
    fun aTapInTheGapBesideAKeyTypesThatKeyAndKeepsTheKeyboardUp() {
        setUnlock()
        val a = compose.onNodeWithContentDescription("a").fetchSemanticsNode().boundsInRoot

        // No dead zones: the inset left of the A row belongs to A, as on Gboard.
        compose.onRoot().performTouchInput { click(Offset(a.left + 1.dp.toPx(), a.center.y)) }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Done").assertExists()
        assertEquals("a", typed.toString())
    }

    @Test
    fun aTapAboveTheKeyboardHidesIt() {
        setUnlock()

        compose.onRoot().performTouchInput { click(Offset(width / 2f, 8.dp.toPx())) }
        compose.waitUntilKeyboardHidden()
    }

    @Test
    fun aKeyTapStillTypesItsCharacter() {
        setUnlock()

        compose.onNodeWithContentDescription("s").performClick()

        assertEquals("s", typed.toString())
        compose.onNodeWithContentDescription("Done").assertExists()
    }

    /** Hosts the unlock screen with the typed length in state, so the password field counts what the keys add. */
    private fun setUnlock(refused: Boolean = false) {
        compose.setContent {
            var length by remember { mutableIntStateOf(0) }
            CoverTheme {
                UnlockScreen(
                    length = length,
                    busy = false,
                    onKey = { key ->
                        typed.append(key)
                        length = typed.length
                    },
                    onBackspace = {},
                    onSubmit = {},
                    refused = refused,
                )
            }
        }
    }
}