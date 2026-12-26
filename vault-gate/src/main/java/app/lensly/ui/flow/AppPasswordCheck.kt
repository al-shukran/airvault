package app.lensly.ui.flow

import app.lensly.app.VaultGate
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.VaultAuthRequiredException
import app.lensly.core.vault.VaultException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Checks the App Password through the vault's verify, so the Failure Delay applies. The check opens a session only to prove
 * the password, and that session is closed at once. The open session is left alone. NonCancellable, so a session that was
 * opened is always closed, even if the screen left during the check. A caller that was cancelled meanwhile gets the cancellation
 * instead of the result, so a cancelled step never applies its change. [password] is zeroed by the vault.
 *
 * The Duress Password is a wrong password here: the check never promotes the Decoy Vault, which only an unlock does. A wrong password that is
 * the last try the Failure Limits allow erases the vault, closes the open session and gives [PasswordCheck.Erased]. A device check that the
 * owner cancels, or that fails, gives [PasswordCheck.Cancelled] for every password, except on that last try, which erases as before.
 *
 * During a Failure Delay the vault refuses every password without judging it, and the check gives [PasswordCheck.Delayed] (#4339). The delay is
 * read before the password is checked, since a wrong password starts a new one. The vault's own check always runs, delay or not, and decides
 * alone what is accepted, counted and erased.
 */
suspend fun checkAppPassword(gate: VaultGate, password: CharArray): PasswordCheck =
    withContext(NonCancellable) {
        val delayed = gate.waitRemainingMs() > 0
        try {
            when (val result = gate.vault.verify(password)) {
                is UnlockResult.Unlocked -> {
                    result.session.close()
                    PasswordCheck.Accepted
                }
                UnlockResult.Rejected -> if (delayed) PasswordCheck.Delayed else PasswordCheck.Rejected
                // The last allowed try erased the vault, so the open session goes with it, as on a wipe.
                UnlockResult.Erased -> {
                    gate.lock()
                    PasswordCheck.Erased
                }
            }
        } catch (e: VaultAuthRequiredException) {
            PasswordCheck.Cancelled
        } catch (e: VaultException) {
            PasswordCheck.Unavailable
        }
    }.also { currentCoroutineContext().ensureActive() }

/** How the App Password check of a [ShredPorts] ended: with a [PasswordAccepted], or with the reason there is none. */
sealed interface ShredCheck {
    /** As [PasswordCheck.Rejected]. */
    data object Rejected : ShredCheck

    /** As [PasswordCheck.Delayed]. */
    data object Delayed : ShredCheck

    /** As [PasswordCheck.Erased]: the check itself erased the vault, so no erase of the target follows. */
    data object Erased : ShredCheck

    /** As [PasswordCheck.Cancelled]. */
    data object Cancelled : ShredCheck

    /** As [PasswordCheck.Unavailable]. */
    data object Unavailable : ShredCheck
}

/**
 * The proof that [checkAppPassword] accepted the App Password. [ShredPorts.erase] takes one, so no erase can be called without an accepted
 * check (FS-655 property 3). The constructor is private, and [check] is the only call that makes one.
 */
class PasswordAccepted private constructor() : ShredCheck {
    companion object {
        /** Checks [password] through [checkAppPassword]. Only an accepted password gives a [PasswordAccepted]. */
        suspend fun check(gate: VaultGate, password: CharArray): ShredCheck = when (checkAppPassword(gate, password)) {
            PasswordCheck.Accepted -> PasswordAccepted()
            PasswordCheck.Rejected -> ShredCheck.Rejected
            PasswordCheck.Delayed -> ShredCheck.Delayed
            PasswordCheck.Erased -> ShredCheck.Erased
            PasswordCheck.Cancelled -> ShredCheck.Cancelled
            PasswordCheck.Unavailable -> ShredCheck.Unavailable
        }
    }
}
