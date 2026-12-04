package app.lensly.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.airvault.core.model.Review
import app.airvault.core.model.checkLabels
import app.lensly.ui.sign.HOLD_TO_SIGN_TAG
import app.lensly.ui.theme.LumenTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.Keys

/**
 * The Universal Router reviews with the caution rows for their unshown values, as the approved frames of the FV review rows show them:
 * the Permit2 execute and the V4 swap. Each is recorded at the top, at the banner and at the end of its list, by day and by night, and
 * normal and at stress (360 dp at font scale 1.3). The fixtures are the calldata of StepVectors.UR_MULTI_STEP and UR_V2_V4.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignRowsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val permit by lazy { realReviewOf(UR_PERMIT2_TO, UR_PERMIT2_CALLDATA, ROWS_SIGNER_ADDRESS) }
    private val v4 by lazy { realReviewOf(Keys.toChecksumAddress(UR_V2_TO), UR_V4_SWAP_CALLDATA, ROWS_SIGNER_ADDRESS) }

    @Test
    fun urPermit2TopDayNormal() = compose.snapshotRows("ur_permit2_top_day_normal", permit, Position.TOP, stress = false)

    @Test
    fun urPermit2BannerDayNormal() = compose.snapshotRows("ur_permit2_banner_day_normal", permit, Position.BANNER, stress = false)

    @Test
    fun urPermit2EndDayNormal() = compose.snapshotRows("ur_permit2_end_day_normal", permit, Position.END, stress = false)

    @Test
    @Config(qualifiers = STRESS_QUALIFIERS)
    fun urPermit2TopDayStress() = compose.snapshotRows("ur_permit2_top_day_stress", permit, Position.TOP, stress = true)

    @Test
    @Config(qualifiers = STRESS_QUALIFIERS)
    fun urPermit2BannerDayStress() = compose.snapshotRows("ur_permit2_banner_day_stress", permit, Position.BANNER, stress = true)

    @Test
    @Config(qualifiers = STRESS_QUALIFIERS)
    fun urPermit2EndDayStress() = compose.snapshotRows("ur_permit2_end_day_stress", permit, Position.END, stress = true)

    @Test
    fun v4SwapTopDayNormal() = compose.snapshotRows("v4_swap_top_day_normal", v4, Position.TOP, stress = false)

    @Test
    fun v4SwapBannerDayNormal() = compose.snapshotRows("v4_swap_banner_day_normal", v4, Position.BANNER, stress = false)

    @Test
    fun v4SwapEndDayNormal() = compose.snapshotRows("v4_swap_end_day_normal", v4, Position.END, stress = false)

    @Test
    @Config(qualifiers = STRESS_QUALIFIERS)
    fun v4SwapTopDayStress() = compose.snapshotRows("v4_swap_top_day_stress", v4, Position.TOP, stress = true)

    @Test
    @Config(qualifiers = STRESS_QUALIFIERS)
    fun v4SwapBannerDayStress() = compose.snapshotRows("v4_swap_banner_day_stress", v4, Position.BANNER, stress = true)

    @Test
    @Config(qualifiers = STRESS_QUALIFIERS)
    fun v4SwapEndDayStress() = compose.snapshotRows("v4_swap_end_day_stress", v4, Position.END, stress = true)

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun urPermit2TopNightNormal() = compose.snapshotRows("ur_permit2_top_night_normal", permit, Position.TOP, stress = false)

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun urPermit2BannerNightNormal() = compose.snapshotRows("ur_permit2_banner_night_normal", permit, Position.BANNER, stress = false)

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun urPermit2EndNightNormal() = compose.snapshotRows("ur_permit2_end_night_normal", permit, Position.END, stress = false)

    @Test
    @Config(qualifiers = STRESS_NIGHT_QUALIFIERS)
    fun urPermit2TopNightStress() = compose.snapshotRows("ur_permit2_top_night_stress", permit, Position.TOP, stress = true)

    @Test
    @Config(qualifiers = STRESS_NIGHT_QUALIFIERS)
    fun urPermit2BannerNightStress() = compose.snapshotRows("ur_permit2_banner_night_stress", permit, Position.BANNER, stress = true)

    @Test
    @Config(qualifiers = STRESS_NIGHT_QUALIFIERS)
    fun urPermit2EndNightStress() = compose.snapshotRows("ur_permit2_end_night_stress", permit, Position.END, stress = true)

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun v4SwapTopNightNormal() = compose.snapshotRows("v4_swap_top_night_normal", v4, Position.TOP, stress = false)

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun v4SwapBannerNightNormal() = compose.snapshotRows("v4_swap_banner_night_normal", v4, Position.BANNER, stress = false)

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun v4SwapEndNightNormal() = compose.snapshotRows("v4_swap_end_night_normal", v4, Position.END, stress = false)

    @Test
    @Config(qualifiers = STRESS_NIGHT_QUALIFIERS)
    fun v4SwapTopNightStress() = compose.snapshotRows("v4_swap_top_night_stress", v4, Position.TOP, stress = true)

    @Test
    @Config(qualifiers = STRESS_NIGHT_QUALIFIERS)
    fun v4SwapBannerNightStress() = compose.snapshotRows("v4_swap_banner_night_stress", v4, Position.BANNER, stress = true)

    @Test
    @Config(qualifiers = STRESS_NIGHT_QUALIFIERS)
    fun v4SwapEndNightStress() = compose.snapshotRows("v4_swap_end_night_stress", v4, Position.END, stress = true)
}

/**
 * Where a frame's list is scrolled: the top, the banner with its end [BANNER_GAP_DP] above the list's bottom edge, or the list's true end,
 * where every check is ticked and Hold to Sign is enabled.
 */
