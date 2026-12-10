package app.lumio.transactions

import app.lumio.evm.PreparedSend
import java.math.BigInteger

/** The approved frames' sample data of Replace Send (redit-eth, rreview-eth; design/approved/2764-2762-pending-send-and-approvals). */
internal object ReplaceFrames {
    const val LENA = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    private const val GWEI = 1_000_000_000L

    /** The replacement the frames show: 4.85 ETH to [to], nonce 41, at 14 gwei with a 2 gwei tip, in the slot of the frames' send. */
    fun replacement(to: String = PendingSendFrames.FRIEND): PreparedSend = PreparedSend(
        chain = PendingSendFrames.ethereum,
        index = 0,
        from = PendingSendFrames.ME,
        to = to,
        valueWei = BigInteger("4850000000000000000"),
        nonce = 41,
        gasLimit = BigInteger.valueOf(21_000L),
        maxFeePerGas = BigInteger.valueOf(14 * GWEI),
        maxPriorityFeePerGas = BigInteger.valueOf(2 * GWEI),
        balanceWei = BigInteger.TEN.pow(19),
        sendId = "frame-send",
    )

    private fun rows(attempts: List<app.lumio.data.tx.SendAttempt>) = PendingSendFrames.view(attempts).attempts

    /** Frame redit-eth: the replacement of the pending ETH send, as it starts. */
    fun reditEth(): ReplaceView {
        val attempts = listOf(PendingSendFrames.send())
        return EvmReplace.viewOf(EvmReplace.baseOf(attempts), replacement(), PendingSendFrames.ethereum, fast = true, review = false, null, null, rows(attempts))
    }

    /** Frame rreview-eth: the review of a replacement that goes to Lena Park, from the Address Book, in place of the frames' recipient. */
    fun rreviewEth(): ReplaceView {
        val attempts = listOf(PendingSendFrames.send())
        return EvmReplace.viewOf(
            EvmReplace.baseOf(attempts), replacement(LENA), PendingSendFrames.ethereum, fast = true, review = true, "Lena Park", "Address book", rows(attempts),
        )
    }
}
