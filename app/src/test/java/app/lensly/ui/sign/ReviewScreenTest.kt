package app.lensly.ui.sign

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.checkLabels
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.SectionStyle
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.Warning
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.addressKeyOf
import app.lensly.app.addressEnds
import app.lensly.app.lookalikeWarningText
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
// Native graphics, so text is measured with real font metrics. The legacy mode measures words at a few pixels.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val chain = ChainId("algorand:wGHE2Pwdvd7S12BL5FaOP20EGYesN73k")
    private val receiver = "RECEIVERADDRESS00000000000000000000000000000000000000000"
    private val other = "OTHERADDRESS000000000000000000000000000000000000000000000"
    private val unlimited = "I understand this lets the spender take all of this token."
    private val second = "I understand Lensly cannot say what this does."

    private fun review(
        summary: List<SummaryPart> = listOf(SummaryPart.Text("Sends 1.000000 ALGO.")),
        sections: List<ReviewSection> = emptyList(),
        warnings: List<Warning> = emptyList(),
    ) = Review(
        title = "Review",
        chain = chain,
        network = NetworkLabel("Algorand Testnet", testnet = true, detail = null),
        summary = summary,
        facts = emptyList(),
        sections = sections,
        warnings = warnings,
        coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
    )

    private fun setScreen(
        review: Review,
        summaryIcon: (@Composable () -> Unit)? = null,
        signsBoth: Boolean = false,
        addressNotes: Map<String, AddressNotes> = emptyMap(),
        addressBookUnread: Boolean = false,
    ) {
        compose.setContent {
            LumenTheme {
                var ticked by remember { mutableStateOf(emptySet<String>()) }
                ReviewScreen(
                    review = review,
                    signer = SAMPLE_SIGNER,
                    addressNotes = addressNotes,
                    addressChain = chain,
                    ticked = ticked,
                    onTick = { label, on -> ticked = if (on) ticked + label else ticked - label },
                    onApprove = {},
                    onReject = {},
                    summaryIcon = summaryIcon,
                    signsBoth = signsBoth,
                    addressBookUnread = addressBookUnread,
                )
            }
        }
    }

    private fun toReceiver() = review(
        sections = listOf(ReviewSection("Transaction", listOf(ReviewRow("To", DisplayValue.Address(chain, receiver), field = null)))),
    )

    /**
     * #3521: the lookalike warning is drawn under its address, outside the banner, so a review that shows one, and no other warning, does
     * not show the green "No warnings" line.
     */
    @Test
    fun aReviewThatShowsALookalikeWarningDoesNotShowNoWarnings() {
        val saved = AddressBookEntry("entry-1", other, "Mum", null)
        setScreen(toReceiver(), addressNotes = mapOf(addressKeyOf(receiver) to AddressNotes(internal = null, entry = null, lookalike = saved)))

        compose.onAllNodesWithText(lookalikeWarningText(saved)).assertCountEquals(1)
        compose.onAllNodesWithText("No warnings").assertCountEquals(0)
    }

    /** An unsaved address with no lookalike gets only its plain first-time line, which is not a warning, so the review stays clean (#3521). */
    @Test
    fun anUnsavedAddressWithNoLookalikeKeepsNoWarnings() {
        setScreen(toReceiver())

        compose.onAllNodesWithText(FIRST_TIME_CHECK).assertCountEquals(1)
        compose.onAllNodesWithText("No warnings").assertCountEquals(1)
    }

    /**
     * A review with a warning and a lookalike keeps the whole banner: its title, the warning and its check, which must be ticked before the
     * review can be signed. Only the green line is left out (#3521).
     */
    @Test
    fun aWarningBesideALookalikeKeepsTheBannerAndItsCheck() {
        val saved = AddressBookEntry("entry-1", other, "Mum", null)
        val warning = Warning(Danger.CAUTION, "evm.unknown", "Call C is unknown.", acknowledge = second)
        setScreen(
            review(sections = toReceiver().sections, warnings = listOf(warning)),
            addressNotes = mapOf(addressKeyOf(receiver) to AddressNotes(internal = null, entry = null, lookalike = saved)),
        )
        compose.scrollReviewToEnd()

        compose.onAllNodesWithText("1 Warning — Review before Signing").assertCountEquals(1)
        compose.onAllNodesWithText("Call C is unknown.").assertCountEquals(1)
        compose.onAllNodesWithText(lookalikeWarningText(saved)).assertCountEquals(1)
        compose.onAllNodesWithText("No warnings").assertCountEquals(0)
        compose.onNodeWithText("Tick the checkbox above to sign").assertExists()
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).assertIsNotEnabled()
        compose.onNodeWithText(second).performClick()
        compose.onNodeWithText("Tick the checkbox above to sign").assertDoesNotExist()
    }

    /** Only a lookalike keeps the green line away: an address saved in the Address Book is not a warning, so the review stays clean (#3521). */
    @Test
    fun aSavedAddressKeepsNoWarnings() {
        val entry = AddressBookEntry("entry-1", receiver, "Mum", null)
        setScreen(toReceiver(), addressNotes = mapOf(addressKeyOf(receiver) to AddressNotes(internal = null, entry = entry)))

        compose.onAllNodesWithText("No warnings").assertCountEquals(1)
    }

    /** An account of this device is not a warning either, so the review stays clean (#3521). */
    @Test
    fun anAccountOfThisDeviceKeepsNoWarnings() {
        val account = InternalAccount(displayName = null, autoName = "Savings 0", label = null)
        setScreen(toReceiver(), addressNotes = mapOf(addressKeyOf(receiver) to AddressNotes(internal = account, entry = null)))

        compose.onAllNodesWithText("No warnings").assertCountEquals(1)
    }

    /**
     * The banner and the address read one rule: a lookalike on a saved address is not shown under it, so it does not keep the green line away
     * either (#3521).
     */
    @Test
    fun aLookalikeOnASavedAddressShowsNoWarningAndKeepsNoWarnings() {
        val saved = AddressBookEntry("entry-2", other, "Mum", null)
        val entry = AddressBookEntry("entry-1", receiver, "Dad", null)
        setScreen(toReceiver(), addressNotes = mapOf(addressKeyOf(receiver) to AddressNotes(internal = null, entry = entry, lookalike = saved)))

        compose.onAllNodesWithText(lookalikeWarningText(saved)).assertCountEquals(0)
        compose.onAllNodesWithText("No warnings").assertCountEquals(1)
    }

    /** #3533: an unread Address Book leaves the lookalike check undone, so the banner says so once, as a warning, and the review is not clean. */
    @Test
    fun anUnreadAddressBookIsAWarningAndNotNoWarnings() {
        setScreen(toReceiver(), addressBookUnread = true)

        compose.onAllNodesWithText(ADDRESS_BOOK_UNREAD).assertCountEquals(1)
        compose.onAllNodesWithText("1 Warning — Review before Signing").assertCountEquals(1)
        compose.onAllNodesWithText("No warnings").assertCountEquals(0)
    }

    /** The unread line is one more row of the banner beside the review's own warnings, and adds no check to tick (#3533). */
    @Test
    fun anUnreadAddressBookJoinsTheOtherWarnings() {
        val warning = Warning(Danger.CAUTION, "evm.unknown", "Call C is unknown.")
        setScreen(review(sections = toReceiver().sections, warnings = listOf(warning)), addressBookUnread = true)
        compose.scrollReviewToEnd()

        compose.onAllNodesWithText("2 Warnings — Review before Signing").assertCountEquals(1)
        compose.onAllNodesWithText("Call C is unknown.").assertCountEquals(1)
        compose.onAllNodesWithText(ADDRESS_BOOK_UNREAD).assertCountEquals(1)
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).assertIsEnabled()
    }

    /** One hold signs a send and the cancel signed with it (#2806), and the control says so. Any other review keeps its label. */
    @Test
    fun theHoldNamesBothWhenTheReviewSignsACancelToo() {
        setScreen(review(), signsBoth = true)

        compose.onAllNodesWithText("Hold to Sign Both").assertCountEquals(1)
        compose.onAllNodesWithText("Hold to Sign").assertCountEquals(0)
    }

    @Test
    fun theHoldKeepsItsLabelWhenTheReviewSignsOneRequest() {
        setScreen(review())

        compose.onAllNodesWithText("Hold to Sign").assertCountEquals(1)
        compose.onAllNodesWithText("Hold to Sign Both").assertCountEquals(0)
    }

    @Test
    fun aCounterpartyIsNamedFromTheAddressBookAndAnUnnamedOneIsShownShort() {
        val entry = AddressBookEntry("entry-1", receiver, "Alice", null)
        val notes = mapOf(addressKeyOf(receiver) to AddressNotes(internal = null, entry = entry))
        val named = listOf(
            SummaryPart.Text("Send "),
            SummaryPart.Mono("1.5 USDC"),
            SummaryPart.Text(" to "),
            SummaryPart.Counterparty(receiver),
        )
        assertEquals("Send 1.5 USDC to \u2068Alice\u2069 (${addressEnds(receiver)})", summarySentence(named, notes, SAMPLE_SIGNER, FontFamily.Monospace, testPalette).text)
        val unnamed = named.dropLast(1) + SummaryPart.Counterparty(other)
        assertEquals(
            "Send 1.5 USDC to ${shortAddress(other)}",
            summarySentence(unnamed, notes, SAMPLE_SIGNER, FontFamily.Monospace, testPalette).text,
        )
    }

    @Test
    fun anArabicOrHebrewNameIsIsolatedAndAnAddressLikeNameIsNotShown() {
        val parts = listOf(SummaryPart.Text("Send "), SummaryPart.Mono("1.5 USDC"), SummaryPart.Text(" to "), SummaryPart.Counterparty(receiver))
        fun sentence(name: String): String {
            val notes = mapOf(addressKeyOf(receiver) to AddressNotes(internal = null, entry = AddressBookEntry("entry-1", receiver, name, null)))
            return summarySentence(parts, notes, SAMPLE_SIGNER, FontFamily.Monospace, testPalette).text
        }
        listOf("\u0645\u064F\u062D\u064E\u0645\u064E\u0651\u062F", "\u05D3\u05D5\u05D3").forEach { name ->
            // A direction character in the saved name is removed, so the two isolates are the only ones in the sentence.
            assertEquals("Send 1.5 USDC to \u2068$name\u2069 (${addressEnds(receiver)})", sentence("\u202E$name\u2067"))
        }
        assertEquals("Send 1.5 USDC to ${shortAddress(receiver)}", sentence("0x71C7 656E \u2026 976F"))
    }

    @Test
    fun approveIsEnabledOnAReviewWithNothingUnaccounted() {
        setScreen(review())
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).assertIsEnabled()
    }

    @Test
    fun approveStaysDisabledWhenADecodedFieldHasNoRow() {
        val coverage = Coverage(decoded = setOf(FieldPath("algorand.note")), excluded = emptyMap())
        setScreen(review().copy(coverage = coverage))
        compose.onNodeWithTag(HOLD_TO_SIGN_TAG).assertIsNotEnabled()
    }

    @Test
    fun theTickHintSaysCheckboxOrCheckboxesByHowManyAreStillOwed() {
        assertNull(tickHint(0))
        assertEquals("Tick the checkbox above to sign", tickHint(1))
        assertEquals("Tick the checkboxes above to sign", tickHint(2))
    }

    @Test
    fun aCheckNamedByTwoRowsIsShownOnceAndTickedOnceForBoth() {
        val warnings = listOf(
            Warning(Danger.DANGER, "evm.unlimited", "Approve A is unlimited.", acknowledge = unlimited),
            Warning(Danger.DANGER, "evm.unlimited", "Approve B is unlimited.", acknowledge = unlimited),
        )
        assertEquals(listOf(unlimited), review(warnings = warnings).checkLabels())

        val ticks = mutableListOf<Pair<String, Boolean>>()
        val items = riskItems(warnings, ticked = emptySet()) { label, on -> ticks += label to on }
        assertEquals(listOf(unlimited, null), items.map { it.check?.label })
        items.first().check!!.onCheckedChange(true)
        assertEquals(listOf(unlimited to true), ticks)
        assertTrue(riskItems(warnings, ticked = setOf(unlimited)) { _, _ -> }.first().check!!.checked)
    }

    @Test
    fun aStepsSectionNumbersEachStepInOrder() {
        val steps = ReviewSection(
            heading = "Steps",
            rows = listOf(ReviewRow("Approve the spender", value = null, field = null), ReviewRow("Swap the tokens", value = null, field = null)),
            style = SectionStyle.Steps,
        )
        setScreen(review(sections = listOf(steps)))
        compose.onNodeWithText("1.").assertExists()
        compose.onNodeWithText("2.").assertExists()
        compose.onNodeWithText("Approve the spender").assertExists()
        compose.onNodeWithText("Swap the tokens").assertExists()
    }

    /** A review can end on its steps, so a row added after them keeps its value and takes no number. */
    @Test
    fun aRowWithAValueInAStepsSectionShowsTheValueAndNoNumber() {
        val rows = listOf(ReviewRow("Swap the tokens", value = null, field = null), ReviewRow("Site", DisplayValue.Text("app.example"), field = null))
        setScreen(review(sections = listOf(ReviewSection("Steps", rows, style = SectionStyle.Steps))))
        compose.onNodeWithText("1.").assertExists()
        compose.onNodeWithText("2.").assertDoesNotExist()
        compose.onNodeWithText("app.example").assertExists()
    }

    /** The facts under the summary and the network's row count as shown fields in the coverage check, so the screen must draw each one. */
    @Test
    fun eachFactAndTheNetworkRowIsDrawnWithItsLabelAndItsWholeValue() {
        val facts = listOf(
            ReviewRow("Fee", DisplayValue.Text("0.001 ALGO", mono = true), FieldPath("algo.fee")),
            ReviewRow("Last Valid Round", DisplayValue.Text("18446744073709551615"), FieldPath("algo.lv")),
        )
        val network = NetworkLabel(
            "Algorand Testnet",
            testnet = true,
            detail = null,
            row = ReviewRow("Genesis ID", DisplayValue.Text("testnet-v1.0"), FieldPath("algo.gen")),
        )
        setScreen(review().copy(facts = facts, network = network))
        listOf("Fee", "0.001 ALGO", "Last Valid Round", "18446744073709551615", "Genesis ID", "testnet-v1.0").forEach { text ->
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    fun aMessageShowsItsLabelAndItsTextWhole() {
        val message = "Sign in to Lensly, nonce 42"
        val row = ReviewRow("Message", DisplayValue.Message(message), FieldPath("evm.message"))
        setScreen(review(sections = listOf(ReviewSection("Transaction", listOf(row)))))
        compose.onNodeWithText("Message").assertExists()
        compose.onNodeWithText(message).assertExists()
    }

    /** A message row shows its notes under the block, as any other row does (#2396). */
    @Test
    fun aMessageShowsItsNotes() {
        val note = "Has letters or marks outside basic Latin. Other text can look the same."
        val row = ReviewRow("Message (Text)", DisplayValue.Message("Sign in to Ex\u0430mple"), FieldPath("evm.message"), notes = listOf(note))
        setScreen(review(sections = listOf(ReviewSection("Transaction", listOf(row)))))
        compose.onNodeWithText(note).assertExists()
    }

    /** The "(none)" row of an empty array is one node that a screen reader reads as "items, none", so it names the field. */
    @Test
    fun anEmptyArrayNoneRowIsOneNodeReadAsItsFieldAndNone() {
        val heading = ReviewRow("items (uint256[])", value = null, field = FieldPath("eip712.items"))
        val none = ReviewRow("(none)", value = null, field = FieldPath("eip712.items"), depth = 1, spokenLabel = "items, none")
        setScreen(review(sections = listOf(ReviewSection("Message", listOf(heading, none)))))
        compose.onNodeWithContentDescription("items, none").assertExists()
        // The visible text must not reach the tree beside the spoken label, or a screen reader reads the heading twice.
        assertFalse(compose.onNodeWithContentDescription("items, none").fetchSemanticsNode().config.contains(SemanticsProperties.Text))
    }

    @Test
    fun aDeeperRowIsIndentedFromTheRowsAboveItByItsDepth() {
        val rows = listOf(
            ReviewRow("Top row", DisplayValue.Text("a"), FieldPath("t.top")),
            ReviewRow("Middle row", DisplayValue.Text("b"), FieldPath("t.mid"), depth = 1),
            ReviewRow("Deep row", DisplayValue.Text("c"), FieldPath("t.deep"), depth = 2),
        )
        setScreen(review(sections = listOf(ReviewSection("Fields", rows))))
        val top = compose.onNodeWithText("Top row").fetchSemanticsNode().boundsInRoot.left
        val middle = compose.onNodeWithText("Middle row").fetchSemanticsNode().boundsInRoot.left
        val deep = compose.onNodeWithText("Deep row").fetchSemanticsNode().boundsInRoot.left
        assertTrue(middle > top, "a depth-1 row sits right of a depth-0 row")
        assertEquals(2 * (middle - top), deep - top, 0.5f, "a depth-2 row is indented twice the depth-1 step")
    }

    @Test
    fun aSummaryIconShowsBeforeTheSentence() {
        setScreen(review(), summaryIcon = { Box(Modifier.testTag("summary-icon").size(8.dp)) })
        compose.onNodeWithTag("summary-icon").assertExists()
        compose.onNodeWithText("Sends 1.000000 ALGO.").assertExists()
    }

    @Test
    fun aCheckShownByTwoRowsIsOneTickOnScreenAndTheHintCountsChecksNotRows() {
        val warnings = listOf(
            Warning(Danger.DANGER, "evm.unlimited", "Approve A is unlimited.", acknowledge = unlimited),
            Warning(Danger.DANGER, "evm.unlimited", "Approve B is unlimited.", acknowledge = unlimited),
            Warning(Danger.CAUTION, "evm.unknown", "Call C is unknown.", acknowledge = second),
        )
        setScreen(review(warnings = warnings))
        compose.scrollReviewToEnd()
        compose.onAllNodesWithText(unlimited).assertCountEquals(1)
        compose.onNodeWithText("Tick the checkboxes above to sign").assertExists()
        compose.onNodeWithText(unlimited).performClick()
        compose.onNodeWithText("Tick the checkbox above to sign").assertExists()
        compose.onNodeWithText(second).performClick()
        compose.onNodeWithText("Tick the checkbox above to sign").assertDoesNotExist()
    }
}
