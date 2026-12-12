package app.lumio.ui.send

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.app.ActivityOptionsCompat
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.scan.NOT_PART_TEXT
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.scan.START_SCAN_AGAIN
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The scan of Lensly's reply says when the camera read a code that is not part of the reply being read, with Start Scan Again under it (#3695).
 */
@RunWith(RobolectricTestRunner::class)
class SignatureScanNotPartScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theLineAndStartScanAgainShowWhileSetAndTheButtonStartsAgain() {
        var notPart by mutableStateOf(false)
        var startedAgain = 0
        compose.setContent { Screen(onStartAgain = if (notPart) ({ startedAgain++; notPart = false }) else null) }
        assertEquals(0, compose.onAllNodesWithText(NOT_PART_TEXT).fetchSemanticsNodes().size)

        notPart = true
        compose.waitForIdle()
        compose.onNodeWithText(NOT_PART_TEXT).assert(isPolite)
        compose.onNodeWithText(START_SCAN_AGAIN).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        assertEquals(1, startedAgain)
        assertEquals(0, compose.onAllNodesWithText(NOT_PART_TEXT).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(START_SCAN_AGAIN).fetchSemanticsNodes().size)
    }

    /** With the camera refused no scan runs, so the Camera Denied note shows neither the line nor the button. */
    @Test
    fun theCameraDeniedNoteShowsNoLine() {
        val camera = CameraAnswers()
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides camera) { Screen(onStartAgain = {}) }
        }
        compose.onNodeWithText(NOT_PART_TEXT).assertExists()
        compose.runOnUiThread { camera.answer(false) }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText(NOT_PART_TEXT).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(START_SCAN_AGAIN).fetchSemanticsNodes().size)
    }

    @androidx.compose.runtime.Composable
    private fun Screen(onStartAgain: (() -> Unit)?) = ClearAirTheme {
        SignatureScanScreen(
            reading = ReplyReading(2, 5),
            notice = null,
            onText = {},
            onBack = {},
            onCancel = {},
            backLabel = "",
            onLock = {},
            onStartAgain = onStartAgain,
        )
    }

    /** The camera prompt, answered by the test. */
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
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
