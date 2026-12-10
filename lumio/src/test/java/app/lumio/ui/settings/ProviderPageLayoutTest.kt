package app.lumio.ui.settings

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.provider.ProviderInfos
import app.lumio.data.provider.Trait
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.CHAIN_DOTS_TAG
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How far an element may sit from where the frame draws it, in dp. */
private const val TOLERANCE_DP = 1f

/** The Provider page's layout against the approved frame p2-39, at its 360 dp width and density 1, so a pixel is a dp. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-port-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProviderPageLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private val switched = mutableListOf<Boolean>()

    private fun showFrame(enabled: Boolean = true) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    ProviderPage(
                        name = "Blockscout",
                        status = ProviderStatus.Ready,
                        enabled = enabled,
                        onEnabled = { switched += it },
                        info = ProviderInfos.of("blockscout"),
                        tags = providerTags("blockscout", setOf(Trait.KEYLESS, Trait.KEY_OPTIONAL)),
                        networks = List(14) { "Network $it" },
                        networkIcons = List(4) { AssetIconSpec.Chain(null) },
                        keyed = true,
                        keyRequired = false,
                        savedTail = null,
                        offline = null,
                        onSaveKey = {},
                        onBack = {},
                        onLock = {},
                    )
                }
            }
        }
    }

    private fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().boundsInRoot

    private fun assertAt(what: String, node: SemanticsNodeInteraction, x: Float, y: Float) = assertAt(what, node.bounds(), x, y)

    private fun assertAt(what: String, b: Rect, x: Float, y: Float) {
        val off = maxOf(kotlin.math.abs(b.left - x), kotlin.math.abs(b.top - y))
        assert(off <= TOLERANCE_DP) { "$what sits at (${b.left}, ${b.top}), the frame draws it at ($x, $y)" }
    }

    @Test
    fun theProviderPageSitsWhereTheFrameDrawsIt() {
        showFrame()
        assertAt("logo disc", compose.onNodeWithTag(PROVIDER_DISC_TAG), 20f, 54f)
        // The top bar names the provider too; the head's name is the one below the bar.
        val name = compose.onAllNodesWithText("Blockscout").fetchSemanticsNodes().map { it.boundsInRoot }.first { it.top > 40f }
        assertAt("name", name, 82f, 57.5f)
        // The check comes from a fallback face whose taller line puts the ink lower in its box than in the frame's text box: the box starts 2 dp higher.
        assertAt("status line", compose.onNodeWithText("✓ Working · explorer"), 82f, 83.5f - 2f)
        assertAt("keyless line", compose.onNodeWithText(WORKS_WITHOUT_KEY), 43f, 122f)
        assertAt("Anonymous chip", compose.onNodeWithTag(PROVIDER_CHIP_TAG), 20f, 151f)
        assertAt("Website label", compose.onNodeWithText("Website", useUnmergedTree = true), 20f, 194f)
        assertAt("Used For label", compose.onNodeWithText("Used For"), 20f, 234f)
        assertAt("Limits label", compose.onNodeWithText("Limits"), 20f, 274f)
        // The limit ends at the gutter; it has no arrow after it.
        val limit = compose.onNodeWithText("Shared public limit").bounds()
        assertEquals(340f, limit.right, TOLERANCE_DP, "the Limits value ends where the frame's does")
        assertEquals(274f, limit.top, TOLERANCE_DP, "the Limits value shares its label's line")
        assertAt("networks eyebrow", compose.onNodeWithText("SUPPORTED NETWORKS · 14"), 20f, 318f)
        assertAt("chain dots", compose.onNodeWithTag(CHAIN_DOTS_TAG), 20f, 345.5f)
        assertAt("network names", compose.onNodeWithText("Network 0", substring = true), 78f, 337f)
        assertAt("key eyebrow", compose.onNodeWithText("CONFIGURE API KEY"), 20f, 390f)
        assertAt("key hint", compose.onNodeWithText("Stored in the vault", substring = true), 22f, 482f)
        // The address ends 18 dp before the gutter: its 12.5 dp arrow follows 5.5 dp after it.
        val value = compose.onNodeWithText("blockscout.com", useUnmergedTree = true).bounds()
        assertEquals(322f, value.right, TOLERANCE_DP, "the Website address ends where the frame's does")
        assertEquals(194f, value.top, TOLERANCE_DP, "the Website value shares its label's line")
    }

    @Test
    fun theUseSwitchStillTurnsTheProviderOffAfterTheFramesLastElement() {
        showFrame(enabled = true)
        val hint = compose.onNodeWithText("Stored in the vault", substring = true).bounds()
        val switch = compose.onNodeWithTag("provider-enabled")
        assert(switch.bounds().top >= hint.bottom) { "the switch sits after the frame's last element" }

        switch.performClick()

        assertEquals(listOf(false), switched)
    }
}
