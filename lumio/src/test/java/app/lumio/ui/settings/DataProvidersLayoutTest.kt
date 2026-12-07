package app.lumio.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.screenshot.SCREEN_DENSITY
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.ui.screenshot.LUMIO_DARK_QUALIFIERS
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One measure of the frame: a label, its value in the spec, and how the screen gives it. */
private class FrameCheck(val label: String, val expected: Double, val actual: () -> Double)

/** The largest difference, in dp, between a measure on the screen and its value in the approved frame. */
private const val TOLERANCE_DP = 1.0

/** The height of one provider row in the frame, in dp. */
private const val ROW_PITCH_DP = 62.0

/**
 * The Data providers rows against the approved frame p2-44, drawn at the frame's 360 dp width and at the goldens' density. The checks read the row pitch,
 * the hairlines between the rows, the handle's edge and the gap under a heading. They do not read text heights: Robolectric lays out the bold styles taller
 * than the phone does, so the text's own top is compared only where its box top is fixed by its padding. The frame's Solana group is not built here (see
 * the PR), so the checks stop at the Bitcoin group.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
class DataProvidersLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var density: Density

    private fun show() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(SCREEN_DENSITY)) {
                density = LocalDensity.current
                LumenTheme {
                    ClearAirTheme {
                        Box(modifier = Modifier.requiredSize(width = 360.dp, height = 740.dp)) {
                            DataProvidersScreen(
                                data = listOf(
                                    provider("blockscout", ProviderStatus.Ready),
                                    provider("publicnode", ProviderStatus.Ready),
                                    provider("etherscan", ProviderStatus.NeedsKey, acceptsKey = true),
                                    provider("mempool", ProviderStatus.CircuitOpen(retryInMs = 20_000L)),
                                    provider("blockstream", ProviderStatus.Ready),
                                ),
                                rpc = emptyList(),
                                offline = null,
                                onBack = {},
                                onLock = {},
                                onOpen = {},
                                onReorder = { _, _ -> },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun provider(id: String, status: ProviderStatus, acceptsKey: Boolean = false) =
        ProviderRow(id = id, acceptsKey = acceptsKey, enabled = true, apiKey = null, status = status)

    /** The top edge of [node] in dp. */
    private fun topDp(node: SemanticsNodeInteraction): Double = with(density) { node.fetchSemanticsNode().boundsInRoot.top.toDp().value.toDouble() }

    /** The left edge of [node] in dp. */
    private fun leftDp(node: SemanticsNodeInteraction): Double = with(density) { node.fetchSemanticsNode().boundsInRoot.left.toDp().value.toDouble() }

    /** The right edge of [node] in dp. */
    private fun rightDp(node: SemanticsNodeInteraction): Double = with(density) { node.fetchSemanticsNode().boundsInRoot.right.toDp().value.toDouble() }

    /** The row with [id], read from the unmerged tree, so the row's own box is measured. */
    private fun row(id: String): SemanticsNodeInteraction = compose.onNodeWithTag("provider-$id", useUnmergedTree = true)

    /** The [index]th node with [tag] on the screen, from top to bottom. */
    private fun nth(tag: String, index: Int): SemanticsNodeInteraction = compose.onAllNodesWithTag(tag, useUnmergedTree = true)[index]

    @Test
    fun rowsAndGroupsSitWhereTheFrameDrawsThem() {
        show()
        val checks = listOf(
            FrameCheck("row pitch, Blockscout to PublicNode", ROW_PITCH_DP) { topDp(row("publicnode")) - topDp(row("blockscout")) },
            FrameCheck("row pitch, PublicNode to Etherscan", ROW_PITCH_DP) { topDp(row("etherscan")) - topDp(row("publicnode")) },
            FrameCheck("row pitch, mempool.space to Blockstream", ROW_PITCH_DP) { topDp(row("blockstream")) - topDp(row("mempool")) },
            FrameCheck("BITCOIN heading below the last EVM row", 18.0) {
                topDp(compose.onNodeWithText("BITCOIN", useUnmergedTree = true)) - (topDp(row("etherscan")) + ROW_PITCH_DP)
            },
            FrameCheck("hairline above PublicNode starts at the gutter", 20.0) { leftDp(nth("provider-hairline", 0)) },
            FrameCheck("hairline above Etherscan starts at the title", 68.0) { leftDp(nth("provider-hairline", 1)) },
            FrameCheck("hairline above PublicNode sits on its top edge", 0.0) { topDp(nth("provider-hairline", 0)) - topDp(row("publicnode")) },
            FrameCheck("drag handle ends at the gutter", 340.0) { rightDp(nth("provider-handle", 0)) },
        )
        val off = checks.mapNotNull { check ->
            val actual = check.actual()
            if (abs(actual - check.expected) > TOLERANCE_DP) "${check.label}: frame ${check.expected}, screen $actual" else null
        }
        assertTrue(off.isEmpty(), "positions off the frame:\n" + off.joinToString("\n"))
    }
}
