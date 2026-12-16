package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The On Its Way summary of an Ethereum send is in the frame's font: the words in the sans face, and the full address after the dot in the
 * mono face of the address style.
 */
@RunWith(RobolectricTestRunner::class)
class SendOnItsWayFontTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theAddressOfTheSummaryIsInTheMonoFaceAndTheWordsAreInTheSansFace() {
        val full = groupAddress("0x10207a3e98bc41d5e62f0b87c3a15d946e2b122D")
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendOnItsWayPage(
                        headline = "Your MON Is on Its Way",
                        summary = "0.25 MON to FelixStone · " + full,
                        network = "Monad Testnet",
                        timing = "Usually about 1 second on Monad Testnet",
                        recipient = "FelixStone",
                        signedAtMs = 0L,
                        sentAtMs = 0L,
                        arrived = false,
                        explorerLabel = null,
                        onExplorer = {},
                        onDone = {},
                        onCancel = {},
                        backLabel = "Back",
                        onBack = {},
                        onLock = {},
                    )
                }
            }
        }
        val list = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("0.25 MON to", substring = true, useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(list)
        val layout = list.single()
        val text = layout.layoutInput.text.text
        val address = text.indexOf(full)
        assertTrue(address >= 0, "the summary has the address: ${text}")
        val spans = layout.layoutInput.text.spanStyles
        assertEquals(ClearAirType.address.fontFamily, spans.lastOrNull { it.start <= address && it.end > address }?.item?.fontFamily, "the address is in mono")
        assertEquals(null, spans.lastOrNull { it.start <= 0 && it.end > 0 }?.item?.fontFamily, "the words stay in the base sans face")
        assertEquals(ClearAirType.small.fontFamily, layout.layoutInput.style.fontFamily)
    }
}
