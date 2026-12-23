package app.lumio.ui.send

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import app.airvault.core.model.AddressGroups
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.isolated
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lumio.fromRowOf
import app.lumio.headingWithRecipient
import app.lumio.nameWithAddress
import app.lumio.nameWithEnds
import app.lumio.ui.kit.spokenMintName
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The Review, Show and Last Chance pages follow their approved frames' fonts (owner ruling 2026-12-06): every address, each group of it, and the fragment
 * of an address in a heading, a title or a sentence is in the address face, and the words around it are in the body face. Each test reads the face the
 * text is drawn in, from its span styles, not the colour or the size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendReviewFontsTest {
    @get:Rule
    val compose = createComposeRule()

    private val evm = "0x1020" + "0".repeat(32) + "1234"
    private val groups = AddressGroups.group(evm)
    private val bitcoin = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"
    private val account = InternalAccount(displayName = "FelixStone", autoName = "Air 1 0", label = null, walletName = "Air 1", index = 0)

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
    fun aNamedRecipientsPlaceIsInTheMonoFaceBesideItsName() {
        compose.setContent { ClearAirTheme { reviewPage(toIndex = "#0") } }
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText("FelixStone #0", useUnmergedTree = true).runFamily("#0"))
    }

    @Test
    fun theReviewHeadingsUnnamedAddressIsInTheMonoFace() {
        val heading = headingWithRecipient("Send 0.25 MON from PulsarNova to ", nameWithEnds(null, evm))
        compose.setContent { ClearAirTheme { reviewPage(heading = heading) } }
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText(heading.text, useUnmergedTree = true).runFamily(groups))
    }

    @Test
    fun theReviewHeadingsNamedAddressFragmentIsInTheMonoFace() {
        val heading = headingWithRecipient("Send 0.25 MON from PulsarNova to ", nameWithEnds(AddressNotes(account, null), evm))
        compose.setContent { ClearAirTheme { reviewPage(heading = heading) } }
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText(heading.text, useUnmergedTree = true).runFamily(AddressGroups.ends(evm)))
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
    fun theLastChanceAddressIsInTheMonoFaceWhateverItsChain() {
        val sentence = "Sending 0.25 MON to ${groupAddress(bitcoin)} in 2 seconds."
        compose.setContent { ClearAirTheme { lastChance(recipient = groupAddress(bitcoin), address = bitcoin) } }
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText(sentence, useUnmergedTree = true).runFamily(groupAddress(bitcoin)))
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText(sentence, useUnmergedTree = true).fontFamily())
    }

    @Test
    fun aLastChanceNamedRecipientKeepsItsAddressInTheMonoFace() {
        val recipient = nameWithAddress(AddressNotes(account, null), evm)
        val sentence = "Sending 0.25 MON to $recipient in 2 seconds."
        compose.setContent { ClearAirTheme { lastChance(recipient = recipient, address = evm) } }
        assertEquals(ClearAirType.address.fontFamily, compose.onNodeWithText(sentence, useUnmergedTree = true).runFamily(groups))
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText(sentence, useUnmergedTree = true).fontFamily())
    }

    @Test
    fun theFromRowSpeaksItsFullAddressAndShowsTheFrameText() {
        val from = InternalAccount(displayName = "PulsarNova", autoName = "Air 1 5", label = null, walletName = "Air 1", index = 5)
        val row = fromRowOf(evm, from, "PulsarNova", 5, "Air 1")
        compose.setContent { ClearAirTheme { reviewPage(rows = listOf(row)) } }
        val shown = "${isolated("PulsarNova")} #5 · ${isolated("Air 1")}"
        val spoken = compose.onNodeWithText(shown, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
        assertEquals("$shown, " + spokenMintName(groups)!!.text, spoken)
    }

    /** #3762: the From row of a named sender shows its full address under the name, in the address face, on as many lines as it needs and never cut. */
    @Test
    fun theFromRowsFullAddressIsInTheAddressFaceAndNeverCut() {
        val from = InternalAccount(displayName = "PulsarNova", autoName = "Air 1 5", label = null, walletName = "Air 1", index = 5)
        compose.setContent { ClearAirTheme { reviewPage(rows = listOf(fromRowOf(evm, from, "PulsarNova", 5, "Air 1"))) } }
        // The To grid speaks the same groups as one node with no text layout, so the From row's drawn address is the one that has one.
        val node = compose.onNode(hasText(groups) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
        assertEquals(ClearAirType.address.fontFamily, node.fontFamily())
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(groups, layout.layoutInput.text.text)
        assertFalse(layout.hasVisualOverflow, "The From row's address is cut: ${layout.lineCount} lines in ${layout.size}.")
        assertEquals(groups.length, layout.getLineEnd(layout.lineCount - 1), "The From row's address does not end on its last line.")
        // Scrolled to, the whole address is inside the page's scrolling area, above the actions.
        node.performScrollTo()
        compose.waitForIdle()
        val shown = node.fetchSemanticsNode().boundsInRoot
        val page = compose.onNode(hasScrollAction()).fetchSemanticsNode().boundsInRoot
        assertTrue(shown.top >= page.top && shown.bottom <= page.bottom, "The From row's address ${shown} is cut by the page ${page}.")
    }

    @Composable
    private fun reviewPage(
        heading: AnnotatedString = AnnotatedString("Send 0.25 MON from PulsarNova to FelixStone?"),
        toIndex: String? = null,
        rows: List<SummaryRow> = emptyList(),
    ) {
        SendReviewPage(
            heading = heading,
            toTitle = "FelixStone",
            toIndex = toIndex,
            toDetail = "Your account · Air 1",
            toAddress = evm,
            validLine = "Address is valid on Monad Testnet",
            firstTime = null,
            rows = rows,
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
    private fun lastChance(recipient: String, address: String) {
        SendLastChancePage(
            recipient = recipient,
            address = address,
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

/** The family of the span that covers [run] in the text this node draws, from its span styles; null when no span sets one. */
private fun SemanticsNodeInteraction.runFamily(run: String): FontFamily? {
    val layouts = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
    val drawn = layouts.single().layoutInput.text
    val start = drawn.text.indexOf(run)
    check(start >= 0) { "\"$run\" is not in \"${drawn.text}\"" }
    return drawn.spanStyles.lastOrNull { it.start <= start && it.end >= start + run.length }?.item?.fontFamily
}

/** The font family [this] text is laid out in. */
private fun SemanticsNodeInteraction.fontFamily(): FontFamily? {
    val layouts = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
    return layouts.single().layoutInput.style.fontFamily
}
