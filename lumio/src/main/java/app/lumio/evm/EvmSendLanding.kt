package app.lumio.evm

import app.lumio.data.provider.EvmReceipt
import app.lumio.data.sched.Priority
import app.lumio.send.Landing
import app.lumio.send.evmLanding

/**
 * Where one sent EVM transaction stands, read on each poll of its watch. A transaction with no receipt is dropped once the account's confirmed nonce
 * has passed its nonce. That refuses it only on the second poll in a row that sees it, and the second poll re-reads the receipt right before refusing,
 * since a refusal is final and one lagging read must not refuse a send that landed. The nonce is read before the receipt, so a transaction mined
 * between the two reads is never taken for a dropped one. Each receipt that a poll reads is handed to [onReceipt], which ends the send's pending row in
 * the history.
 */
class EvmSendLanding(
    private val reads: EvmReads,
    private val send: PreparedSend,
    private val onReceipt: suspend (hash: String, receipt: EvmReceipt) -> Unit = { _, _ -> },
) {
    private var noticed = false

    suspend fun landing(hash: String): Landing {
        val nonceUsed = reads.nonce(send.chain, send.from, pending = false, Priority.BACKGROUND) > send.nonce
        val receipt = receiptOf(hash)
        if (receipt != null || !nonceUsed) {
            noticed = false
            return evmLanding(receipt, nonceUsed)
        }
        if (!noticed) {
            noticed = true
            return Landing.PENDING
        }
        return evmLanding(receiptOf(hash), nonceUsed = true)
    }

    private suspend fun receiptOf(hash: String): EvmReceipt? = reads.receipt(send.chain, hash)?.also { onReceipt(hash, it) }
}
