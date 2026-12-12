package app.lensly.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.addressKeyOf
import app.lensly.app.lookalikeWarningText
import app.lensly.ui.qr.ScanFrame
import app.lensly.ui.settings.AddressBookField
import app.lensly.ui.settings.AddressBookFormScreen
import app.lensly.ui.settings.AddressBookScreen
import app.lensly.ui.theme.LenslyClearTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val CLEAR_THEME: @Composable (@Composable () -> Unit) -> Unit = { LenslyClearTheme(content = it) }

/** The stress frame of the approved designs: a 360 by 800 dp phone at 200% text. */
private val STRESS_FRAME = DpSize(360.dp, 800.dp)

private const val CAROL_ADDRESS = "0x52908400098527886E0F7030069857D2E4169EE7"

private val listEntries = listOf(
    AddressBookEntry("entry-1", "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", "Alice", "Exchange deposit"),
    AddressBookEntry("entry-2", "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", "Bob", null),
    AddressBookEntry("entry-3", CAROL_ADDRESS, "Carol", "Cold storage"),
)

/** The Address Book entry of the review's recipient, for the To row's Address Name and Address Label. */
private val recipientEntry = AddressBookEntry("entry-recipient", SAMPLE_TO, "Exchange deposit", "Coinbase")

/** A saved entry whose address has the same first and last 4 characters as [SAMPLE_TO], so an unsaved recipient looks like it. */
private val lookalikeEntry = AddressBookEntry("entry-lookalike", "0x9f8f3b21c44d09ae7f1c55d2a8b6e4917d0579a2", "Exchange deposit", null)

/** The device account of the review's recipient, for the To row's Internal Account cue. */
private val recipientAccount = InternalAccount(displayName = "Savings", autoName = "Main wallet 1", label = "Cold storage")

/** The notes of the sample review's recipient, keyed by its address, or none when [notes] is null. Each To row case is one of these. */
private fun notesOfRecipient(notes: AddressNotes?): Map<String, AddressNotes> =
    if (notes == null) emptyMap() else mapOf(addressKeyOf(SAMPLE_TO) to notes)

/** The frames a scroll gets to settle before the capture, as the sign review screenshots give it. */
private const val SETTLE_FRAMES = 6

/**
 * Scrolls the review until the first row named [label] is on screen. The clock runs while the scroll does, as the sign review
 * screenshots do, then it stops and the frames settle. Without the running clock the scroll never completes.
 */
