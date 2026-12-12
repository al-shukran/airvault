package app.lensly.ui.sign

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.SummaryPart
import app.lensly.ui.screenshot.SCREENSHOT_NIGHT_QUALIFIERS
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The look of the contract, approval, typed data and message reviews (#3515). They are all drawn by [ReviewScreen], which installs the
 * approved Lensly look itself, so the sign route needs no theme around it: a review under the Lumen theme draws the Lensly Clear page.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewScreenLookTest {
    @get:Rule
    val compose = createComposeRule()

    private val chain = ChainId("eip155:1")

    private fun review(summary: List<SummaryPart>, facts: List<ReviewRow> = emptyList()) = Review(
        title = "Batch",
        chain = chain,
        network = NetworkLabel("Ethereum", testnet = false, detail = null),
        summary = summary,
        facts = facts,
        sections = emptyList(),
        warnings = emptyList(),
        coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
    )

    private fun show(review: Review, content: @Composable (@Composable () -> Unit) -> Unit = { it() }) {
        compose.setContent {
            LumenTheme {
                content {
                    ReviewScreen(
                        review = review,
                        signer = SAMPLE_SIGNER,
                        addressNotes = emptyMap(),
                        addressChain = chain,
                        onApprove = {},
                        onReject = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun page(): Color = compose.onRoot().captureToImage().toPixelMap().let { it[1, it.height / 2] }

    private fun close(a: Color, b: Color) = abs(a.red - b.red) < TOLERANCE && abs(a.green - b.green) < TOLERANCE && abs(a.blue - b.blue) < TOLERANCE

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun theReviewDrawsTheClearPageAtNight() {
        show(review(listOf(SummaryPart.Text("Signs typed data of type Batch."))))
        val page = page()
        assertTrue(close(page, CLEAR_NIGHT), "the review draws its page in #${Integer.toHexString(page.toArgb())}, not the Lensly Clear night page (Lumen night is #0A0C10)")
    }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS)
    fun theReviewDrawsTheClearPageByDay() {
        show(review(listOf(SummaryPart.Text("Signs typed data of type Batch."))))
        val page = page()
        assertTrue(!close(page, CLEAR_NIGHT) && page.red > 0.9f, "the review draws its page in #${Integer.toHexString(page.toArgb())}, not a light Lensly Clear page")
    }

    /** The frames leave out the summary line and the gap under it when a review has no summary sentence and no facts. */
    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS)
    fun aReviewWithoutASummaryHasNoEmptyLineBeforeItsBanner() {
        var density = 1f
        show(review(emptyList())) { content ->
            density = LocalDensity.current.density
            content()
        }
        val addressBottom = compose.onNodeWithContentDescription("Copy Address", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
        val bannerTop = compose.onNodeWithText("No warnings", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        val gapDp = (bannerTop - addressBottom) / density
        // Within 1 dp of the frame, so a 12 dp or a 20 dp spacer in place of the frame's 16 dp fails too (#3618).
        assertTrue(abs(gapDp - 35f) <= 1f, "the banner line starts $gapDp dp under the address row; the frame leaves 35 dp (16 dp, then the line's own padding and centring), and an empty summary line made it 85 dp")
    }

    /** A review with facts and no summary sentence, such as a token approval, draws its facts with no empty sentence line above them (#3618). */
    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS)
    fun aReviewWithFactsAndNoSentenceHasNoEmptyLineBeforeItsFacts() {
        var density = 1f
        show(review(emptyList(), listOf(ReviewRow("Amount", DisplayValue.Text("1 USDC", mono = true), FieldPath("probe.amount"))))) { content ->
            density = LocalDensity.current.density
            content()
        }
        val addressBottom = compose.onNodeWithContentDescription("Copy Address", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
        val factTop = compose.onNodeWithText("Amount", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        val gapDp = (factTop - addressBottom) / density
        assertTrue(abs(gapDp - 34f) <= 1f, "the first fact starts $gapDp dp under the address row; 12 dp, then the row's own padding make 34 dp, and an empty sentence line above it adds about 50 dp")
    }

    private companion object {
        /** The page colour of the dark Lensly Clear theme (ClearAirInkPalette.background); Lumen night draws #0A0C10. */
        val CLEAR_NIGHT = Color(0xFF151317)
        const val TOLERANCE = 2f / 255f
    }
}
