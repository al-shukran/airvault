package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import app.lumio.evm.EvmAdvancedFields
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.app.isolated
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirType
import androidx.compose.ui.test.SemanticsMatcher
import app.lensly.core.wallet.AccountAddresses
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.core.wallet.HdWallet
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendPreparation
import app.lumio.EvmAmountFee
import app.lumio.EvmFeeSheet
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStore
import app.lumio.transactions.evmNetwork
import app.lumio.pair.PairFixtures
import app.lumio.send.cancel.EvmFee
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The fee stops of the EVM send: Slow halves the suggested priority fee and Fast doubles it, and the fee cap moves by the same amount, so the stop
 * reads back from the fields it sets.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class NetworkFeeSheetTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val chain = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")

    /** A suggested send with a fee cap of 100 gwei and a priority fee of 2 gwei, a pending count of 7 and a confirmed count of 5. */
    private val suggested = PreparedSend(
        chain = chain,
        index = 0,
        from = AccountAddresses.addressAt(HdWallet(PairFixtures.seed).accountXpub(), 0),
        to = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
        valueWei = BigInteger.TEN.pow(16),
        nonce = 7,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = gwei(100),
        maxPriorityFeePerGas = gwei(2),
        balanceWei = BigInteger.TEN.pow(18),
        confirmedNonce = 5,
    )

    @Test
    fun normalIsTheSuggestedFeesAsTheSheetShowsThem() {
        val fields = fieldsFor(suggested, FeeStop.Normal)

        assertEquals(EvmAdvanced.fieldsOf(suggested), fields)
    }

    @Test
    fun slowHalvesThePriorityFeeAndLowersTheCapByTheSameAmount() {
        val fields = fieldsFor(suggested, FeeStop.Slow)

        assertEquals("99", fields.maxFeeGwei)
        assertEquals("1", fields.maxPriorityGwei)
    }

    @Test
    fun fastDoublesThePriorityFeeAndRaisesTheCapByTheSameAmount() {
        val fields = fieldsFor(suggested, FeeStop.Fast)

        assertEquals("102", fields.maxFeeGwei)
        assertEquals("4", fields.maxPriorityGwei)
    }

    @Test
    fun eachStopReadsBackFromItsFields() {
        FeeStop.entries.forEach { stop ->
            assertEquals(stop, stopOf(suggested, fieldsFor(suggested, stop)))
        }
    }

    /**
     * #2805 T5 (Decision 2026-12-10): a stop is offered only when its fee cap and its priority fee each meet the replacement minimum. Slow is 99 gwei
     * (priority fee 1 gwei), Normal 100 (2) and Fast 102 (4); each minimum below leaves out Slow by one field alone, then both stops below Fast.
     */
    @Test
    fun onlyStopsWhoseFeeCapAndPriorityFeeEachMeetTheMinimumAreOffered() {
        fun wei(gwei: String) = java.math.BigDecimal(gwei).movePointRight(9).toBigIntegerExact()

        assertEquals(FeeStop.entries, offeredStops(suggested, null))
        assertEquals(listOf(FeeStop.Normal, FeeStop.Fast), offeredStops(suggested, EvmFee(wei("99.5"), wei("0.5"))))
        assertEquals(listOf(FeeStop.Normal, FeeStop.Fast), offeredStops(suggested, EvmFee(wei("1"), wei("1.5"))))
        assertEquals(listOf(FeeStop.Slow, FeeStop.Normal, FeeStop.Fast), offeredStops(suggested, EvmFee(wei("99"), wei("1"))))
        assertEquals(listOf(FeeStop.Fast), offeredStops(suggested, EvmFee(wei("100.000000001"), wei("2"))))
    }

    @Test
    fun aValueBetweenTheStopsReadsAsTheNearestOne() {
        val nearSlow = EvmAdvanced.fieldsOf(suggested).copy(maxPriorityGwei = "1.2")
        val nearFast = EvmAdvanced.fieldsOf(suggested).copy(maxPriorityGwei = "3.5")

        assertEquals(FeeStop.Slow, stopOf(suggested, nearSlow))
        assertEquals(FeeStop.Fast, stopOf(suggested, nearFast))
    }

    @Test
    fun aPriorityFeeThatIsNotANumberReadsAsNormal() {
        val typing = EvmAdvanced.fieldsOf(suggested).copy(maxPriorityGwei = "2.")

        assertEquals(FeeStop.Normal, stopOf(suggested, typing))
    }

    /** Advanced shows the gas limit, above the fee cap, whether or not the gas was estimated; with an estimate there is no no-estimate note. */
    @Test
    fun advancedShowsTheGasLimitField() {
        showSheet()

        val gasLimit = compose.onNodeWithText("Gas Limit").fetchSemanticsNode()
        val maxFee = compose.onNodeWithText("Max Fee per Gas").fetchSemanticsNode()
        assertTrue(gasLimit.positionInRoot.y < maxFee.positionInRoot.y)
        compose.onNode(hasSetTextAction() and hasText("21000")).assertExists()
        compose.onNodeWithText(NO_ESTIMATE_SHEET_NOTE).assertDoesNotExist()
    }

    @Test
    fun movingTheSliderKeepsTheGasLimit() {
        showSheet()
        compose.onNode(hasSetTextAction() and hasText("21000")).performTextReplacement("90000")

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }

        compose.onNode(hasSetTextAction() and hasText("4")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("90000")).assertExists()
        assertEquals("90000", fieldsFor(suggested, FeeStop.Fast, EvmAdvanced.fieldsOf(suggested).copy(gasLimit = "90000")).gasLimit)
    }

    /** Advanced opens with the Nonce field first, above the gas limit and the fees, prefilled with the pending count; the title names both. */
    @Test
    fun advancedShowsTheNonceFieldFirst() {
        showSheet()

        compose.onNodeWithText("Fee and Nonce").assertExists()
        compose.onNodeWithText("Network Fee").assertDoesNotExist()
        val nonce = compose.onNodeWithText("Nonce").fetchSemanticsNode().positionInRoot.y
        val gasLimit = compose.onNodeWithText("Gas Limit").fetchSemanticsNode().positionInRoot.y
        val maxFee = compose.onNodeWithText("Max Fee per Gas").fetchSemanticsNode().positionInRoot.y
        val priority = compose.onNodeWithText("Priority Fee").fetchSemanticsNode().positionInRoot.y
        assertTrue(nonce < gasLimit && gasLimit < maxFee && maxFee < priority)
        compose.onNode(hasSetTextAction() and hasText("7")).assertExists()
    }

    @Test
    fun movingTheSliderKeepsTheTypedNonce() {
        showSheet()
        compose.onNode(hasSetTextAction() and hasText("7")).performTextReplacement("9")

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }

        compose.onNode(hasSetTextAction() and hasText("1")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("9")).assertExists()
        // The warning of the typed nonce shows where the sheet shows its fee warnings.
        compose.onNodeWithText("Nonces 7 to 8 are not used yet. This send can wait until they are.").assertExists()
        val typed: EvmAdvancedFields = EvmAdvanced.fieldsOf(suggested).copy(nonce = "9")
        assertEquals("9", fieldsFor(suggested, FeeStop.Fast, typed).nonce)
    }

    /** #4228: the nonce warning's "!" mark is decorative, so TalkBack speaks the warning alone. */
    @Test
    fun theNonceWarningSpeaksNoExclamationMark() {
        showSheet(inUse = inUse)
        compose.onNode(hasSetTextAction() and hasText("7")).performTextReplacement("9")

        compose.onNodeWithText("Nonces 7 to 8 are not used yet. This send can wait until they are.").assertExists()
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun aRefusedNonceIsDroppedWhenTheSheetCloses() {
        val applied = mutableListOf<PreparedSend>()
        var closed = false
        showSheet(onApply = { applied += it }, onClose = { closed = true })
        compose.onNode(hasSetTextAction() and hasText("7")).performTextReplacement("4")

        compose.onNodeWithText("Nonce 4 is already used by a confirmed transaction. Use 5 or more.").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertTrue(closed)
        assertEquals(emptyList<PreparedSend>(), applied)
    }

    /** The approved frame us-sheet-eth starts the sheet 112 dp below the screen's top, runs it to the bottom, and sets the title 26 dp below its top edge. */
    @Test
    fun theSheetSpansFromTheFramesTopToTheBottom() {
        showSheet()
        compose.waitForIdle()

        val sheet = compose.onNodeWithTag("clearAirSheet").getUnclippedBoundsInRoot()
        assertEquals(112f, sheet.top.value, 0.5f)
        assertEquals(740f, sheet.bottom.value, 0.5f)
        val title = compose.onNodeWithText("Fee and Nonce").getUnclippedBoundsInRoot()
        assertEquals(sheet.top.value + 26f, title.top.value, 0.5f)
    }

    /** Two pending sends of the account, at nonces 6 and 5, as the route lists them: highest first. */
    private val inUse = NoncesInUse(
        account = "PulsarNova #5",
        address = OWN,
        pending = listOf(PendingNonce(6, "0.01 MON to Bob · sent 14:02 · max fee 2.4 gwei"), PendingNonce(5, "sent 13:40")),
    )

    /**
     * #2988: with pending sends, Advanced lists the nonces in use under the Nonce field, as the frame us-sheet-eth draws it: the eyebrow, Next Nonce (the
     * pending count), then each pending send, highest nonce first, above the gas limit. The row of the nonce in the field is selected.
     */
    @Test
    fun theNoncesInUseListTheNextNonceThenEachPendingSendWithTheFieldsNonceSelected() {
        showSheet(inUse = inUse)

        val field = compose.onNodeWithText("Nonce").fetchSemanticsNode().positionInRoot.y
        val eyebrow = compose.onNodeWithText(IN_USE_TITLE).fetchSemanticsNode().positionInRoot.y
        val next = compose.onNodeWithText(nextNonceTitle(7)).fetchSemanticsNode().positionInRoot.y
        val six = compose.onNodeWithText(pendingNonceTitle(6)).fetchSemanticsNode().positionInRoot.y
        val five = compose.onNodeWithText(pendingNonceTitle(5)).fetchSemanticsNode().positionInRoot.y
        val gasLimit = compose.onNodeWithText("Gas Limit").fetchSemanticsNode().positionInRoot.y
        assertTrue(field < eyebrow && eyebrow < next && next < six && six < five && five < gasLimit)
        assertEquals("Next Nonce · 7", nextNonceTitle(7))
        assertEquals("Nonce 6 · Your Pending Send", pendingNonceTitle(6))
        compose.onNodeWithText(NEXT_NONCE_LINE).assertExists()
        compose.onNodeWithText("Does not replace anything").assertExists()
        compose.onNodeWithText("0.01 MON to Bob · sent 14:02 · max fee 2.4 gwei").assertExists()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(IN_USE_TITLE, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val title = layouts.single().layoutInput.text
        val start = title.text.indexOf(groupAddress(OWN))
        assertEquals(ClearAirType.address.fontFamily, title.spanStyles.lastOrNull { it.start <= start && it.end > start }?.item?.fontFamily)
        compose.onNodeWithText(nextNonceTitle(7)).assertIsSelected()
        compose.onNodeWithText(pendingNonceTitle(6)).assertIsNotSelected()
        compose.onNodeWithText(pendingNonceTitle(5)).assertIsNotSelected()
    }

    /**
     * A tap on a pending send's row puts its nonce in the field and selects the row; the pending warning then shows once, under the list, and the send
     * the sheet applies carries that nonce.
     */
    @Test
    fun aTapOnAPendingSendsRowPutsItsNonceInTheFieldAndTheWarningUnderTheList() {
        val applied = mutableListOf<PreparedSend>()
        showSheet(inUse = inUse, onApply = { applied += it })

        compose.onNodeWithText(pendingNonceTitle(6)).performClick()

        compose.onNode(hasSetTextAction() and hasText("6")).assertExists()
        compose.onNodeWithText(pendingNonceTitle(6)).assertIsSelected()
        compose.onNodeWithText(nextNonceTitle(7)).assertIsNotSelected()
        val warning = "Nonce 6 belongs to a transaction that is still pending. This send can replace it if it pays a higher fee."
        compose.onAllNodesWithText(warning).assertCountEquals(1)
        val five = compose.onNodeWithText(pendingNonceTitle(5)).fetchSemanticsNode().positionInRoot.y
        val shown = compose.onNodeWithText(warning).fetchSemanticsNode().positionInRoot.y
        val gasLimit = compose.onNodeWithText("Gas Limit").fetchSemanticsNode().positionInRoot.y
        assertTrue(five < shown && shown < gasLimit)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf(6L), applied.map { it.nonce })
    }

    /**
     * Advanced closed after a pending send's nonce was picked: the list is not drawn, so the nonce's warning shows once with the fee warnings and is not
     * lost with the list.
     */
    @Test
    fun withAdvancedClosedThePickedPendingNonceStillWarnsOnce() {
        showSheet(inUse = inUse)
        compose.onNodeWithText(pendingNonceTitle(6)).performClick()

        compose.onNodeWithText("Advanced").performClick()

        compose.onNodeWithText(IN_USE_TITLE).assertDoesNotExist()
        compose.onNodeWithText(pendingNonceTitle(6)).assertDoesNotExist()
        val warning = "Nonce 6 belongs to a transaction that is still pending. This send can replace it if it pays a higher fee."
        compose.onAllNodesWithText(warning).assertCountEquals(1)
    }

    /** With no pending send of the account the sheet lists no nonces in use: the Nonce field alone, as before. */
    @Test
    fun withNoPendingSendTheSheetListsNoNoncesInUse() {
        showSheet(inUse = NoncesInUse("PulsarNova #5", OWN, emptyList()))

        compose.onNodeWithText(IN_USE_TITLE).assertDoesNotExist()
        compose.onNodeWithText(nextNonceTitle(7)).assertDoesNotExist()
        compose.onNodeWithText("Nonce").assertExists()
    }

    /**
     * #3220 (Decision 2026-12-10): with the nonce of a pending send in the field, the sheet takes that nonce's replacement minimum, 101.1 gwei (priority
     * fee 2.2 gwei), as the cancel's sheet does: the suggested 100 gwei (2 gwei) is refused under each field, only Fast (102, 4) is offered, and a closed
     * sheet applies nothing. Back on the next nonce, which replaces nothing, the fees pass and every stop is offered again.
     */
    @Test
    fun aSendInThePendingNonceRefusesAFeeBelowItsReplacementMinimum() {
        val applied = mutableListOf<PreparedSend>()
        val least = mapOf(6L to EvmFee(gwei(101) + BigInteger.valueOf(100_000_000L), BigInteger.valueOf(2_200_000_000L)))
        showSheet(inUse = inUse, onApply = { applied += it }, least = least::get)

        compose.onNodeWithText(pendingNonceTitle(6)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Must be at least 101.1 gwei to replace your pending send.").assertExists()
        compose.onNodeWithText("Must be at least 2.2 gwei to replace your pending send.").assertExists()
        compose.onAllNodesWithText("Slow").assertCountEquals(0)
        compose.onAllNodesWithText("Normal").assertCountEquals(0)
        compose.onNodeWithText("Fast").assertExists()

        compose.onNodeWithText(nextNonceTitle(7)).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Must be at least 101.1 gwei to replace your pending send.").assertCountEquals(0)
        compose.onNodeWithText("Slow").assertExists()

        compose.onNodeWithText(pendingNonceTitle(6)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Must be at least 101.1 gwei to replace your pending send.").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), applied.map { "${it.nonce} ${it.maxFeePerGas} ${it.maxPriorityFeePerGas}" })
    }

    /**
     * #3220 through the sheet the send route opens: [EvmFeeSheet] takes the minimum from the stored attempts, with no lambda to pass or drop. An attempt
     * Lumio stored at nonce 9, queued above the pending count 7, at 92 gwei (priority fee 2 gwei) sets 101.2 and 2.2 gwei (Decision 2026-12-10). With 9 in
     * the Nonce field the suggested 100 gwei (2 gwei) is refused under each field, and a closed sheet leaves the send as prepared.
     */
    @Test
    fun theSendRouteSheetRefusesAFeeBelowTheMinimumOfAStoredAttemptAtTheTypedNonce() {
        val queued = SendAttempt(
            index = 0,
            kind = AttemptKind.SEND,
            txid = "0x9",
            plannedFee = BigInteger.ONE,
            sentAtMs = 1_796_652_120_000L,
            status = AttemptStatus.PENDING,
            chain = TxStore.networkKey(evmNetwork(chain)),
            slot = AttemptSlot.Evm(9),
            maxFeePerGas = gwei(92),
            feeDetail = AttemptFeeDetail.Evm(gwei(2), BigInteger.valueOf(21_000), legacy = false),
        )
        val fee = EvmAmountFee()
        fee.onPrepared(SendPreparation.Ready(suggested))
        fee.sheetOpen = true
        compose.setContent { ClearAirTheme { EvmFeeSheet(fee = fee, timing = "Arrives in about 1 second", attempts = listOf(queued)) } }

        compose.onNodeWithText("Advanced").performClick()
        compose.onNode(hasSetTextAction() and hasText("7")).performTextReplacement("9")
        compose.waitForIdle()
        compose.onNodeWithText("Must be at least 101.2 gwei to replace your pending send.").assertExists()
        compose.onNodeWithText("Must be at least 2.2 gwei to replace your pending send.").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertEquals(suggested, fee.edited)
    }

    /** Advanced names its fields once when it opens, and no live region surrounds a field, so typing announces only the field (#4127, #4195). */
    @Test
    fun advancedAnnouncesItsFieldNamesWithNoLiveRegionAroundThem() {
        showSheet(initiallyAdvanced = false)
        compose.onNodeWithText("Advanced").performClick()
        val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val announced = isPolite and hasContentDescription("Nonce, Gas Limit, Max Fee per Gas, Priority Fee")
        compose.onNode(announced, useUnmergedTree = true).assertExists()
        compose.onNode(hasSetTextAction() and hasText("7")).performTextReplacement("9")
        compose.onNode(announced, useUnmergedTree = true).assertExists()
        compose.onAllNodes(isPolite and (hasSetTextAction() or hasAnyDescendant(hasSetTextAction())), useUnmergedTree = true).assertCountEquals(0)
    }

    /** #4245 and #4237: the Advanced announcement exists only while Advanced is open, at least 1 dp in both dimensions, and the row reads Collapsed or Expanded. */
    @Test
    fun advancedIsCollapsedUntilOpenedAndItsAnnouncementExistsOnlyWhileOpen() {
        showSheet(initiallyAdvanced = false)
        val announced = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and hasContentDescription("Nonce, Gas Limit, Max Fee per Gas, Priority Fee")
        compose.onNodeWithText("Advanced").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        compose.onAllNodes(announced, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("Advanced").performClick()
        compose.onNodeWithText("Advanced").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        compose.onNode(announced, useUnmergedTree = true).assertExists()
        val dp = compose.activity.resources.displayMetrics.density
        val size = compose.onNode(announced, useUnmergedTree = true).fetchSemanticsNode().size
        assertTrue("the announcement is ${size.width} x ${size.height} px, under 1 dp", size.width >= dp && size.height >= dp)
        compose.onNodeWithText("Advanced").performClick()
        compose.onAllNodes(announced, useUnmergedTree = true).assertCountEquals(0)
    }

    private fun showSheet(onApply: (PreparedSend) -> Unit = {}, onClose: () -> Unit = {}, inUse: NoncesInUse? = null, least: (Long) -> EvmFee? = { null }, initiallyAdvanced: Boolean = true) {
        compose.setContent {
            ClearAirTheme {
                SendFeeSheet(visible = true, suggested = suggested, current = suggested, timing = "Arrives in about 1 second", initiallyAdvanced = initiallyAdvanced, inUse = inUse, least = least, onApply = onApply, onClose = onClose)
            }
        }
    }

    private fun gwei(value: Long): BigInteger = BigInteger.valueOf(value).multiply(BigInteger.TEN.pow(9))

    private companion object {
        const val OWN = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"

        /** The eyebrow of the nonces in use: the account and its address, in capitals but for the address, which keeps its case. */
        val IN_USE_TITLE = "NONCE IN USE AT ${isolated("PULSARNOVA #5")} (${groupAddress(OWN)})"
    }
}