private fun scrollReviewTo(label: String): ComposeContentTestRule.() -> Unit = {
    mainClock.autoAdvance = true
    onAllNodesWithText(label, ignoreCase = true).onFirst().performScrollTo()
    waitForIdle()
    mainClock.autoAdvance = false
    repeat(SETTLE_FRAMES) {
        waitForIdle()
        mainClock.advanceTimeByFrame()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddressBookScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun addressBookList() = compose.snapshot("address_book_list", theme = CLEAR_THEME) { ListSnapshot() }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun addressBookListNight() = compose.snapshot("address_book_list_night", theme = CLEAR_THEME) { ListSnapshot() }

    @Test
    fun addressBookFormAdd() = compose.snapshot("address_book_form_add", theme = CLEAR_THEME) { FormAddSnapshot() }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun addressBookFormAddNight() = compose.snapshot("address_book_form_add_night", theme = CLEAR_THEME) { FormAddSnapshot() }

    @Test
    fun addressBookFormEdit() = compose.snapshot("address_book_form_edit", theme = CLEAR_THEME) { FormEditSnapshot() }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun addressBookFormEditNight() = compose.snapshot("address_book_form_edit_night", theme = CLEAR_THEME) { FormEditSnapshot() }

    // AB-3, Add by Scanning (#3511): the camera viewport is black, as the approved frame draws it.
    @Test
    fun addressBookScan() = compose.snapshot("address_book_scan", theme = CLEAR_THEME) { ScanSnapshot() }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun addressBookScanNight() = compose.snapshot("address_book_scan_night", theme = CLEAR_THEME) { ScanSnapshot() }

    // The same screens on a 360 dp phone at 200% text (#3520).
    @Test
    fun addressBookListAtLargeText() = compose.snapshot(
        "address_book_list_stress", theme = CLEAR_THEME, frame = STRESS_FRAME, fontScale = 2f, density = 2f,
    ) { ListSnapshot() }

    @Test
    fun addressBookFormAddAtLargeText() = compose.snapshot(
        // The focused Label field scrolls into view, as in the app, once the clock has run.
        "address_book_form_add_stress", settleMs = 600L, theme = CLEAR_THEME, frame = STRESS_FRAME, fontScale = 2f, density = 2f,
    ) { FormAddSnapshot() }

    @Test
    fun addressBookFormEditAtLargeText() = compose.snapshot(
        "address_book_form_edit_stress", theme = CLEAR_THEME, frame = STRESS_FRAME, fontScale = 2f, density = 2f,
    ) { FormEditSnapshot() }

    @Test
    fun addressBookScanAtLargeText() = compose.snapshot(
        "address_book_scan_stress", theme = CLEAR_THEME, frame = STRESS_FRAME, fontScale = 2f, density = 2f,
    ) { ScanSnapshot() }

    @Composable
    private fun ScanSnapshot() {
        ScanFrame(
            title = "Add by Scanning",
            progress = null,
            statusText = "Hold the camera over the code that Lumio shows.",
            onCancel = {},
            viewport = { modifier -> Box(modifier) },
        )
    }

    @Composable
    private fun ListSnapshot() {
        AddressBookScreen(entries = listEntries, onOpen = {}, onAdd = {}, onScan = {}, onBack = {})
    }

    @Composable
    private fun FormAddSnapshot() {
        AddressBookFormScreen(
            title = "Add Address",
            address = CAROL_ADDRESS,
            name = "Carol",
            group = "",
            label = "",
            notes = "",
            focused = AddressBookField.LABEL,
            onFocus = {},
            onKey = {},
            onBackspace = {},
            onSave = {},
            onBack = {},
        )
    }

    @Composable
    private fun FormEditSnapshot() {
        AddressBookFormScreen(
            title = "Edit Address",
            address = CAROL_ADDRESS,
            name = "Carol",
            group = "Cold",
            label = "Cold storage",
            notes = "Hardware wallet, seed kept offline",
            focused = null,
            addressFixed = true,
            onFocus = {},
            onKey = {},
            onBackspace = {},
            onSave = {},
            onBack = {},
            onDelete = {},
        )
    }

    @Test
    fun reviewToNoNotes() = compose.snapshot("tx_review_to_none") {
        EvmReviewScreen(review = sampleNativeReview)
    }

    // The notes sit under the To row, so each capture scrolls to the last row of its To block first.
    @Test
    fun reviewToAddressBookEntry() = compose.snapshot("tx_review_to_book", beforeCapture = scrollReviewTo(recipientEntry.label.orEmpty())) {
        EvmReviewScreen(review = sampleNativeReview, notes = notesOfRecipient(AddressNotes(internal = null, entry = recipientEntry)))
    }

    // SIGN-5, the lookalike warning (#3514): an unsaved recipient that shares the ends of a saved entry.
    @Test
    fun reviewToLookalike() = compose.snapshot("tx_review_lookalike", beforeCapture = scrollReviewTo("Amount")) {
        EvmReviewScreen(review = sampleNativeReview, notes = notesOfRecipient(AddressNotes(internal = null, entry = null, lookalike = lookalikeEntry)))
    }

    @Test
    fun reviewToInternalAccount() = compose.snapshot(
        "tx_review_to_internal",
        beforeCapture = scrollReviewTo("Your account · Savings · ${recipientAccount.label}"),
    ) {
        EvmReviewScreen(review = sampleNativeReview, notes = notesOfRecipient(AddressNotes(internal = recipientAccount, entry = null)))
    }

    @Test
    fun reviewToInternalAccountAndEntry() = compose.snapshot("tx_review_to_both", beforeCapture = scrollReviewTo(recipientEntry.label.orEmpty())) {
        EvmReviewScreen(
            review = sampleNativeReview,
            notes = notesOfRecipient(AddressNotes(internal = recipientAccount, entry = recipientEntry)),
        )
    }
}
