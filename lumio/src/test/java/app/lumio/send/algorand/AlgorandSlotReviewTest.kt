package app.lumio.send.algorand

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import app.lensly.app.isolated
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.send.sendHeading
import app.lumio.ui.kit.hashLineText
import app.lumio.ui.send.SAME_AMOUNT_HINT
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.SummaryRow
import java.math.BigInteger
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The review of a send placed in a pending Algorand send's lease (#3320) shows what the approved frame us-review-algo draws, word for word: the
 * "Replaces Your Pending Send" card, the Lease and Valid Rounds rows, each the same as the pending send's, and the attempts already sent with the
 * lease. A send with a new lease shows none of them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h3000dp-port-xhdpi")
class AlgorandSlotReviewTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val lena = "Lena Park"
    private val review = algorandSlotReview(listOf(SLOT_SEND), mapOf(0 to AlgorandSlot.AttemptLanding.PENDING), ZoneOffset.UTC) { lena.takeIf { _ -> it == LENA } }

    @Test
    fun theCardNamesThePendingSendAndWhichCanConfirm() {
        assertEquals("REPLACES YOUR PENDING SEND · SAME LEASE", review.card.eyebrow)
        assertEquals("Send 250 ALGO to ${isolated(lena)}", review.card.title)
        assertEquals("Attempt 1 · Fee 0.001 ALGO · sent 14:02", review.card.line)
        assertEquals(
            "Both are signed. Only one can confirm, until round 47,812,340. If your send confirms first, this one is refused and costs nothing, and " +
                "250 ALGO reaches ${isolated(lena)}.",
            review.card.sentence,
        )
        assertEquals("K7f2 Qm9x …", review.lease)
        assertEquals("47,811,340 – 47,812,340", review.rounds)
    }

    @Test
    fun theAttemptsListShowsEachAttemptSentWithTheLease() {
        assertEquals("ALREADY SENT WITH THIS LEASE · 1", review.attempts.eyebrow)
        val attempt = review.attempts.attempts.single()
        assertEquals(1, attempt.number)
        assertEquals("Send", attempt.kind)
        assertEquals(listOf("250 ALGO to ${isolated(lena)}", "Fee 0.001 ALGO", "Sent 14:02 · ${hashLineText(TXID)}"), attempt.lines)
        assertEquals("Can confirm until round 47,812,340.", attempt.until)
    }

    /** An attempt the read finds dropped is listed, but not as pending and not as one that can still confirm. */
    @Test
    fun anAttemptTheReadFindsDroppedIsNotMarkedPending() {
        val dropped = algorandSlotReview(listOf(SLOT_SEND), mapOf(0 to AlgorandSlot.AttemptLanding.DROPPED), ZoneOffset.UTC) { null }
        val attempt = dropped.attempts.attempts.single()
        assertFalse(attempt.pending)
        assertNull(attempt.until)
    }

    private fun algorandPlan(): AlgorandSendPlan {
        val params = AlgorandSuggestedParams(genesisId = "testnet-v1.0", genesisHash = ByteArray(32) { 1 }, lastRound = 50_000_000L, feePerByte = 0L, minFee = 1_000L)
        return AlgorandSend.plan(ALGORAND_TESTNET, AlgorandFunds(BigInteger.valueOf(10_000_000_000L), params), 1L, 0, ByteArray(32) { 9 }, ByteArray(32) { 8 }, BigInteger.ONE)
    }

    @Test
    fun aSendWithANewLeaseHasNoLeaseRows() {
        val plan = algorandPlan()
        assertEquals(listOf("Amount", "Network Fee", "Network", "From"), algorandRows(plan, "ALGO", 6, "Algorand Mainnet").map { it.label })
        val rows = algorandRows(plan, "ALGO", 6, "Algorand Mainnet", review)
        assertEquals(listOf("Amount", "Network Fee", "Lease", "Valid Rounds", "Network", "From"), rows.map { it.label })
        assertEquals(listOf("Same as your pending send", "Same as your pending send"), rows.filter { it.label in setOf("Lease", "Valid Rounds") }.map { it.detail })
    }

    private fun show(slot: AlgorandSlotReview?, onLease: () -> Unit = {}) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendReviewPage(
                        heading = sendHeading("47.50 USDC", AnnotatedString(lena)),
                        toTitle = lena,
                        toDetail = "Address book",
                        toAddress = LENA,
                        validLine = "Address is valid on Algorand Mainnet",
                        firstTime = null,
                        rows = listOfNotNull(
                            SummaryRow("Amount", "47.50 USDC"),
                            SummaryRow("Network Fee", "0.01 ALGO"),
                            slot?.let { SummaryRow("Lease", it.lease, detail = "Same as your pending send", onChange = onLease) },
                            slot?.let { SummaryRow("Valid Rounds", it.rounds, detail = "Same as your pending send") },
                            SummaryRow("Network", "Algorand Mainnet"),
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
                        replaces = slot?.card,
                        slotAttempts = slot?.attempts,
                    )
                }
            }
        }
    }

    @Test
    fun theReviewShowsTheCardTheRowsAndTheAttemptsWordForWord() {
        var changes = 0
        show(review) { changes++ }
        for (text in listOf(
            "REPLACES YOUR PENDING SEND · SAME LEASE",
            "Send 250 ALGO to ${isolated(lena)}",
            "Attempt 1 · Fee 0.001 ALGO · sent 14:02",
            review.card.sentence,
            "K7f2 Qm9x …",
            "47,811,340 – 47,812,340",
            "ALREADY SENT WITH THIS LEASE · 1",
            "Attempt 1 · Send",
            "Pending",
        )) {
            compose.onAllNodesWithText(text, substring = true).assertCountEquals(1)
        }
        compose.onAllNodesWithText("Same as your pending send").assertCountEquals(2)
        compose.onAllNodesWithText("Can confirm until round 47,812,340.", substring = true).assertCountEquals(1)
        compose.onNodeWithText("Change").performScrollTo().performClick()
        assertEquals(1, changes)
    }

    @Test
    fun aReviewWithANewLeaseShowsNoneOfIt() {
        show(null)
        for (text in listOf("REPLACES YOUR PENDING SEND", "Same as your pending send", "ALREADY SENT WITH THIS LEASE", "Valid Rounds", "Change")) {
            compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
        }
    }

    internal companion object {
        const val LENA = "IJBEEQSCK3RTYHWJ6GHBQ5MJ2NV3XUCDLW4PGY7KZFAOS6TERV2Q5XH4AM"
        val TXID = "CGP365EA" + "A".repeat(36) + "XPBPXFW5"
        private val LEASE = java.util.Base64.getDecoder().decode("K7f2Qm9x" + "A".repeat(36))

        /** The pending send of the frame: 250 ALGO to Lena Park, sent at 14:02 with a fee of 0.001 ALGO, valid in rounds 47,811,340 to 47,812,340. */
        val SLOT_SEND = SendAttempt(
            index = 0,
            kind = AttemptKind.SEND,
            txid = TXID,
            plannedFee = BigInteger.valueOf(1_000L),
            sentAtMs = LocalDateTime.of(2026, 12, 7, 14, 2).toInstant(ZoneOffset.UTC).toEpochMilli(),
            status = AttemptStatus.PENDING,
            chain = "algorand-mainnet",
            slot = AttemptSlot.Algorand(LEASE.joinToString("") { "%02x".format(it) }, 47_811_340L, 47_812_340L),
            amount = BigInteger.valueOf(250_000_000L),
            asset = TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6),
            recipient = LENA,
            sendId = "send-1",
        )
    }
}
