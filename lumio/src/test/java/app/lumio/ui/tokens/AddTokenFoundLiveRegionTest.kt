package app.lumio.ui.tokens

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.tokens.Token
import app.lumio.ui.home.AssetIconSpec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Found on line of a looked-up token is a polite live region (WCAG 4.1.3, #4266). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h4000dp")
class AddTokenFoundLiveRegionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theFoundLineIsAPoliteLiveRegion() {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AddTokenScreen(
                        chainName = "Ethereum",
                        chainIcon = AssetIconSpec.Letter("E"),
                        defaults = emptyList(),
                        custom = emptyList(),
                        address = "0x6982508145454ce325ddbe47a25d4ec3d2311933",
                        busy = false,
                        checking = false,
                        found = Token(1L, "0x6982508145454ce325ddbe47a25d4ec3d2311933", "PEPE", "Pepe", 18),
                        holding = null,
                        problem = null,
                        offline = null,
                        onAddress = { _, _ -> },
                        onLookUp = {},
                        onAdd = {},
                        onChangeNetwork = {},
                        onRemove = {},
                        onBack = {},
                        onLock = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("token-found", useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}
