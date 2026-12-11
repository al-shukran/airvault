package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lumio.send.algorand.AlgorandSlot
import app.lumio.send.algorand.AlgorandSlotReviewTest
import app.lumio.send.algorand.algorandSlotReview
import app.lumio.send.sendHeading
import app.lumio.ui.send.SAME_AMOUNT_HINT
import app.lumio.ui.send.SAME_AS_PENDING
import app.lumio.ui.send.SLOT_ATTEMPTS_TAG
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.SummaryRow
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The review of a send placed in a pending Algorand send's lease (#3320), as the approved frame us-review-algo (design/approved/2764-2762-pending-send-
 * and-approvals, spec-round4.md) draws it: the "Replaces Your Pending Send" card, the Lease and Valid Rounds rows and the attempts already sent with
 * the lease, at 411 dp at 100 % and 360 dp at 130 %, dark and light. The end frames scroll the attempts list into view, as the frame's end renders do. Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlgorandSlotReviewScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val slot = algorandSlotReview(
        listOf(AlgorandSlotReviewTest.SLOT_SEND),
        mapOf(0 to AlgorandSlot.AttemptLanding.PENDING),
        ZoneOffset.UTC,
    ) { to -> AddressNotes(null, AddressBookEntry("lena", to, "Lena Park", null)).takeIf { to == AlgorandSlotReviewTest.LENA } }

    @Composable
    private fun review() {
        SendReviewPage(
            heading = sendHeading("47.50 USDC", AnnotatedString("Lena Park")),
            toTitle = "Lena Park",
            toDetail = "Address book",
            toAddress = AlgorandSlotReviewTest.LENA,
            validLine = "Address is valid on Algorand Mainnet",
            firstTime = null,
            rows = listOf(
                SummaryRow("Amount", "47.50 USDC"),
                SummaryRow("Network Fee", "0.01 ALGO"),
                SummaryRow("Lease", slot.lease, detail = SAME_AS_PENDING, onChange = {}),
                SummaryRow("Valid Rounds", slot.rounds, detail = SAME_AS_PENDING),
                SummaryRow("Network", "Algorand Mainnet"),
                SummaryRow("From", "Algo 0"),
            ),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
            lenslyShows = SAME_AMOUNT_HINT,
            replaces = slot.card,
            slotAttempts = slot.attempts,
        )
    }

    /** Scrolls the attempts list into view, as the frame's end render shows it. */
    private val toEnd: ComposeContentTestRule.() -> Unit = {
        // The clock runs so the scroll can run.
        mainClock.autoAdvance = true
        onNodeWithTag(SLOT_ATTEMPTS_TAG).performScrollTo()
        waitForIdle()
    }

    @Test
    fun algorandSlotReview() = compose.lumioSnapshot("algorand_slot_review") { review() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun algorandSlotReviewLight() = compose.lumioSnapshot("algorand_slot_review_light") { review() }

    @Test
    fun algorandSlotReviewNarrowFont13() = compose.lumioSnapshot("algorand_slot_review_360_font_1_3", frame = NARROW, fontScale = 1.3f) { review() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun algorandSlotReviewNarrowFont13Light() =
        compose.lumioSnapshot("algorand_slot_review_360_font_1_3_light", frame = NARROW, fontScale = 1.3f) { review() }

    @Test
    fun algorandSlotReviewEnd() = compose.lumioSnapshot("algorand_slot_review_end", beforeCapture = toEnd) { review() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun algorandSlotReviewEndLight() = compose.lumioSnapshot("algorand_slot_review_end_light", beforeCapture = toEnd) { review() }

    @Test
    fun algorandSlotReviewEndNarrowFont13() =
        compose.lumioSnapshot("algorand_slot_review_end_360_font_1_3", beforeCapture = toEnd, frame = NARROW, fontScale = 1.3f) { review() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun algorandSlotReviewEndNarrowFont13Light() =
        compose.lumioSnapshot("algorand_slot_review_end_360_font_1_3_light", beforeCapture = toEnd, frame = NARROW, fontScale = 1.3f) { review() }

    private companion object {
        val NARROW = DpSize(360.dp, 740.dp)
    }
}
