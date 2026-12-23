package app.lensly.ui.settings

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The row the scroll test opens: far enough down the list that the opened part reaches the bottom of the screen. */
private const val ROW_NEAR_BOTTOM = 7

/** A row near the top of the list: its reveal starts after 180 ms, so its first frame is not yet opaque without reduced motion. */
private const val REVEALED_ROW = 3

/** Opening a network row (#4157): with reduced motion on, the row opens at once, with no size animation. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class NetworksRowMotionTest {

    /** On a device the window's recomposer carries the system animator scale to every animation; the test rule must be given it. */
    private val durationScale = object : MotionDurationScale {
        override var scaleFactor = 1f
    }

    @get:Rule
    val compose = createComposeRule(durationScale)

    private val first = NetworkEntry(chainId = 1L, name = "Alpha Chain", nativeSymbol = "ETH", feeModel = FeeModel.L1, explorerName = null, testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null)
    private val manyNetworks = (1..14).map {
        NetworkEntry(chainId = it.toLong(), name = "Network $it", nativeSymbol = "ETH", feeModel = FeeModel.L1, explorerName = null, testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null)
    }
    private val second = NetworkEntry(chainId = 10L, name = "Beta Rollup", nativeSymbol = "ETH", feeModel = FeeModel.L2_ROLLUP, explorerName = null, testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null)

    @Test
    fun aRowOpensAtOnceWhenReducedMotionIsOn() {
        val (opened, settled) = gapBelowFirstRowAfterOpening(reduced = true)
        assertEquals(settled, opened, "the opened row grew over time while reduced motion is on")
    }

    @Test
    fun aRowOpensWithASizeAnimationWithoutReducedMotion() {
        val (opened, settled) = gapBelowFirstRowAfterOpening(reduced = false)
        assertNotEquals(settled, opened, "the opened row did not grow over time")
    }

    @Test
    fun aRowClosesAtOnceWhenReducedMotionIsOn() {
        val (closed, settled) = gapAfterClosing(reduced = true)
        assertEquals(settled, closed, "the closed row shrank over time while reduced motion is on")
    }

    @Test
    fun aRowClosesWithASizeAnimationWithoutReducedMotion() {
        val (closed, settled) = gapAfterClosing(reduced = false)
        assertNotEquals(settled, closed, "the closed row did not shrink over time")
    }

    /** The distance from the first row to the second on the first frame after the open row is closed, and once it has settled. */
    private fun gapAfterClosing(reduced: Boolean): Pair<Float, Float> {
        // The rule keeps animations at full length, so only the row's own guard can close it at once under reduced motion.
        durationScale.scaleFactor = 1f
        setSettingOnly(if (reduced) 0f else 1f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                NetworksScreen(networks = listOf(first, second), tokens = emptyList(), onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(first.name).performClick()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText(first.name).performClick()
        compose.waitForIdle()
        // A few frames let the list lay out the closed row, as they do for the opened one.
        compose.mainClock.advanceTimeBy(48)
        val closed = gap()
        compose.mainClock.advanceTimeBy(2_000)
        return closed to gap()
    }

    /**
     * The distance from the first row to the second, as the first row opens, and once it has settled. The list may scroll as the row
     * opens, which moves both rows alike, so the distance between them shows only the opening.
     */
    private fun gapBelowFirstRowAfterOpening(reduced: Boolean): Pair<Float, Float> {
        setAnimatorScale(if (reduced) 0f else 1f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                NetworksScreen(networks = listOf(first, second), tokens = emptyList(), onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(first.name).performClick()
        compose.waitForIdle()
        // A few frames let the list lay out the opened part.
        compose.mainClock.advanceTimeBy(48)
        val opened = gap()
        compose.mainClock.advanceTimeBy(2_000)
        return opened to gap()
    }

    /**
     * A row far down a long list opens, and the list may scroll the row into view. The row's top, as the row opens and once it has settled.
     */
    private fun cardTopAfterOpening(reduced: Boolean): Pair<Float, Float> {
        setAnimatorScale(if (reduced) 0f else 1f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                NetworksScreen(networks = manyNetworks, tokens = emptyList(), onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(manyNetworks[ROW_NEAR_BOTTOM].name).performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(48)
        val opened = cardTop()
        compose.mainClock.advanceTimeBy(2_000)
        return opened to cardTop()
    }

    private fun cardTop(): Float =
        compose.onNodeWithTag("network-card-" + manyNetworks[ROW_NEAR_BOTTOM].chainId).fetchSemanticsNode().positionInRoot.y

    private fun gap(): Float =
        compose.onNodeWithText(second.name).fetchSemanticsNode().positionInRoot.y -
            compose.onNodeWithText(first.name).fetchSemanticsNode().positionInRoot.y

    @Test
    fun aRowNearTheBottomDoesNotScrollWhenReducedMotionIsOn() {
        val (opened, settled) = cardTopAfterOpening(reduced = true)
        assertEquals(settled, opened, "the list scrolled the opened row over time while reduced motion is on")
    }

    @Test
    fun aRowNearTheBottomScrollsIntoViewWithoutReducedMotion() {
        val (opened, settled) = cardTopAfterOpening(reduced = false)
        assertNotEquals(settled, opened, "the list did not scroll the opened row into view")
    }

    @Test
    fun theRowsAreShownOnTheFirstFrameWhenReducedMotionIsOn() {
        val (firstFrame, settled) = firstFrameAndSettled(reduced = true)
        assertTrue(firstFrame.sameAs(settled), "the rows faded in over time while reduced motion is on")
    }

    @Test
    fun theRowsFadeInWithoutReducedMotion() {
        val (firstFrame, settled) = firstFrameAndSettled(reduced = false)
        assertFalse(firstFrame.sameAs(settled), "the rows did not fade in")
    }

    /** The pixels of a row that is revealed after a short delay, on its first frame and once every reveal has settled. */
    private fun firstFrameAndSettled(reduced: Boolean): Pair<Bitmap, Bitmap> {
        // The app's own setting decides the reveal. The animator scale stays 1, since 0 would make every tween instant in this rule.
        setAnimatorScale(1f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    NetworksScreen(networks = manyNetworks, tokens = emptyList(), onBack = {})
                }
            }
        }
        compose.waitForIdle()
        // The first frame is the one after the screen is composed, as the spec of this test says: one frame has passed.
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        val row = compose.onNodeWithText(manyNetworks[REVEALED_ROW].name)
        val firstFrame = row.captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        return firstFrame to row.captureToImage().asAndroidBitmap()
    }

    private fun setAnimatorScale(scale: Float) {
        durationScale.scaleFactor = scale
        setSettingOnly(scale)
    }

    private fun setSettingOnly(scale: Float) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
    }
}
