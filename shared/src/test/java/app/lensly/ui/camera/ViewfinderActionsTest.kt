package app.lensly.ui.camera

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.CoverTheme
import app.lensly.ui.theme.LenslyClearTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val PAD_TAG = "entry-gesture-pad"

/**
 * The screen-reader actions of the viewfinder (#4105, #4129): Zoom in, Zoom out and Camera options. The practice pad carries the same
 * actions as the camera, and the camera's unavailable state carries Camera options. The tests find each action by its label.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class ViewfinderActionsTest {

    @get:Rule
    val compose = createComposeRule()

    private var performed = 0
    private var cameraOptions = 0

    private fun SemanticsNodeInteraction.performAction(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
        action.action()
        compose.waitForIdle()
    }

    private fun showPad(gesture: EntryGesture) {
        performed = 0
        compose.setContent {
            CoverTheme {
                Box(Modifier.testTag(PAD_TAG).fillMaxSize()) {
                    EntryGesturePad(gesture = gesture, onPerformed = { performed++ })
                }
            }
        }
    }

    @Test
    fun cameraOptionsOnThePadCompletesThePracticeOnce() {
        showPad(EntryGesture.entries.first { it != EntryGesture.THUMBNAIL_HOLD_SWIPE })

        compose.onNodeWithContentDescription("Viewfinder").performAction("Camera options")
        compose.onNodeWithContentDescription("Viewfinder").performAction("Camera options")

        assertEquals(1, performed)
    }

    @Test
    fun zoomInAndZoomOutOnThePadChangeTheZoomLevelHeard() {
        showPad(EntryGesture.entries.first())
        val viewfinder = compose.onNodeWithContentDescription("Viewfinder")
        assertEquals("Zoom 1.0x. Range 1.0x to 5.0x", viewfinder.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        viewfinder.performAction("Zoom in")

        compose.onNodeWithText("1.5x").assertIsDisplayed()
        assertEquals("Zoom 1.5x. Range 1.0x to 5.0x", viewfinder.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        viewfinder.performAction("Zoom out")
        assertEquals("Zoom 1.0x. Range 1.0x to 5.0x", viewfinder.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun thePadShowsNoFlashAndItsGalleryIsDisabledUnlessTheGestureUsesIt() {
        showPad(EntryGesture.entries.first { it != EntryGesture.THUMBNAIL_HOLD_SWIPE })

        compose.onAllNodesWithContentDescription("Flash off").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Flash on").assertCountEquals(0)
        compose.onNodeWithContentDescription("Open gallery").assertIsNotEnabled()
    }

    @Test
    fun theGalleryOfThePadIsEnabledForTheThumbnailGesture() {
        showPad(EntryGesture.THUMBNAIL_HOLD_SWIPE)

        compose.onNodeWithContentDescription("Open gallery").assertIsEnabled()
    }

    @Test
    fun removingTheFlashFromThePadMovesNothingElse() {
        var pad by mutableStateOf(false)
        compose.setContent {
            LenslyClearTheme {
                if (pad) {
                    EntryGesturePad(gesture = EntryGesture.entries.first(), onPerformed = {})
                } else {
                    ViewfinderOverlay(
                        flashAvailable = true,
                        flashOn = false,
                        onToggleFlash = {},
                        showCaptureFailure = false,
                        onOpenGallery = {},
                        onShutter = {},
                        onFlip = {},
                        mode = CameraMode.PHOTO,
                        onModeChange = {},
                        onViewfinderBounds = {},
                        onControlPlaced = { _, _ -> },
                    )
                }
            }
        }
        fun bounds() = compose.onNodeWithText("Photo").fetchSemanticsNode().boundsInRoot
        val camera = bounds()

        pad = true
        compose.waitForIdle()

        assertEquals(camera, bounds())
    }

    @Test
    fun cameraOptionsOnTheUnavailableCameraRunsTheHiddenEntry() {
        compose.setContent {
            CoverTheme {
                CameraUnavailable(onRetry = {}, onCameraOptions = { cameraOptions++ })
            }
        }

        compose.onNodeWithContentDescription("Viewfinder").performAction("Camera options")

        assertEquals(1, cameraOptions)
    }
}
