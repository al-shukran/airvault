package app.lensly.ui.camera

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.CoverTheme
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.TimeZone
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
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

    private val zoneBefore: TimeZone = TimeZone.getDefault()

    /** The capture times are read in a fixed zone, so the labels hold the same clock on every machine. */
    @Before
    fun fixTheZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
    }

    @After
    fun restoreTheZone() {
        TimeZone.setDefault(zoneBefore)
    }

    @Test
    fun eachTileSaysItsPositionAndCaptureTime() {
        val store = keyedStore(folder.root)
        assertTrue(store.savePhoto(photoBytes(), nowMs = 1_000L))
        assertTrue(store.savePhoto(photoBytes(), nowMs = 2_000L))

        compose.setContent {
            CoverTheme {
                GalleryScreen(store = store, onBack = {})
            }
        }

        compose.onNodeWithContentDescription("Photo 1 of 2, taken", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Photo 2 of 2, taken", substring = true).assertIsDisplayed()
    }

    /** 03:05 UTC is 08:35 in Asia/Kolkata (UTC+05:30) and 09:05 UTC is 14:35: hours keep their two digits, minutes their two. */
    @Test
    fun theCaptureTimeIsHoursAndMinutesInTheZoneOfTheDevice() {
        val store = keyedStore(folder.root)
        assertTrue(store.savePhoto(photoBytes(), nowMs = utc("2026-12-17T03:05:00Z")))
        assertTrue(store.savePhoto(photoBytes(), nowMs = utc("2026-12-17T09:05:00Z")))

        compose.setContent {
            CoverTheme {
                GalleryScreen(store = store, onBack = {})
            }
        }

        compose.onNodeWithContentDescription("Photo 1 of 2, taken 14:35").assertIsDisplayed()
        compose.onNodeWithContentDescription("Photo 2 of 2, taken 08:35").assertIsDisplayed()
    }

    /** While the viewer shows a tile, the grid is hidden from accessibility; the viewer carries the tile's label, and the grid returns on close. */
    @Test
    fun openingATileHidesTheGridAndTheViewerCarriesItsLabel() {
        val label = "Photo 1 of 1, taken 08:35"
        val store = keyedStore(folder.root)
        assertTrue(store.savePhoto(photoBytes(), nowMs = utc("2026-12-17T03:05:00Z")))

        compose.setContent {
            CoverTheme {
                GalleryScreen(store = store, onBack = {})
            }
        }
        compose.onAllNodes(hasContentDescription(label) and !hasAnyAncestor(HIDDEN), useUnmergedTree = true).assertCountEquals(1)

        compose.onNodeWithContentDescription(label).performClick()

        compose.onAllNodes(hasContentDescription(label) and hasAnyAncestor(HIDDEN), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasContentDescription(label) and !hasAnyAncestor(HIDDEN), useUnmergedTree = true).assertCountEquals(1)

        compose.onNodeWithContentDescription("Close").performClick()

        compose.onAllNodes(hasContentDescription(label) and !hasAnyAncestor(HIDDEN), useUnmergedTree = true).assertCountEquals(1)
    }

    /** A real JPEG, so the viewer decodes it and draws its labelled image. */
    private fun photoBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out))
            out.toByteArray()
        }
    }

    private fun utc(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private companion object {
        /** The key that hideFromAccessibility() sets on the grid. */
        val HIDDEN: SemanticsMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)
    }
}
