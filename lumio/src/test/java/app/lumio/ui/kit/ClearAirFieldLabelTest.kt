package app.lumio.ui.kit

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEditable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.market.MarketField
import app.lumio.ui.search.SearchField
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Each text field of Lumio is named by its label, and its error is bound to it and announced (WCAG 1.3.1, 3.3.1, 4.1.3, #4110). */
@RunWith(RobolectricTestRunner::class)
class ClearAirFieldLabelTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aFieldIsNamedByItsLabel() {
        compose.setContent { ClearAirTheme { ClearAirField(label = "Nonce", value = "", onValueChange = {}) } }
        compose.onNode(isEditable()).assert(hasContentDescription("Nonce", substring = true))
    }

    @Test
    fun aFieldErrorIsBoundToTheFieldAndAnnounced() {
        compose.setContent { ClearAirTheme { ClearAirField(label = "Nonce", value = "", onValueChange = {}, error = ERROR) } }
        compose.onNode(isEditable()).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, ERROR))
        compose.onNode(hasText(ERROR) and isPolite).assertExists()
    }

    @Test
    fun aKeyboardFieldIsNamedByItsLabel() {
        compose.setContent {
            ClearAirTheme { ClearAirKeyboardField(label = "Nonce", value = TypedPassword(), focused = false, onFocus = {}) }
        }
        compose.onNode(hasContentDescription("Nonce", substring = true)).assertExists()
    }

    @Test
    fun theSearchFieldIsNamedByItsPlaceholder() {
        compose.setContent { ClearAirTheme { SearchField(query = "", onQuery = {}, placeholder = "Name or ticker") } }
        compose.onNode(isEditable()).assert(hasContentDescription("Name or ticker", substring = true))
    }

    @Test
    fun theMarketFieldIsNamedByItsPrompt() {
        compose.setContent { ClearAirTheme { MarketField(text = "", onTextChange = {}, onEnter = {}) } }
        compose.onNode(isEditable()).assert(hasContentDescription("Search or type a web address", substring = true))
    }

    @Test
    fun aKeyboardFieldErrorIsBoundToTheFieldAndAnnounced() {
        compose.setContent {
            ClearAirTheme { ClearAirKeyboardField(label = "Nonce", value = TypedPassword(), focused = false, onFocus = {}, error = ERROR) }
        }
        compose.onNode(hasTestTag(KEYBOARD_FIELD_TAG)).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, ERROR))
        compose.onNode(hasText(ERROR) and isPolite).assertExists()
    }

    @Test
    fun anUnmaskedKeyboardFieldIsNamedByItsLabelAndItsText() {
        compose.setContent {
            ClearAirTheme {
                ClearAirKeyboardField(label = "Nonce", value = TypedPassword("abc".toCharArray()), focused = false, onFocus = {}, masked = false)
            }
        }
        compose.onNode(hasContentDescription("Nonce, abc")).assertExists()
    }

    private companion object {
        const val ERROR = "Enter a whole number."
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    }
}
