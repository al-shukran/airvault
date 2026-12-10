package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.app.isolated
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.send.algorand.pendingLeaseRow
import java.math.BigInteger
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Algorand Lease sheet (#2797 T3, approved frame us-sheet-algo): New Lease or the lease of a pending send, with that send's lease, valid rounds and
 * last round shown once it is chosen, and the choice applied when the sheet closes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1000dp-port-420dpi")
class AlgorandLeaseSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val pending = PendingLeaseRow(
        sendId = "send-1",
        line = "250 ALGO to Lena Park · sent 14:02",
        lease = "K7f2 Qm9x …",
        rounds = "47,811,340 – 47,812,340",
        note = leaseNote("47,812,340", 31),
    )

    private val applied = mutableListOf<String?>()

    private fun show(chosen: String?) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AlgorandLeaseSheet(visible = true, pending = listOf(pending), chosen = chosen, onApply = { applied += it }, onClose = {})
                }
            }
        }
        compose.waitForIdle()
    }

    private fun close() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun theChosenPendingSendShowsItsLeaseRoundsAndLastRoundWordForWord() {
        show(chosen = "send-1")
        for (text in listOf(
            "A lease lets only one transaction with it confirm, until its last round.",
            "New Lease",
            "Does not replace anything",
            "Lease of Your Pending Send",
            "250 ALGO to Lena Park · sent 14:02",
            "K7f2 Qm9x …",
            "Valid Rounds",
            "47,811,340 – 47,812,340",
            "This send takes your pending send's place: only one of the two can confirm. It can confirm only until round 47,812,340, about 31 min " +
                "from now, like the send it replaces.",
            "Changes apply when you close this sheet.",
        )) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertExists()
        }
        // The title and the fact's label.
        compose.onAllNodesWithText("Lease", useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodesWithText("Same as your pending send", useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun newLeaseShowsNoFactOfAPendingSend() {
        show(chosen = null)
        compose.onNodeWithText("Lease of Your Pending Send", useUnmergedTree = true).assertExists()
        compose.onAllNodesWithText("Same as your pending send", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("Valid Rounds", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("This send takes your pending send's place", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun theChoiceIsAppliedWhenTheSheetCloses() {
        show(chosen = null)
        compose.onNodeWithText("Lease of Your Pending Send").performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String?>(), applied)
        compose.onNodeWithText("Valid Rounds", useUnmergedTree = true).assertExists()
        close()
        assertEquals(listOf<String?>("send-1"), applied)
    }

    @Test
    fun newLeaseIsAppliedAsNoLease() {
        show(chosen = "send-1")
        compose.onNodeWithText("New Lease").performClick()
        close()
        assertEquals(listOf<String?>(null), applied)
    }

    /** The approved frame us-sheet-algo starts the sheet 112 dp below the screen's top, runs it to the bottom, and sets the title 26 dp below its top. */
    @Test
    fun theSheetSpansFromTheFramesTopToTheBottom() {
        show(chosen = "send-1")
        val sheet = compose.onNodeWithTag("clearAirSheet").getUnclippedBoundsInRoot()
        assertEquals(112f, sheet.top.value, 0.5f)
        assertEquals(1000f, sheet.bottom.value, 0.5f)
        val title = compose.onAllNodesWithText("Lease", useUnmergedTree = true)[0].getUnclippedBoundsInRoot()
        assertEquals(sheet.top.value + 26f, title.top.value, 0.5f)
    }

    /** The row of a stored pending send carries the frame's texts: its line, the start of its lease, its rounds, and about how long until its last round. */
    @Test
    fun aStoredSendGivesTheRowTheFrameDraws() {
        val lease = java.util.Base64.getDecoder().decode("K7f2Qm9x" + "A".repeat(36))
        val sent = LocalDateTime.of(2026, 12, 7, 14, 2).toInstant(ZoneOffset.UTC).toEpochMilli()
        val attempt = SendAttempt(
            index = 0,
            kind = AttemptKind.SEND,
            txid = "TX0",
            plannedFee = BigInteger.valueOf(1_000L),
            sentAtMs = sent,
            status = AttemptStatus.PENDING,
            chain = "algorand-mainnet",
            slot = AttemptSlot.Algorand(lease.joinToString("") { "%02x".format(it) }, 47_811_340L, 47_812_340L),
            amount = BigInteger.valueOf(250_000_000L),
            asset = TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6),
            recipient = "IJBEEQSCK3RTYHWJ6GHBQ5MJ2NV3XUCDLW4PGY7KZFAOS6TERV2Q5XH4AM",
            sendId = "send-1",
        )
        // 660 rounds at 2.82 s are 31 minutes.
        val row = pendingLeaseRow(listOf(attempt), "Lena Park", 47_812_340L - 660L, ZoneOffset.UTC)

        assertEquals("send-1", row.sendId)
        assertEquals("250 ALGO to ${isolated("Lena Park")} · sent 14:02", row.line)
        assertEquals("K7f2 Qm9x …", row.lease)
        assertEquals("47,811,340 – 47,812,340", row.rounds)
        assertEquals(
            "This send takes your pending send's place: only one of the two can confirm. It can confirm only until round 47,812,340, about 31 min " +
                "from now, like the send it replaces.",
            row.note,
        )
    }
}
