package app.lumio.ui.kit

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The Home switcher speaks its wallet name and action, and the emblem is a separate button (#4131). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirRootTopBarSpeechTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theSwitcherSpeaksTheWalletNameAndWhatItDoes() {
        compose.setContent { ClearAirTheme { ClearAirRootTopBar(title = "Demo 0", switcher = true, onPanel = {}, onSearch = {}, onLock = {}) } }
        compose.onNode(hasClickAction() and hasContentDescription("Demo 0, switch wallet")).assertExists()
    }

    @Test
    fun theEmblemAndTheSwitcherAreTwoButtonsWithTheirOwnNames() {
        compose.setContent { ClearAirTheme { ClearAirRootTopBar(title = "Demo 0", switcher = true, onPanel = {}, onSearch = {}, onLock = {}) } }
        compose.onNode(hasClickAction() and hasContentDescription("Open the profile panel")).assertExists()
        compose.onNode(hasClickAction() and hasContentDescription("Demo 0, switch wallet")).assertExists()
    }
}
