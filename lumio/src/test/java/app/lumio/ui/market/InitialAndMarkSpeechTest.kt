package app.lumio.ui.market

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.market.ConnectedSite
import app.lumio.market.MarketChainFamily
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.sign.SolanaSheet
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Decorative marks and initial discs are not spoken (#4136); the warning text and the host name are (TalkBack would say "exclamation mark" or the initial first). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InitialAndMarkSpeechTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aSolanaSignWarningSpeaksItsTextWithoutAnExclamationMark() {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SolanaSignSheet("example.org", "Demo 0", "11111111111111111111111111111111", SolanaSheet(listOf("Check the address letter by letter."), emptyList(), "0.000005 SOL", listOf("Demo note.")), onShow = {}, onRefuse = {})
                }
            }
        }
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("Check the address letter by letter.").assertExists()
    }

    @Test
    fun aConnectedSiteRowSpeaksItsHostBeforeItsInitial() {
        val site = ConnectedSite(SiteOrigin.of("https://app.aave.com")!!, MarketChainFamily.ETHEREUM, null, "Ethereum", "Demo 0")
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    ConnectedSitesPage(listOf(site), offline = null, onBack = {}, onLock = {}, onDisconnect = {})
                }
            }
        }
        val spoken = compose.onNode(hasClickAction() and hasText("app.aave.com", substring = true))
            .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
        assertTrue(spoken.startsWith("app.aave.com"), spoken)
    }
}
