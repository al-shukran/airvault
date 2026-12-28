package app.lumio.ui.transactions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lensly.app.AddressBookEntry
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The monogram of a transaction page's parties and of the address sheet keeps both letters whole in its disc at font scale 2. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TxMonogramFontScaleTest {
    @get:Rule
    val compose = createComposeRule()

    // "MW" is about the widest pair of initials there is.
    @Test
    fun thePartyMonogramKeepsBothLetters() = keepsBothLetters { Monogram(text = "MW") }

    @Test
    fun theAddressSheetMonogramKeepsBothLetters() = keepsBothLetters {
        val address = "0x" + "5c".repeat(20)
        AddressInfoSheet(
            address = address,
            entry = AddressBookEntry(id = "entry-1", address = address, name = "Mara Wolfe", label = null),
            walletName = "Air 1",
            seenIn = 2,
            onEdit = {},
            onAdd = {},
            onClose = {},
        )
    }

    private fun keepsBothLetters(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ClearAirTheme { content() }
            }
        }

        val node = compose.onNodeWithText("MW", useUnmergedTree = true).fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.single()
        assertEquals("the monogram is one line", 1, layout.lineCount)
        assertEquals("both letters are on the line, none cut or broken off at font scale 2", 2, layout.getLineEnd(0, visibleEnd = false))
    }
}
