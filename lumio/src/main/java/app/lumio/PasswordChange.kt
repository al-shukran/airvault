package app.lumio

import app.lensly.app.VaultGate
import app.lensly.core.vault.PolicyReason
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.flow.checkAppPassword
import app.lensly.ui.settings.ChangeOutcome
import app.lensly.ui.settings.changeAppPassword
import app.lumio.ui.firstrun.NewPasswordProblem
import app.lumio.ui.firstrun.newPasswordProblem

/** What a Change Password submit found. The page shows the problems on the field they belong to, and leaves the page on the other outcomes. */
sealed interface PasswordChange {
    /** The new password is in place, and the old one no longer opens the vault. */
    data object Changed : PasswordChange

    /** The new password is not acceptable, or its repeat differs. Nothing was checked against the current password. */
    data class NewPassword(val problem: NewPasswordProblem) : PasswordChange

    /** The current password is not the App Password. Nothing changed. */
    data object WrongCurrent : PasswordChange

    /** A Failure Delay is running, so the current password was not judged and no try was counted. Nothing changed. */
    data object Delayed : PasswordChange

    /** The device check of the current password was cancelled or failed. Nothing changed, the vault stays open, and the try stays counted. */
    data object Cancelled : PasswordChange

    /** The device check that writing the new password needs was declined. Nothing changed, the vault stays open, and no try is counted. */
    data object WriteDeclined : PasswordChange

    /** The vault was locked before the change could run. Nothing changed. */
    data object Locked : PasswordChange

    /** The vault cannot be checked or changed. Nothing changed. */
    data object Unavailable : PasswordChange

    /** The change could not be undone, or the current password was the last allowed wrong try, so the vault erased itself. Its wallets are gone. */
    data object Erased : PasswordChange
}

/**
 * Change Password, in the order the page reads: the new password and its repeat first, then the current password through the shared unlock
 * path, so a running Failure Delay applies, and only then the change, which re-wraps the vault key under the new password. A step that fails
 * stops the change, so a wrong current password leaves the old one working, and a refused new one counts no wrong try. The vault zeroes
 * [current] and [password] once it has read them; the caller zeroes its arrays when this returns.
 */
suspend fun changeLumioPassword(gate: VaultGate, current: CharArray, password: CharArray, repeat: CharArray): PasswordChange {
    newPasswordProblem(password, repeat)?.let { return PasswordChange.NewPassword(it) }
    when (checkAppPassword(gate, current)) {
        PasswordCheck.Accepted -> Unit
        PasswordCheck.Rejected -> return PasswordChange.WrongCurrent
        PasswordCheck.Delayed -> return PasswordChange.Delayed
        PasswordCheck.Cancelled -> return PasswordChange.Cancelled
        PasswordCheck.Unavailable -> return PasswordChange.Unavailable
        PasswordCheck.Erased -> return PasswordChange.Erased
    }
    return when (val outcome = changeAppPassword(gate, password)) {
        ChangeOutcome.Changed -> PasswordChange.Changed
        is ChangeOutcome.Refused ->
            PasswordChange.NewPassword(
                if (outcome.reason == PolicyReason.TOO_SHORT) NewPasswordProblem.TooShort else NewPasswordProblem.TooWeak,
            )
        ChangeOutcome.Locked -> PasswordChange.Locked
        ChangeOutcome.WriteDeclined -> PasswordChange.WriteDeclined
        else -> PasswordChange.Unavailable
    }
}
