package app.lumio.ui.send

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

private const val WORD_JOINER = "\u2060"

/**
 * The send entry screens follow their approved frames' fonts (owner ruling 2026-12-06): the placeholder and an account's address line are in the
 * body face, and an address typed into the field is in the address face. Each test reads the face the text is laid out in, not the colour or the size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendEntryFontsTest {
    @get:Rule
    val compose = createComposeRule()

    private val evm = "0x1020" + "0".repeat(32) + "1234"
    private val typed = "bc1q9h7w3kx0g2lz8f5yt6v4r0d8qsm3p2a7kxw5e"

    @Test
    fun theRecipientPlaceholderIsInTheSameFaceAsTheTypedInput() {
        val value = mutableStateOf("")
        compose.setContent { ClearAirTheme { recipientPage(value = value.value, accounts = emptyList()) } }
        val placeholder = compose.onNodeWithText("0x…, bc1…, or a name", useUnmergedTree = true).fontFamily()
        compose.runOnIdle { value.value = typed }
        compose.waitForIdle()
        assertEquals(compose.onNodeWithText(typed, useUnmergedTree = true).fontFamily(), placeholder)
        assertEquals(ClearAirType.address.fontFamily, placeholder)
    }

    @Test
    fun theRecipientLabelIsInTheSansFace() {
        compose.setContent { ClearAirTheme { recipientPage(value = "", accounts = emptyList()) } }
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Address or Name", useUnmergedTree = true).fontFamily())
    }

    @Test
    fun anAccountsAddressRunIsInTheMonoFaceAndItsDetailInTheSansFace() {
        compose.setContent { ClearAirTheme { recipientPage(value = "", accounts = listOf(SendChoice(title = "FelixStone", detail = "Air 1", address = evm, index = "#0"))) } }
        val row = compose.onNodeWithText("Air 1 · 0x1020" + WORD_JOINER + "…" + WORD_JOINER + "1234", useUnmergedTree = true)
        assertEquals(ClearAirType.address.fontFamily, row.addressRunFamily("0x1020" + WORD_JOINER + "…" + WORD_JOINER + "1234"))
        assertEquals(ClearAirType.body.fontFamily, row.fontFamily())
    }

    @Test
    fun aTypedAddressIsInTheAddressFace() {
        compose.setContent { ClearAirTheme { recipientPage(value = typed, accounts = emptyList()) } }
        val face = compose.onNodeWithText(typed, useUnmergedTree = true).fontFamily()
        assertEquals(ClearAirType.address.fontFamily, face)
        assertNotEquals(ClearAirType.body.fontFamily, face)
    }

    @Test
    fun theAmountPagesToAddressLineIsInTheBodyFace() {
        amount()
        val row = compose.onNodeWithText("Your account · 0x1020" + WORD_JOINER + "…" + WORD_JOINER + "1234", useUnmergedTree = true)
        assertEquals(ClearAirType.address.fontFamily, row.addressRunFamily("0x1020" + WORD_JOINER + "…" + WORD_JOINER + "1234"))
        assertEquals(ClearAirType.body.fontFamily, row.fontFamily())
    }

    @Composable
    private fun recipientPage(value: String, accounts: List<SendChoice>) {
        SendRecipientPage(
            value = value,
            onValueChange = {},
            error = null,
            hint = null,
            canContinue = false,
            accounts = accounts,
            addressBook = emptyList(),
            onPick = {},
            onScan = {},
            onContinue = {},
            backLabel = "Send",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    private fun amount() {
        compose.setContent {
            ClearAirTheme {
                SendAmountPage(
                    symbol = "MON",
                    toTitle = "FelixStone",
                    toDetail = "Your account",
                    toAddress = evm,
                    toIndex = "#0",
                    fromTitle = "PulsarNova",
                    fromDetail = "12.5 MON available",
                    asset = null,
                    onAsset = null,
                    amount = "",
                    onAmount = {},
                    amountError = null,
                    leaves = null,
                    onUseMax = null,
                    networkName = "Monad Testnet",
                    feeText = null,
                    onFee = null,
                    note = null,
                    canReview = false,
                    onReview = {},
                    onChangeRecipient = {},
                    backLabel = "Send",
                    offline = null,
                    onBack = {},
                    onLock = {},
                )
            }
        }
    }
}

/** The family of the run that holds [address] inside this text, from the text's own span styles; null when no span sets one. */
private fun SemanticsNodeInteraction.addressRunFamily(address: String): FontFamily? {
    val text = fetchSemanticsNode().config[SemanticsProperties.Text].single()
    val start = text.text.indexOf(address)
    check(start >= 0) { "\"$address\" is not in \"${text.text}\"" }
    return text.spanStyles.lastOrNull { it.start <= start && it.end >= start + address.length }?.item?.fontFamily
}

/** The font family [this] text is laid out in. */
private fun SemanticsNodeInteraction.fontFamily(): FontFamily? {
    val layouts = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
    return layouts.single().layoutInput.style.fontFamily
}
