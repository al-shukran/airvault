package app.lumio.evm

import app.lumio.data.provider.EvmReceipt
import app.lumio.data.sched.Priority
import app.lumio.send.Landing
import app.lumio.send.evmLanding
import java.util.concurrent.ConcurrentHashMap

/**
 * Where one sent EVM transaction stands, read on each poll of its watch. A transaction with no receipt is dropped once the account's confirmed nonce
 * has passed its nonce. That refuses it only on the second poll in a row that sees it, and the second poll re-reads the receipt right before refusing,
 * since a refusal is final and one lagging read must not refuse a send that landed. The nonce is read before the receipt, so a transaction mined
 * between the two reads is never taken for a dropped one. Each receipt that a poll reads is handed to [onReceipt], which ends the send's pending row in
 * the history, and a transaction found dropped is handed to [onDropped], which removes that row, as a Bitcoin row goes once the server no longer lists it.
 * Each transaction keeps its own count of polls, so one read can watch every attempt in the nonce (PR #3392 review).
 */
class EvmSendLanding(
    private val reads: EvmReads,
    private val chain: EvmChain,
    private val from: String,
    private val nonce: Long,
    private val onReceipt: suspend (hash: String, receipt: EvmReceipt) -> Unit = { _, _ -> },
    private val onDropped: suspend (hash: String) -> Unit = {},
) {
    /** The watch of [send], sent from its account with its nonce. */
    constructor(
        reads: EvmReads,
        send: PreparedSend,
        onReceipt: suspend (hash: String, receipt: EvmReceipt) -> Unit = { _, _ -> },
        onDropped: suspend (hash: String) -> Unit = {},
    ) : this(reads, send.chain, send.from, send.nonce, onReceipt, onDropped)

    /** The transactions whose last poll saw the nonce used and no receipt. */
    private val noticed = ConcurrentHashMap.newKeySet<String>()

    suspend fun landing(hash: String): Landing {
        val nonceUsed = reads.nonce(chain, from, pending = false, Priority.BACKGROUND) > nonce
        val receipt = receiptOf(hash)
        if (receipt != null || !nonceUsed) {
            noticed.remove(hash)
            return evmLanding(receipt, nonceUsed)
        }
        if (noticed.add(hash)) return Landing.PENDING
        val last = receiptOf(hash)
        if (last == null) onDropped(hash)
        return evmLanding(last, nonceUsed = true)
    }

    private suspend fun receiptOf(hash: String): EvmReceipt? = reads.receipt(chain, hash)?.also { onReceipt(hash, it) }
}
