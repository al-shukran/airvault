package app.lensly.ui.navigation

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.ui.theme.CoverTheme
import app.lensly.ui.theme.LocalReducedMotion
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Reduced motion (the system "Remove animations" setting) reaches the camera cover: the cover's theme provides the flag, and the cover's
 * navigation cuts its page slide while the flag is on.
 */
@RunWith(RobolectricTestRunner::class)
class CoverMotionTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var nav: NavHostController

    @Test
    fun coverThemeProvidesReducedMotionFromTheSystemSetting() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        compose.setContent {
            CoverTheme { Text("reduced: ${LocalReducedMotion.current}") }
        }
        compose.onNodeWithText("reduced: true").assertExists()
    }

    @Test
    fun reducedMotionCutsTheCoverSlide() {
        assertEquals(0f, leftOfHiddenPage(reduced = true), "the hidden page slid in while reduced motion is on")
    }

    @Test
    fun withoutReducedMotionTheCoverSlides() {
        assertTrue(leftOfHiddenPage(reduced = false) > 0f, "the hidden page did not slide in")
    }

    /** The left edge of the hidden page a few frames into its navigation, while the page is still moving. */
    private fun leftOfHiddenPage(reduced: Boolean): Float {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            nav = rememberNavController()
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                CoverNavContainer(navController = nav, modifier = Modifier.fillMaxSize()) {
                    composable(LenslyRoute.CAMERA) { Box(Modifier.fillMaxSize()) }
                    composable(LenslyRoute.HIDDEN) {
                        Box(Modifier.fillMaxSize().testTag(PAGE_TAG)) { Text("hidden page") }
                    }
                }
            }
        }
        compose.runOnIdle { nav.navigate(LenslyRoute.HIDDEN) }
        compose.waitForIdle()
        repeat(FRAMES_INTO_NAVIGATION) { compose.mainClock.advanceTimeByFrame() }
        return compose.onNodeWithTag(PAGE_TAG).fetchSemanticsNode().boundsInRoot.left
    }

    private companion object {
        const val PAGE_TAG = "hidden-page"
        const val FRAMES_INTO_NAVIGATION = 3
    }
}
