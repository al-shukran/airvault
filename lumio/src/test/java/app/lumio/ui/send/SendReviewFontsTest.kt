package app.lumio.ui.send

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import app.airvault.core.model.AddressGroups
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The Review, Show and Last Chance pages follow their approved frames' fonts (owner ruling 2026-12-06): every address, and each group of it, is in the
 * address face, and the words around it are in the body face. Each test reads the face the text is laid out in, not the colour or the size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendReviewFontsTest {
    @get:Rule
    val compose = createComposeRule()

    private val evm = "0x1020" + "0".repeat(32) + "1234"
    private val groups = AddressGroups.group(evm)

    @Test
    fun theReviewAddressGroupsAreInTheMonoFaceAndTheLabelsInTheSansFace() {
        compose.setContent { ClearAirTheme { reviewPage() } }
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText("1020", useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText("1234", useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("TO", useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Your account · Air 1", useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Address is valid on Monad Testnet", useUnmergedTree = true).fontFamily())
    }

    @Test
    fun theShowPageLabelsAreInTheSansFace() {
        compose.setContent {
            ClearAirTheme {
                SendShowPage(
                    parts = listOf("part-1"),
                    onNext = {},
                    onCancel = {},
                    backLabel = "Review",
                    offline = null,
                    onBack = {},
                    onLock = {},
                )
            }
        }
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Brightness raised while the code shows", useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("This code moves. Hold steady until Lensly shows the details.", useUnmergedTree = true).fontFamily())
    }

    @Test
    fun theLastChanceAddressRunIsInTheMonoFaceAndTheWordsAroundItInTheSansFace() {
        compose.setContent { ClearAirTheme { lastChance(recipient = groups) } }
        val sentence = "Sending 0.25 MON to $groups in 2 seconds."
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText(sentence, useUnmergedTree = true).addressRunFamily(groups))
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText(sentence, useUnmergedTree = true).fontFamily())
    }

    @Test
    fun aLastChanceNamedRecipientHasNoMonoRun() {
        compose.setContent { ClearAirTheme { lastChance(recipient = "FelixStone") } }
        val sentence = "Sending 0.25 MON to FelixStone in 2 seconds."
        assertEquals(null, compose.onNodeWithText(sentence, useUnmergedTree = true).addressRunFamily("FelixStone"))
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText(sentence, useUnmergedTree = true).fontFamily())
    }

    @Composable
    private fun reviewPage() {
        SendReviewPage(
            heading = "Send 0.25 MON from PulsarNova to FelixStone?",
            toTitle = "FelixStone",
            toDetail = "Your account · Air 1",
            toAddress = evm,
            validLine = "Address is valid on Monad Testnet",
            firstTime = null,
            rows = emptyList(),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Send",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    @Composable
    private fun lastChance(recipient: String) {
        SendLastChancePage(
            recipient = recipient,
            amount = "0.25 MON",
            remaining = 2,
            total = 60,
            sending = false,
            onSendNow = {},
            onStop = {},
            backLabel = "Review",
            offline = null,
            onBack = {},
            onLock = {},
        )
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
