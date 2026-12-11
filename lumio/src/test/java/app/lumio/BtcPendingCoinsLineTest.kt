package app.lumio

import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.BTC_ASSET
import app.lumio.data.tx.SendAttempt
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

/** The line of a pending send in the Coins section of the Bitcoin fee sheet (#2811), as the approved frame us-sheet-btc writes it. */
class BtcPendingCoinsLineTest {
    private val recipient = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"

    /** 0.73 BTC sent at 14:02 UTC with a fee of 627 sat on 209 vB, the frame's data. */
    private fun attempt(feeSats: Long = 627, vsize: Long = 209) = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = "b".repeat(64),
        plannedFee = BigInteger.valueOf(feeSats),
        sentAtMs = 1_765_288_920_000L,
        status = AttemptStatus.PENDING,
        chain = "bitcoin:mainnet",
        slot = AttemptSlot.Bitcoin(listOf("a".repeat(64) + ":0")),
        amount = BigInteger.valueOf(73_000_000L),
        asset = BTC_ASSET,
        recipient = recipient,
        feeDetail = AttemptFeeDetail.Bitcoin(vsize),
        sendId = "pending-send",
    )

    /** The line as read: its word joiners dropped and its no-break spaces as spaces, which keep "sent 14:02" and "fee 3 sat/vB" whole on screen. */
    private fun String.plain(): String = filterNot { it == '\u2060' }.replace('\u00A0', ' ')

    @Test
    fun theLineNamesTheAmountTheWholeAddressTheTimeAndTheFeeRate() {
        assertEquals(
            "0.73 BTC to bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh · sent 14:02 · fee 3 sat/vB",
            pendingCoinsLine(attempt(), notes = null, zone = ZoneOffset.UTC).text.plain(),
        )
    }

    @Test
    fun aNamedRecipientIsNamedAndARateBetweenWholeNumbersKeepsItsTenthRoundedUp() {
        assertEquals(
            "0.73 BTC to \u2068Lena Park\u2069 · sent 14:02 · fee 3.1 sat/vB",
            pendingCoinsLine(attempt(feeSats = 628), notes = AddressNotes(null, AddressBookEntry("lena", recipient, "Lena Park", null)), zone = ZoneOffset.UTC).text.plain(),
        )
    }
}
