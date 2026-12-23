package app.lensly.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.airvault.chains.bitcoin.signer.tenthsText
import app.lensly.app.sign.BitcoinRecordFacts
import app.lensly.app.sign.ReviewKind
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.ui.components.groupAddress
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LumenTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val BITCOIN_AMOUNT = "0.00030000 BTC"

/** The History screen: its empty state, its days and rows, and the sheet that opens every fact of a record. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class WalletHistoryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(records: List<ReviewRecord>) {
        compose.setContent {
            LumenTheme {
                WalletHistoryScreen(
                    walletName = "Seed wallet",
                    records = records,
                    networks = sampleNetworks,
                    onBack = {},
                )
            }
        }
    }

    /** The day heading of [atMs], as the screen writes it: the date in the default locale, in capitals. */
    private fun dayHeading(atMs: Long): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .format(Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()))
            .uppercase()

    @Test
    fun anEmptyHistorySaysWhatWillBeListedHere() {
        show(emptyList())

        compose.onNodeWithText("No Reviews Yet").assertIsDisplayed()
    }

    @Test
    fun theRecordsAreListedUnderTheirDaysNewestFirst() {
        val records = sampleHistory()
        show(records)

        compose.onNodeWithText(dayHeading(records.first().atMs)).assertIsDisplayed()
        compose.onNodeWithText(dayHeading(records.last().atMs)).assertIsDisplayed()
        compose.onNodeWithText("transfer").assertIsDisplayed()
        compose.onNodeWithText("Unknown Contract Call").assertIsDisplayed()
        compose.onNodeWithText("Sign Message").assertIsDisplayed()
        compose.onNodeWithText("1.5 USDC").assertIsDisplayed()
    }

    @Test
    fun aTapOpensEveryRecordedFactWithEveryAddressInFull() {
        show(sampleHistory())

        compose.onNodeWithText("transfer").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Signed").assertIsDisplayed()
        compose.onNodeWithText("Monad Testnet").assertIsDisplayed()
        compose.onNodeWithText(groupAddress(SAMPLE_ACCOUNT)).assertIsDisplayed()
        compose.onAllNodesWithText(groupAddress(SAMPLE_RECIPIENT)).onFirst().assertIsDisplayed()
        compose.onNodeWithText("Sign Data Hash (SHA-256)").performScrollTo().assertIsDisplayed()
    }
    /**
     * The history prints a Bitcoin record's fee rate with the review's own tenths text, so it is never below the rate the review
     * showed, even far above 2^53 tenths.
     */
    @Test
    fun theFeeRateIsTheReviewsText() {
        val cases = listOf(
            123L to "12.3 sat/vB",
            (1L shl 53) + 1 to "900719925474099.3 sat/vB",
            Long.MAX_VALUE to "922337203685477580.7 sat/vB",
        )
        var tenths by mutableLongStateOf(cases.first().first)
        compose.setContent {
            LumenTheme {
                key(tenths) {
                    WalletHistoryScreen(
                        walletName = "Seed wallet",
                        records = listOf(bitcoinRecord(tenths)),
                        networks = sampleNetworks,
                        onBack = {},
                    )
                }
            }
        }

        cases.forEach { (rate, shown) ->
            compose.runOnIdle { tenths = rate }
            compose.onNodeWithText(BITCOIN_AMOUNT).performClick()
            compose.waitForIdle()

            compose.onNodeWithText(shown).performScrollTo().assertIsDisplayed()
            assertEquals(shown, "${tenthsText(rate)} sat/vB")
        }
    }

    /**
     * A refused or cancelled request moved nothing, so History shows no amount for it (#3536): not at the end of its row, and no Amount fact in
     * its sheet. A Bitcoin record keeps the sum of the outputs it was asked to send whatever its outcome, so it is the record that tests this.
     */
    @Test
    fun aRequestThatWasNotSignedShowsNoAmount() {
        val refusal = "The vault could not be read."
        show(
            listOf(
                bitcoinRecord(123L, ReviewOutcome.REFUSED, refusal = refusal),
                bitcoinRecord(123L, ReviewOutcome.CANCELLED).copy(atMs = 1_699_999_000_000L),
            ),
        )

        compose.onAllNodesWithText(BITCOIN_AMOUNT).assertCountEquals(0)
        compose.onAllNodesWithText(refusal).onFirst().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Refused").assertIsDisplayed()
        compose.onAllNodesWithText("Amount").assertCountEquals(0)
        compose.onAllNodesWithText(BITCOIN_AMOUNT).assertCountEquals(0)
    }

    @Test
    fun aHistoryRowNamesItsNetworkForScreenReaders() {
        compose.setContent {
            LenslyClearTheme {
                HistoryRow(record = bitcoinRecord(123L), networks = emptyList(), onClick = {})
            }
        }

        compose.onNodeWithContentDescription("Bitcoin Testnet4", substring = true).assertExists()
    }

    private fun bitcoinRecord(tenths: Long, outcome: ReviewOutcome = ReviewOutcome.SIGNED, refusal: String? = null) = ReviewRecord(
        atMs = 1_700_000_000_000L,
        outcome = outcome,
        kind = ReviewKind.BITCOIN_TRANSACTION,
        networkName = "Bitcoin Testnet4",
        accountIndex = 0,
        address = null,
        function = null,
        to = null,
        amount = BITCOIN_AMOUNT,
        tokenContract = null,
        fee = emptyList(),
        params = emptyList(),
        origin = null,
        refusal = refusal,
        dataHash = "cd".repeat(32),
        bitcoin = BitcoinRecordFacts(
            scriptType = "Native Segwit P2WPKH",
            accountAddress = "tb1qaccount",
            outputs = emptyList(),
            feeSats = 10_000L,
            feeRateTenths = tenths,
            notices = emptyList(),
        ),
    )
}
