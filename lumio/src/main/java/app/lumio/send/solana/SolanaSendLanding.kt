package app.lumio.send.solana

import app.lensly.core.wallet.toHex
import app.lumio.data.provider.SolanaSignatureStatus
import app.lumio.data.provider.SolanaStatus
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.send.Landing
import app.lumio.send.solanaLanding

/**
 * Where one sent Solana transaction stands, read on each poll of its watch. Without a status, the transaction is refused only on the second poll in a
 * row that finds it dropped (see [SolanaSend.dropped]), and that poll re-reads the status right before refusing: a refusal is final, so one lagging
 * read must not refuse a send that landed. The drop is read from the chain before the status, so a transaction that lands in between is never taken
 * for a dropped one.
 *
 * A send that names a nonce is dropped only once another transaction took its nonce: a moved nonce with no status is not enough, since the send's own
 * landing moves the nonce too and a status read can miss a send that landed (Decision 2026-12-10). [attempts] are the broadcasts Lumio stored for the
 * account; one that names the same nonce value and reads as confirmed took the nonce, so the send can no longer land. Until one does, the send stays
 * pending. A one-time setup is dropped once the block height passes its window.
 */
class SolanaSendLanding(
    private val scheduler: Scheduler,
    private val plan: SolanaSendPlan,
    private val attempts: suspend () -> List<SendAttempt> = { emptyList() },
) {
    private var noticed = false

    suspend fun landing(signature: String): Landing {
        val dropped = SolanaSend.dropped(scheduler, plan)
        val status = status(signature)
        if (status != null || !dropped) {
            noticed = false
            return solanaLanding(status, dropped)
        }
        if (!noticed) {
            noticed = true
            return Landing.PENDING
        }
        status(signature)?.let { return solanaLanding(it, dropped = true) }
        return solanaLanding(null, dropped = plan.window != null || takenByAnother(signature))
    }

    /** True when a stored broadcast other than [signature] names this send's nonce value and reads as confirmed: it took the nonce. */
    private suspend fun takenByAnother(signature: String): Boolean {
        val nonce = plan.blockhash.toHex()
        return attempts().any { it.txid != signature && (it.slot as? AttemptSlot.Solana)?.nonceValue == nonce && status(it.txid)?.confirmed == true }
    }

    private suspend fun status(signature: String): SolanaStatus? =
        scheduler.run(SolanaSignatureStatus(plan.network, signature), Priority.BACKGROUND)
}