private enum class Position { TOP, BANNER, END }

private const val ROWS_TAG = "lensly-sign-rows-review"
private const val ROWS_DENSITY = 1.75f
private const val STRESS_DENSITY = 2.625f
private const val ROWS_FRAMES = 6
private const val STRESS_WIDTH_DP = 360f
private const val STRESS_HEIGHT_DP = 800f
private const val STRESS_FONT_SCALE = 1.3f
/** A window of 360 x 800 dp at 420 dpi (2.625 px per dp), so a stress frame fits its window: 945 x 2100 px. */
private const val STRESS_QUALIFIERS = "w360dp-h800dp-port-420dpi"
private const val STRESS_NIGHT_QUALIFIERS = "w360dp-h800dp-port-night-420dpi"
private const val BANNER_GAP_DP = 16f
private const val SCROLL_TO_END_PX = 100_000f
private const val SCROLL_TIMEOUT_MS = 5_000L
private const val TICK_HINT = "Tick the checkbox above to sign"

/** The Universal Router V1.2 and V2 deployments on Ethereum, as the approved reviews name them. */
private const val UR_PERMIT2_TO = "0x3fC91A3afd70395Cd496C647d5a6CC9D4B2b7FAD"
private const val UR_V2_TO = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"

/**
 * One review frame, as [ComposeContentTestRule.snapshotSettled] renders it, with its list scrolled to [position]. Normal is 720 px wide at
 * 1.75 px per dp, 914 dp tall. Stress is 360 dp by 800 dp at 2.625 px per dp, at font scale 1.3 (945 by 2100 px).
 */
private fun ComposeContentTestRule.snapshotRows(name: String, review: Review, position: Position, stress: Boolean) {
    mainClock.autoAdvance = false
    val density = if (stress) STRESS_DENSITY else ROWS_DENSITY
    val width = if (stress) STRESS_WIDTH_DP.dp else (720f / ROWS_DENSITY).dp
    val height = if (stress) STRESS_HEIGHT_DP.dp else (1600f / ROWS_DENSITY).dp
    val fontScale = if (stress) STRESS_FONT_SCALE else 1f
    setContent {
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            LumenTheme {
                Box(
                    modifier = Modifier
                        .testTag(ROWS_TAG)
                        .requiredSize(width = width, height = height)
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    // Hold to Sign is off until the listed-contract check is ticked, and the end frames show it on.
                    RowsReviewScreen(review = review, ticked = if (position == Position.END) review.checkLabels().toSet() else emptySet())
                }
            }
        }
    }
    settle()
    when (position) {
        Position.TOP -> Unit
        Position.BANNER -> scrollBannerEndAboveListBottom(review.warnings.last().message, density)
        Position.END -> scrollListToEnd()
    }
    waitForIdle()
    onNodeWithTag(ROWS_TAG).captureRoboImage(filePath = "$SCREENSHOT_DIR/$name.png")
}

/** Steps the frame clock so the content draws and lays out. */
private fun ComposeContentTestRule.settle() {
    repeat(ROWS_FRAMES) {
        waitForIdle()
        mainClock.advanceTimeByFrame()
    }
}

/** The review's scrolling list: the one node with a vertical scroll position. */
private fun ComposeContentTestRule.onList() =
    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst()

/**
 * Scrolls the list by [dy] pixels, down when positive, and waits until the scroll position reaches the target, clamped to the list's range.
 * The clock runs meanwhile, since the scroll animates over frames.
 */
private fun ComposeContentTestRule.scrollListBy(dy: Float) {
    fun scrollRange() = onList().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
    val target = (scrollRange().value() + dy).coerceIn(0f, scrollRange().maxValue())
    mainClock.autoAdvance = true
    onList().performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> assertTrue(scroll(0f, dy)) }
    waitUntil(timeoutMillis = SCROLL_TIMEOUT_MS) { abs(scrollRange().value() - target) < 1f }
    mainClock.autoAdvance = false
    settle()
}

/**
 * Scrolls the list to its true end: the scroll position reaches its maximum, so the last step and the end of the list show. With every check
 * ticked, Hold to Sign is then enabled, with no tick hint, as the approved end frames show it.
 */
private fun ComposeContentTestRule.scrollListToEnd() {
    scrollListBy(SCROLL_TO_END_PX)
    val range = onList().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
    assertEquals(range.maxValue(), range.value())
    onNodeWithTag(HOLD_TO_SIGN_TAG).assertIsEnabled()
    onAllNodesWithText(TICK_HINT).assertCountEquals(0)
}

/** Scrolls the list so the banner's last row [lastRow] ends [BANNER_GAP_DP] above the list's bottom edge, so every caution row shows. */
private fun ComposeContentTestRule.scrollBannerEndAboveListBottom(lastRow: String, density: Float) {
    // boundsInRoot is clipped to the visible list, so a row below the list reads as empty. Its position and size are not clipped.
    val row = onNodeWithText(lastRow).fetchSemanticsNode()
    val rowBottom = row.positionInRoot.y + row.size.height
    val list = onList().fetchSemanticsNode()
    val listBottom = list.positionInRoot.y + list.size.height - BANNER_GAP_DP * density
    scrollListBy(rowBottom - listBottom)
    onNodeWithText(lastRow).assertIsDisplayed()
}
