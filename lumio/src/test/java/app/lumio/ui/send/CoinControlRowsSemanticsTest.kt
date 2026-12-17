package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The coin rows of Coin control are checkboxes that read On when the send spends the coin and Off when it does not (#4237). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class CoinControlRowsSemanticsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aCoinRowIsACheckboxThatIsOnWhenTickedAndOffWhenNot() {
        compose.setContent {
            ClearAirTheme {
                SendCoinControlPage(
                    amount = "0.001 BTC",
                    coins = listOf(
                        SendCoin(value = "0.0005 BTC", address = ADDRESS, ticked = true),
                        SendCoin(value = "0.0003 BTC", address = ADDRESS, ticked = false),
                    ),
                    onToggle = {},
                    change = "0 BTC",
                    fee = "0.0000141 BTC",
                    refusal = null,
                    canReview = true,
                    onReview = {},
                    backLabel = "Amount",
                    offline = null,
                    onBack = {},
                    onLock = {},
                )
            }
        }

        compose.onNodeWithText("0.0005 BTC").assertIsOn().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        compose.onNodeWithText("0.0003 BTC").assertIsOff().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
    }

    private companion object {
        const val ADDRESS = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
    }
}
