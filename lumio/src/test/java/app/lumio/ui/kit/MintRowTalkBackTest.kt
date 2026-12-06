package app.lumio.ui.kit

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.chains.ChainHoldings
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * An unlisted mint on a merged row and on an eyebrow is read as its address groups once, first (#1788). The merged row keeps the written form after it, as the
 * node of a standalone line does, so the spoken form must be the first text the screen reader is given.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MintRowTalkBackTest {
    @get:Rule
    val compose = createComposeRule()

    private val mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val spoken = "EPjF, Wdd5, to ZwyT, Dt1v"

    @Test
    fun aMergedRowWithAnUnlistedMintReadsTheGroupsOnceAndFirst() {
        val name = ChainHoldings.mintName(mint)
        compose.setContent { ClearAirTheme { ClearAirRow(title = name, description = "Solana Devnet", onClick = {}) } }

        val texts = compose.onNode(hasClickAction()).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(spoken, texts.first(), "the first text of the merged row")
        assertEquals(1, texts.count { it == spoken }, "the address groups are read once on the merged row: $texts")
    }

    @Test
    fun anEyebrowWithAnUnlistedMintReadsTheGroupsOnceAndFirst() {
        val name = ChainHoldings.mintName(mint)
        compose.setContent { ClearAirTheme { ClearAirEyebrow(text = name) } }

        val texts = compose.onNodeWithText(spoken, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(spoken, texts.first(), "the first text of the eyebrow")
        assertEquals(1, texts.count { it == spoken }, "the address groups are read once on the eyebrow: $texts")
    }
}
