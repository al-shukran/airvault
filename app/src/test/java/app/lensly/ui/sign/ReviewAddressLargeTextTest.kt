package app.lensly.ui.sign

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/**
 * At large text (font scale 1.5 and over) the approved frames of the signing area give the address of a review the full width, with its
 * logo and the copy button on a line under it. At normal size the logo and the button stay beside it (#3520, SIGN-3 to SIGN-12).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewAddressLargeTextTest {
    @get:Rule
    val compose = createComposeRule()

    private val address = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"

    private fun show(fontScale: Float) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1.75f, fontScale)) {
                ClearReviewTheme {
                    ReviewAddress(address = address, notes = null, logo = { Box(Modifier.size(16.dp).testTag("logo")) })
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun atLargeTextTheLogoAndTheCopyButtonSitUnderTheAddress() {
        show(fontScale = 2f)
        val text = compose.onNodeWithTag("address-text").fetchSemanticsNode().boundsInRoot
        val logo = compose.onNodeWithTag("logo").fetchSemanticsNode().boundsInRoot
        val copy = compose.onNodeWithContentDescription("Copy Address").fetchSemanticsNode().boundsInRoot
        assertTrue(logo.top >= text.bottom, "the logo is under the address: logo ${logo.top}, address bottom ${text.bottom}")
        assertTrue(copy.top >= text.bottom, "the copy button is under the address: button ${copy.top}, address bottom ${text.bottom}")
        assertTrue(logo.left < copy.left, "the logo is on the left, the button on the right")
    }

    @Test
    fun atNormalTextTheLogoAndTheCopyButtonStayBesideTheAddress() {
        show(fontScale = 1f)
        val text = compose.onNodeWithTag("address-text").fetchSemanticsNode().boundsInRoot
        val logo = compose.onNodeWithTag("logo").fetchSemanticsNode().boundsInRoot
        val copy = compose.onNodeWithContentDescription("Copy Address").fetchSemanticsNode().boundsInRoot
        assertTrue(logo.right <= text.left, "the logo is before the address")
        assertTrue(copy.left >= text.right, "the copy button is after the address")
    }
}
