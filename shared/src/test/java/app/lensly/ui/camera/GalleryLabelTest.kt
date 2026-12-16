package app.lensly.ui.camera

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.CoverTheme
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Each gallery tile says its place in the gallery and its capture time, so a screen reader tells two photos apart. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryLabelTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun eachTileSaysItsPositionAndCaptureTime() {
        val store = keyedStore(folder.root)
        assertTrue(store.savePhoto(ByteArray(300) { (it * 7).toByte() }, nowMs = 1_000L))
        assertTrue(store.savePhoto(ByteArray(300) { (it * 7).toByte() }, nowMs = 2_000L))

        compose.setContent {
            CoverTheme {
                GalleryScreen(store = store, onBack = {})
            }
        }

        compose.onNodeWithContentDescription("Photo 1 of 2, taken", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Photo 2 of 2, taken", substring = true).assertIsDisplayed()
    }
}
