package app.lumio.ui.send

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.kit.ADDRESS_LINE_TAG
import app.lumio.ui.kit.spokenAddress
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.Keys

private const val WORD_JOINER = "\u2060"

/**
 * The Recipient page's rows follow the approved frame (owner ruling 2026-12-06): one line under a name reads "detail · short address", as "Air 1 · 0x9414…6598",
 * in checksum case for an EVM address, and the screen reader says the whole address character by character.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipientRowsTest {
    @get:Rule
    val compose = createComposeRule()

    private val lower = "0x94142b4f" + "0".repeat(24) + "c8046598"
    private val bitcoin = "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"

    @Test
    fun eachRowShowsItsDetailAndShortAddressAndSaysTheWholeAddress() {
        compose.setContent {
            ClearAirTheme {
                SendRecipientPage(
                    value = "",
                    onValueChange = {},
                    error = null,
                    hint = null,
                    canContinue = false,
                    accounts = listOf(SendChoice(title = "Long Term Savings", detail = "Your account", address = lower)),
                    addressBook = listOf(SendChoice(title = "Cold Storage", detail = "Address Book", address = bitcoin)),
                    onPick = {},
                    onScan = {},
                    onContinue = {},
                    backLabel = "Send",
                    offline = null,
                    onBack = {},
                    onLock = {},
                )
            }
        }

        compose.onNodeWithText("Your account · 0x9414" + WORD_JOINER + "…" + WORD_JOINER + "6598", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ADDRESS_LINE_TAG, useUnmergedTree = true).assertExists()
        val spoken = compose.onNodeWithText("Your account · 0x9414" + WORD_JOINER + "…" + WORD_JOINER + "6598", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertEquals("Your account, " + spokenAddress(Keys.toChecksumAddress(lower), lead = null).text, spoken)
    }
}
