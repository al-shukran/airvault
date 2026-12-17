package app.lumio.ui.market

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.airvault.chains.evm.signer.ContractCall
import app.airvault.core.model.AddressGroups
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.market.sign.approval.ApprovalDraft
import app.lumio.market.sign.approval.ApprovalFixture
import app.lumio.ui.kit.canonicalAddress
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The approval sheet and its amount choice: the default, the warnings, when "Done" is off, and what the buttons do. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class ApprovalSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val max = ContractCall.MAX_UINT256
    private val hundred = BigInteger.valueOf(100_000_000)
    private var shown = 0
    private var refused = 0

    private fun open(draft: ApprovalDraft) = compose.setContent {
        LumenTheme { ClearAirTheme { ApprovalSheet(draft, ApprovalFixture.facts(draft.approval), { shown++ }, { refused++ }) } }
    }

    private fun sees(text: String) = compose.onNodeWithText(text).assertExists()

    private fun seesNot(text: String) = compose.onNodeWithText(text, substring = true).assertDoesNotExist()

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()

    private fun type(text: String) = compose.onNodeWithTag(APPROVAL_AMOUNT_FIELD_TAG).performTextReplacement(text)

    private val unlimitedWarning = "Unlimited. This spender can move all your USDC, now and later."
    private val lowerWarning = "app.aave.com asked for Unlimited. With a lower amount, the next step on the site can fail."

    /** #4228: the host's initial in the disc and the warning's "!" are decorative, so TalkBack does not speak them. */
    @Test
    fun theHostInitialAndTheWarningMarkAreNotSpoken() {
        open(ApprovalFixture.draft(max))
        compose.onAllNodesWithText("!", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("A", useUnmergedTree = true).assertCountEquals(0)
        sees(unlimitedWarning)
        compose.onAllNodesWithText("Requested by app.aave.com", substring = true).onFirst().assertExists()
    }

    /** #4169: the account's whole address and the token's contract stand on the sheet, also for a token that has a name. */
    @Test
    fun theSheetShowsTheAccountAddressAndTheTokenContract() {
        val draft = ApprovalFixture.draft(max)
        open(draft)

        sees("Account Address")
        sees(AddressGroups.group(canonicalAddress(ApprovalFixture.ACCOUNT)))
        sees("Token Contract")
        sees(AddressGroups.group(canonicalAddress(draft.approval.tokenContract)))
    }

    @Test
    fun unlimitedStaysChosenWhenTheSiteAsksForIt() {
        val draft = ApprovalFixture.draft(max)
        open(draft)

        sees("Let a Contract Spend Your USDC?")
        sees(unlimitedWarning)
        seesNot("asked for")
        tap("Change")
        sees("How Much Can It Spend?")
        compose.onNodeWithText("Unlimited").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithText("Done").assertIsEnabled()
        tap("Done")

        sees(unlimitedWarning)
        assertEquals(max, draft.choice.amount)
    }

    @Test
    fun doneIsOffForEmptyZeroAndTooManyDecimals() {
        open(ApprovalFixture.draft(max))
        tap("Change")
        tap("Set an Amount")

        compose.onNodeWithText("Done").assertIsNotEnabled()
        for (bad in listOf("0", "0.000000", "1.0000001", "-1")) {
            type(bad)
            compose.onNodeWithText("Done").assertIsNotEnabled()
        }
        type("100")
        compose.onNodeWithText("Done").assertIsEnabled()
    }

    @Test
    fun aLowerAmountShowsTheSetAmountAndWhatTheSiteAskedFor() {
        val draft = ApprovalFixture.draft(max)
        open(draft)
        tap("Change")
        tap("Set an Amount")
        type("100")
        tap("Done")

        sees("This spender can move up to 100 USDC, now and later.")
        sees(lowerWarning)
        compose.onNodeWithTag(APPROVAL_AMOUNT_TAG, useUnmergedTree = true).assert(hasText("100 USDC"))
        assertEquals(hundred, draft.choice.amount)
        compose.onNodeWithText("Show to Lensly").performClick()
        assertEquals(1, shown)
    }

    @Test
    fun theSitesOwnNumberIsSetAndWarnedAsASetAmount() {
        open(ApprovalFixture.draft(hundred))

        sees("This spender can move up to 100 USDC, now and later.")
        seesNot("asked for")
        tap("Change")
        compose.onNodeWithTag(APPROVAL_AMOUNT_FIELD_TAG).assert(hasText("100"))
    }

    @Test
    fun goBackKeepsTheAmountAndRefuseEndsTheRequest() {
        val draft = ApprovalFixture.draft(max)
        open(draft)
        tap("Change")
        tap("Set an Amount")
        type("100")
        tap("Go Back")

        sees(unlimitedWarning)
        assertEquals(max, draft.choice.amount)
        tap("Refuse")
        assertEquals(1, refused)
        assertEquals(0, shown)
    }

    @Test
    fun aPermitShowsItsUseByAndWhatALowerAmountCanBreak() {
        val draft = ApprovalFixture.draft(max, permit = true)
        open(draft)

        sees("Use By")
        compose.onNodeWithText("Signing sends no transaction.", substring = true).performScrollTo().assertExists()
        tap("Change")
        tap("Set an Amount")
        type("100")
        tap("Done")
        sees("app.aave.com asked for Unlimited. With a lower amount, the site can refuse the signature, or the next step can fail.")
    }

    private fun spenderAndAmountAreOnTheFirstScreen(draft: ApprovalDraft) {
        open(draft)
        compose.onNodeWithText(AddressGroups.group(canonicalAddress(draft.approval.spender))).assertIsDisplayed()
        compose.onNodeWithText("Amount").assertIsDisplayed()
    }

    /** #4235: the whole Spender address and the Amount are on the first screen at 360 x 740 dp, in each approval state. */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theSpenderIsOnTheFirstScreenForASetAmount() = spenderAndAmountAreOnTheFirstScreen(ApprovalFixture.draft(hundred))

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theSpenderIsOnTheFirstScreenForUnlimited() = spenderAndAmountAreOnTheFirstScreen(ApprovalFixture.draft(max))

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theSpenderIsOnTheFirstScreenForAPermit() = spenderAndAmountAreOnTheFirstScreen(ApprovalFixture.draft(max, permit = true))

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theSpenderIsOnTheFirstScreenForAPermitWithALowerAmount() = spenderAndAmountAreOnTheFirstScreen(ApprovalFixture.draft(hundred, permit = true))

    /** #4235: the rows run Spender, Amount, Use By, the signing note, Account, and the note keeps 10 dp above Account. */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun theRowsOfAPermitRunSpenderAmountUseByNoteAccount() {
        val draft = ApprovalFixture.draft(max, permit = true)
        open(draft)
        fun bounds(m: androidx.compose.ui.test.SemanticsNodeInteraction) = m.fetchSemanticsNode().boundsInRoot
        val spender = bounds(compose.onNodeWithText(AddressGroups.group(canonicalAddress(draft.approval.spender))))
        val amount = bounds(compose.onNodeWithText("Amount"))
        val useBy = bounds(compose.onNodeWithText("Use By"))
        val note = bounds(compose.onNodeWithText("Signing sends no transaction.", substring = true))
        val account = bounds(compose.onNodeWithText("Account"))
        assertTrue(spender.bottom <= amount.top, "Spender above Amount")
        assertTrue(amount.bottom <= useBy.top, "Amount above Use By")
        assertTrue(useBy.bottom <= note.top, "Use By above the note")
        assertTrue(note.bottom <= account.top, "the note above Account")
        val tenDp = 10f * compose.density.density
        assertTrue(account.top - note.bottom >= tenDp, "the note keeps 10 dp above Account")
    }

    @Test
    fun theWarningsOfTheFeeTheNonceAndLenslysReviewAreOnTheSheet() {
        val others = listOf("The fee can be up to 0.1 ETH. That is 20% of your ETH balance.", "A known drainer.")
        open(ApprovalFixture.draft(max, otherWarnings = others))

        sees(unlimitedWarning)
        others.forEach(::sees)
    }

    @Test
    fun aPermitWithNoAmountHasNoChange() {
        open(ApprovalFixture.draft(max, permit = true, editable = false))

        sees(unlimitedWarning)
        compose.onNodeWithText("Change").assertDoesNotExist()
    }
}
