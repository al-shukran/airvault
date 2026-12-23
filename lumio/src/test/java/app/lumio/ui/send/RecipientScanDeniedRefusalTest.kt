package app.lumio.ui.send

import android.Manifest
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.ui.scan.CAMERA_DENIED_TEXT
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The Camera Denied note on Scan Address takes the camera's place and shows no status, so a recipient-scan refusal on screen when the camera is denied
 * is cleared to the scan hint, not held out of sight: once the camera is allowed again, the caption is the hint and the refusal is gone (issue #3084).
 * The test holds the status as the send routes do, and its [RecipientScanScreen] callback puts the hint back as they do.
 */
@RunWith(RobolectricTestRunner::class)
class RecipientScanDeniedRefusalTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aRefusalHiddenByTheCameraDeniedNoteIsCleared() {
        val camera = CameraAnswers()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides camera) {
                LumenTheme {
                    ClearAirTheme {
                        var status by remember { mutableStateOf(REFUSAL) }
                        RecipientScanScreen(status = status, onText = {}, onCancel = {}, onStatusHidden = { status = RECIPIENT_SCAN_HINT })
                    }
                }
            }
        }
        waitFor(REFUSAL)

        compose.runOnUiThread { camera.answer(false) }
        waitFor(CAMERA_DENIED_TEXT)
        assertEquals(0, compose.onAllNodesWithText(REFUSAL).fetchSemanticsNodes().size)

        // The owner allows the camera in Settings and comes back: the scan reads the permission again on resume.
        shadowOf(compose.activity.application).grantPermissions(Manifest.permission.CAMERA)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        // Taken back before the next frame, so the scanner asks again instead of opening a camera that Robolectric does not have.
        shadowOf(compose.activity.application).denyPermissions(Manifest.permission.CAMERA)
        compose.waitUntil(timeoutMillis = WAIT_MS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithText(CAMERA_DENIED_TEXT).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, compose.onAllNodesWithText(REFUSAL).fetchSemanticsNodes().size, "the refusal hidden by the Camera Denied note came back")
        compose.onNodeWithText(RECIPIENT_SCAN_HINT).assertExists()
    }

    private fun waitFor(text: String) = compose.waitUntil(timeoutMillis = WAIT_MS) {
        compose.mainClock.advanceTimeByFrame()
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    /** The camera prompt, answered by the test: [answer] gives the prompt the owner's yes or no. */
    private class CameraAnswers : ActivityResultRegistryOwner {
        private val asked = mutableListOf<Int>()
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked += requestCode
            }
        }

        fun answer(allowed: Boolean) {
            assertTrue(activityResultRegistry.dispatchResult(asked.single(), allowed), "the camera was not asked for")
        }
    }

    private companion object {
        /** A refusal as a send route words it, for an address on another network. */
        const val REFUSAL = "That code is not an address on this network. Point the camera at an address."
        const val WAIT_MS = 20_000L
    }
}
