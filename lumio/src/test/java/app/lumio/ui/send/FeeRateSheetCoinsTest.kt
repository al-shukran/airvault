package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Coins section of the Bitcoin Network Fee sheet (#2811): with a pending send whose coins this send may spend, the sheet offers New Coins (picked at
 * first) or the Coins of Your Pending Send. Picking the pending send's coins raises the Fee Rate to the least rate that replaces it, never lowers it, and the
 * choice is applied when the sheet closes. With no such send, the sheet has no Coins section.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1400dp-port-420dpi")
class FeeRateSheetCoinsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val line = "0.73 BTC to bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh · sent 14:02 · fee 3 sat/vB"
    private val applied = mutableListOf<String>()
    private val replaced = mutableListOf<Boolean>()

    private fun show(pending: PendingCoinsRow?, rate: Double = 3.0, replace: Boolean = false) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendFeeRateSheet(
                        visible = true,
                        suggestedRate = 9.0,
                        rate = rate,
                        networkFee = "0.00000627 BTC",
                        timing = "Usually 10–60 minutes for the first confirmation",
                        onApply = { applied += it },
                        onClose = {},
                        pending = pending,
                        replace = replace,
                        onReplace = { replaced += it },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun pick(title: String) {
        compose.onNodeWithText(title, useUnmergedTree = true).performScrollTo()
        compose.onNodeWithText(title).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun close() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun aPendingSendsCoinsShowTheCoinsSectionWithNewCoinsPicked() {
        show(PendingCoinsRow(AnnotatedString(line), minRate = 18.0))
        compose.onNodeWithText("COINS").assertExists()
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("New Coins").assertIsSelected()
        compose.onNodeWithText("Does not replace anything", substring = true).assertExists()
        compose.onNodeWithText("Coins of Your Pending Send").assertIsNotSelected()
        compose.onNodeWithText(line, substring = true).assertExists()
        compose.onNodeWithText("These coins belong to a send that is still pending. This send can replace it if it pays a higher fee.", substring = true)
            .assertExists()
    }

    @Test
    fun noPendingSendShowsNoCoinsSectionAndAppliesNoChoice() {
        show(null)
        compose.onAllNodesWithText("COINS").assertCountEquals(0)
        compose.onAllNodesWithText("New Coins").assertCountEquals(0)
        compose.onAllNodesWithText("Coins of Your Pending Send").assertCountEquals(0)
        compose.onAllNodesWithText("These coins belong", substring = true).assertCountEquals(0)
        close()
        assertEquals(listOf("3"), applied)
        assertEquals(emptyList<Boolean>(), replaced)
    }

    @Test
    fun pickingThePendingSendsCoinsRaisesTheRateToTheReplacementMinimumAndAppliesOnClose() {
        show(PendingCoinsRow(AnnotatedString(line), minRate = 18.0))
        pick("Coins of Your Pending Send")
        compose.onNodeWithText("Coins of Your Pending Send").assertIsSelected()
        compose.onNodeWithText("New Coins").assertIsNotSelected()
        compose.onNode(hasSetTextAction() and hasText("18")).assertExists()
        close()
        assertEquals(listOf("18"), applied)
        assertEquals(listOf(true), replaced)
    }

    @Test
    fun aRateAboveTheMinimumIsKeptWhenThePendingSendsCoinsArePicked() {
        show(PendingCoinsRow(AnnotatedString(line), minRate = 18.0))
        compose.onNode(hasSetTextAction() and hasText("3")).performTextReplacement("25")
        compose.waitForIdle()
        pick("Coins of Your Pending Send")
        compose.onNode(hasSetTextAction() and hasText("25")).assertExists()
        close()
        assertEquals(listOf("25"), applied)
        assertEquals(listOf(true), replaced)
    }

    @Test
    fun pickingNewCoinsAgainAppliesNoReplacement() {
        show(PendingCoinsRow(AnnotatedString(line), minRate = 18.0), rate = 18.0, replace = true)
        compose.onNodeWithText("Coins of Your Pending Send").assertIsSelected()
        pick("New Coins")
        compose.onNodeWithText("New Coins").assertIsSelected()
        close()
        assertEquals(listOf(false), replaced)
    }

    @Test
    fun aTypedRateBelowThePendingSendsMinimumIsRefusedAndNotAppliedWhileItsCoinsArePicked() {
        show(PendingCoinsRow(AnnotatedString(line), minRate = 18.0))
        pick("Coins of Your Pending Send")
        compose.onNode(hasSetTextAction() and hasText("18")).performTextReplacement("5")
        compose.waitForIdle()
        compose.onNodeWithText("Any whole number from 18 to 1,000").assertExists()
        compose.onNodeWithText("The fee rate must be from 18 to 1,000 sat/vB.").assertExists()
        close()
        // A refused rate applies nothing, the pick included, so the send is never planned to replace the pending send at a rate the sheet refused.
        assertEquals(emptyList<String>(), applied)
        assertEquals(emptyList<Boolean>(), replaced)
    }

    @Test
    fun aPendingSendWithNoReplacementRateKeepsTheRangeFromOne() {
        show(PendingCoinsRow(AnnotatedString(line), minRate = null))
        pick("Coins of Your Pending Send")
        compose.onNodeWithText("Any whole number from 1 to 1,000").assertExists()
        compose.onNode(hasSetTextAction() and hasText("3")).assertExists()
        close()
        assertEquals(listOf("3"), applied)
    }

    @Test
    fun aSliderStopBelowThePendingSendsMinimumIsRefusedAndNotAppliedWhileItsCoinsArePicked() {
        show(PendingCoinsRow(AnnotatedString(line), minRate = 18.0))
        pick("Coins of Your Pending Send")
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.waitForIdle()
        compose.onNodeWithText("The fee rate must be from 18 to 1,000 sat/vB.").assertExists()
        close()
        assertEquals(emptyList<String>(), applied)
        assertEquals(emptyList<Boolean>(), replaced)
    }

    @Test
    fun aSheetThatOpensWithThePendingCoinsPickedRaisesARateBelowTheMinimumToIt() {
        // The page's rate can be under the pending send's minimum while its coins are picked: the minimum rises when the send grows. The sheet then opens
        // at the minimum, as a pick does, and not at a rate it would refuse.
        show(PendingCoinsRow(AnnotatedString(line), minRate = 18.0), rate = 3.0, replace = true)
        compose.onNode(hasSetTextAction() and hasText("18")).assertExists()
        compose.onAllNodesWithText("The fee rate must be from", substring = true).assertCountEquals(0)
        close()
        assertEquals(listOf("18"), applied)
        assertEquals(listOf(true), replaced)
    }

    /** A rate typed with decimals is shown and applied as typed when the sheet opens again and closes with no edit, so the review's "You chose" names it (#1925). */
    @Test
    fun aDecimalRateIsAppliedUnchangedWhenTheSheetClosesWithNoEdit() {
        show(pending = null, rate = 12.35)
        compose.onNode(hasSetTextAction() and hasText("12.35")).assertExists()
        close()
        assertEquals(listOf("12.35"), applied)
    }
}
