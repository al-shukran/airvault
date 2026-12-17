package app.lensly.ui.components

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The names and states a screen reader gets from a Lensly text field and a number field. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class LenslyFieldNamesTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aTextFieldNodeIsNamedByItsLabel() {
        compose.setContent {
            LenslyClearTheme {
                LenslyTextField(value = "", label = "Display Name", placeholder = "Name", onClick = {})
            }
        }

        compose.onNode(hasClickAction() and hasContentDescription("Display Name")).assertExists()
    }

    @Test
    fun aTextFieldNodeReportsItsValueAsItsState() {
        compose.setContent {
            LenslyClearTheme {
                LenslyTextField(value = "Exchange deposit", label = "Address Name", onClick = {})
            }
        }

        compose.onNode(hasClickAction() and hasContentDescription("Address Name") and hasStateDescription("Exchange deposit")).assertExists()
    }

    @Test
    fun anEmptyTextFieldSpeaksItsPlaceholder() {
        compose.setContent {
            LenslyClearTheme {
                LenslyTextField(value = "", label = "Display Name", placeholder = "Name", onClick = {})
            }
        }

        compose.onNode(hasClickAction() and hasContentDescription("Display Name") and hasStateDescription("Name")).assertExists()
    }

    @Test
    fun aFocusedEmptyTextFieldSpeaksNoCursor() {
        compose.setContent {
            LenslyClearTheme {
                LenslyTextField(value = "", label = "Display Name", focused = true, onClick = {})
            }
        }

        compose.onAllNodesWithText("_").assertCountEquals(0)
    }

    @Test
    fun aNumberFieldIsNamedByItsTitle() {
        compose.setContent {
            LenslyClearTheme {
                NumberField(title = "Gap Limit", text = "20", onText = {}, suffix = "addresses")
            }
        }

        compose.onNode(hasSetTextAction() and hasContentDescription("Gap Limit")).assertExists()
    }

    @Test
    fun aPlainNumberFieldIsNamedByItsTitle() {
        compose.setContent {
            LumenTheme {
                NumberField(title = "Gap Limit", text = "20", onText = {}, suffix = "addresses")
            }
        }

        compose.onNode(hasSetTextAction() and hasContentDescription("Gap Limit")).assertExists()
    }
}
