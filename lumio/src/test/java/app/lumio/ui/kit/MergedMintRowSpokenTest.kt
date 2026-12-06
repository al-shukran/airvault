package app.lumio.ui.kit

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.chains.ChainHoldings
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What TalkBack reads of a merged clickable row, and of the asset eyebrow, when either is titled by an unlisted mint (#1788). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MergedMintRowSpokenTest {
    @get:Rule
    val compose = createComposeRule()

    private val mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val name = ChainHoldings.mintName(mint)
    private val said = "EPjF, Wdd5, to ZwyT, Dt1v"

    @Test
    fun aMergedClickableRowReadsItsMintInGroupsOnceAndFirst() {
        compose.setContent { ClearAirTheme { ClearAirRow(title = name, description = "Solana Devnet", onClick = {}) } }

        val heard = compose.onNode(hasClickAction()).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

        assertEquals(said, heard.first(), "the merged row reads $heard")
        assertEquals(1, heard.count { it == said }, "the mint in groups is read once; the row reads $heard")
    }

    @Test
    fun theAssetEyebrowReadsItsMintInGroupsOnceAndFirst() {
        compose.setContent { ClearAirTheme { ClearAirEyebrow(text = "Token $name") } }

        val heard = compose.onNode(hasText("TOKEN $name")).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

        assertEquals("TOKEN $said", heard.first(), "the eyebrow reads $heard")
        assertEquals(1, heard.count { it == "TOKEN $said" }, "the eyebrow mint is read once; it reads $heard")
    }
}
