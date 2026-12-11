package app.lumio.evm

import app.lensly.core.vault.VaultSession
import app.lumio.data.sched.BroadcastDeparture
import app.lumio.send.outcomeUnknown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The check that a new EVM send can replace a send that Lumio itself broadcast and has not seen confirmed (#1894). The review needs the tick [TICK]
 * exactly when [EvmSentNonces] holds a send from the same account on the same chain with the same nonce, and the account's confirmed count is not
 * above that nonce. Lumio records each send it broadcasts, or whose broadcast had an unknown outcome, through [recordingBroadcast]. A record that cannot
 * be read needs the same tick, with [UNREADABLE] as its warning (#3576).
 */
object EvmOwnPending {
    /** The label of the tick box that lets a send that can replace an own pending send go to Lensly. */
    const val TICK = "I understand it can replace my pending send."

    /** The hint under Show to Lensly while the box is not ticked. */
    const val HINT = "Tick the box to show this send."

    /** [HINT] on a revoke's review (#2764). */
    const val REVOKE_HINT = "Tick the box to show this revoke."

    /** The warning of a send with [nonce] that an own pending send also uses. */
    fun warning(nonce: Long): String = "This send uses nonce $nonce, the same as a send you made that is still pending. It can replace that send."

    /** The warning of a revoke with [nonce] that an own pending send also uses (coordinator text, 2026-12-11). */
    fun revokeWarning(nonce: Long): String = "This revoke uses nonce $nonce, the same as a send you made that is still pending. It can replace that send."

    /** The warning of a send when the record of own sends fails authentication or does not parse (decision 2026-12-12, #3576). */
    const val UNREADABLE = "Lumio could not read the record of your earlier sends, so it could not check whether this send replaces one that is still pending."

    /** [UNREADABLE] on a revoke's review, as [revokeWarning] is to [warning]. */
    const val REVOKE_UNREADABLE =
        "Lumio could not read the record of your earlier sends, so it could not check whether this revoke replaces one that is still pending."

    /** The warning a send's review shows above [TICK] for [check] of a send with [nonce]; null when the nonce is clear or not yet checked. */
    fun warningOf(check: OwnPendingCheck?, nonce: Long): String? = when (check) {
        OwnPendingCheck.PENDING -> warning(nonce)
        OwnPendingCheck.UNREADABLE -> UNREADABLE
        OwnPendingCheck.CLEAR, null -> null
    }

    /** [warningOf] on a revoke's review. */
    fun revokeWarningOf(check: OwnPendingCheck?, nonce: Long): String? = when (check) {
        OwnPendingCheck.PENDING -> revokeWarning(nonce)
        OwnPendingCheck.UNREADABLE -> REVOKE_UNREADABLE
        OwnPendingCheck.CLEAR, null -> null
    }

    /**
     * [OwnPendingCheck.PENDING] when [send] uses the nonce of a send that Lumio broadcast from the same account on the same chain and has not seen
     * confirmed, [OwnPendingCheck.UNREADABLE] when the record of those sends cannot be read. It first drops the recorded nonces below the confirmed
     * count of [send], which the network has used up, so only a nonce at or above that count can warn.
     */
    fun replacesOwnPending(session: VaultSession, send: PreparedSend): OwnPendingCheck {
        EvmSentNonces.dropConfirmed(session, send.chain.chainId, send.from, send.confirmedNonce)
        return when (EvmSentNonces.holds(session, send.chain.chainId, send.from, send.nonce)) {
            true -> OwnPendingCheck.PENDING
            false -> OwnPendingCheck.CLEAR
            null -> OwnPendingCheck.UNREADABLE
        }
    }

    /**
     * Runs [broadcast] and calls [record] when the network accepted the send, or when the outcome is unknown, since the send can then be pending. Sends and
     * cancels of every chain store their attempts through it (#3409, #3422). A
     * refusal by the network records nothing. A record that cannot be written does not change the outcome of the broadcast, and a cancelled broadcast is
     * still recorded, unless the scheduler shows it never left: it was cancelled while it waited for a provider ([BroadcastDeparture], #3409).
     */
    suspend fun <T> recordingBroadcast(record: suspend () -> Unit, broadcast: suspend () -> T): T {
        val departure = BroadcastDeparture()
        val sent = try {
            withContext(departure) { broadcast() }
        } catch (e: CancellationException) {
            if (departure.mayHaveLeft) safely(record)
            throw e
        } catch (e: Exception) {
            if (outcomeUnknown(e)) safely(record)
            throw e
        }
        safely(record)
        return sent
    }

    private suspend fun safely(record: suspend () -> Unit) {
        try {
            withContext(NonCancellable) { record() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The vault refused or could not write the record, or locked during the broadcast: the send itself stands.
        }
    }
}

/** What the record of own sends ([EvmSentNonces]) shows about the nonce of a new send (#1894, #3576). */
enum class OwnPendingCheck {
    /** No own send with this nonce is recorded as pending: no warning. */
    CLEAR,

    /** An own send with this nonce is recorded and not seen confirmed: the warning and its tick. */
    PENDING,

    /** The record fails authentication or does not parse, so the nonce cannot be shown clean: the warning and its tick. */
    UNREADABLE,
}
