package app.lensly.ui.home

import android.provider.Settings
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Home notice (#4157): with reduced motion on it appears in place at once, with no slide.  */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class HomeNoticeMotionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theNoticeDoesNotSlideInWhenReducedMotionIsOn() {
        val (shown, settled) = noticeTopsAfterShowing(reduced = true)
        assertEquals(settled, shown, "the notice slid in while reduced motion is on")
    }

    @Test
    fun theNoticeSlidesInWithoutReducedMotion() {
        val (shown, settled) = noticeTopsAfterShowing(reduced = false)
        assertNotEquals(settled, shown, "the notice did not slide in")
    }

    /** The top of the notice as it first shows, and once it has settled. */
    private fun noticeTopsAfterShowing(reduced: Boolean): Pair<Float, Float> {
        setAnimatorScale(if (reduced) 0f else 1f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                WalletHomeScreen(
                    wallets = null,
                    recent = null,
                    readiness = null,
                    nowMs = 0L,
                    onOpen = {},
                    onEdit = {},
                    onPair = {},
                    onCreate = {},
                    onRestore = {},
                    onScan = {},
                    onActivity = {},
                    onWallets = {},
                    onSettings = {},
                    onLock = {},
                    onStartPairing = {},
                    onNetworks = {},
                    onTokens = {},
                    onCatalog = {},
                    onLockout = {},
                    onBackup = {},
                    notice = NOTICE,
                )
            }
        }
        compose.waitForIdle()
        // The notice is composed on the first frame after Home, as the logos are.
        compose.mainClock.advanceTimeByFrame()
        val shown = noticeTop()
        compose.mainClock.advanceTimeBy(1_000)
        return shown to noticeTop()
    }

    private fun noticeTop(): Float =
        compose.onNodeWithText(NOTICE, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    private companion object {
        const val NOTICE = "Wallet Paired"
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
    }
}
