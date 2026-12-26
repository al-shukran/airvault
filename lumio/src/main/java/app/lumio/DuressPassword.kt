package app.lumio

import app.lensly.app.VaultGate
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.PolicyReason
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultSession
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.flow.checkAppPassword
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.DisplaySettingsStore
import app.lumio.data.config.FinishItem
import app.lumio.data.config.FinishSetupStore
import app.lumio.data.config.PreferRpcStore
import app.lumio.data.config.TransactionSettings
import app.lumio.data.config.TransactionSettingsStore
import app.lumio.ui.firstrun.NewPasswordProblem
import app.lumio.ui.firstrun.newPasswordProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Sets the Duress Password of the open vault, in the order the page reads: the new password and its repeat first, then [current] through the shared
 * unlock path when the step asks for it (Settings does, the first run does not, since the owner has just made the password), and only then the set.
 * The result is [PasswordChange.Changed] once the password opens a Decoy Vault, which holds no paired wallet, so Lumio opens empty under it. A password
 * that opens the real vault is refused as [NewPasswordProblem.SameAsLumio], and a step that fails leaves the vault as it was, except a set whose half-made decoy could not be removed: that set erased the vault,
 * and gives [PasswordChange.Erased]. The checklist tick is
 * written after the set returned Enabled, never before (see [tickDuress]); a tick that cannot be written then answers Unavailable or Locked, and the
 * row reads Not Set. NonCancellable from the session on, so a set that has started runs to its outcome. Setting it again replaces the Duress
 * Password and its decoy. The vault zeroes [current] and [password] once it has read them; the caller zeroes its arrays when this returns.
 */
suspend fun setLumioDuressPassword(gate: VaultGate, current: CharArray?, password: CharArray, repeat: CharArray): PasswordChange {
    newPasswordProblem(password, repeat)?.let { return PasswordChange.NewPassword(it) }
    if (current != null) {
        when (checkAppPassword(gate, current)) {
            PasswordCheck.Accepted -> Unit
            PasswordCheck.Rejected -> return PasswordChange.WrongCurrent
            PasswordCheck.Delayed -> return PasswordChange.Delayed
            PasswordCheck.Cancelled -> return PasswordChange.Cancelled
            PasswordCheck.Unavailable -> return PasswordChange.Unavailable
            PasswordCheck.Erased -> return PasswordChange.Erased
        }
    }
    return withContext(NonCancellable) {
        val session = gate.openSession() ?: return@withContext PasswordChange.Locked
        try {
            when (val result = gate.setDuress(session, password, ::populateDecoy, ::fillDecoyRecords)) {
                DuressResult.Enabled -> tickDuress(session)
                is DuressResult.PolicyRejected -> PasswordChange.NewPassword(
                    if (result.reason == PolicyReason.TOO_SHORT) NewPasswordProblem.TooShort else NewPasswordProblem.TooWeak,
                )
                DuressResult.SameAsAppPassword -> PasswordChange.NewPassword(NewPasswordProblem.SameAsLumio)
                DuressResult.Declined -> PasswordChange.WriteDeclined
                DuressResult.DecoyEmpty, DuressResult.Failed -> PasswordChange.Unavailable
                DuressResult.Erased -> PasswordChange.Erased
            }
        } catch (e: VaultDeviceLockedException) {
            // A decoy that could not be dropped is stated at the next unlock (#3820).
            PasswordChange.Locked
        } catch (e: VaultException) {
            PasswordChange.Unavailable
        } catch (e: IllegalStateException) {
            // The session was closed by a lock while the set ran.
            PasswordChange.Locked
        }
    }
}

/**
 * The vault cannot say whether a Duress Password exists, so the Security row reads the checklist tick, and the tick is written only here, after
 * the set returned Enabled. A lock, a crash or a failed write before it leaves the row at Not Set, at worst hiding a decoy that does exist, and
 * never claiming a decoy that does not. A checklist record that does not parse is replaced, so it cannot block the set for good.
 */
private suspend fun tickDuress(session: VaultSession): PasswordChange =
    withContext(Dispatchers.IO) { runCatching { FinishSetupStore.tick(session, FinishItem.DURESS, replaceUnreadable = true) } }.fold(
        onSuccess = { PasswordChange.Changed },
        // A lock closed the session between the set and the tick, so the owner must unlock and set again. Any other failure is a write error.
        onFailure = { if (it is IllegalStateException) PasswordChange.Locked else PasswordChange.Unavailable },
    )

/**
 * The first wallet folder of a new Decoy Vault. The vault needs a decoy to hold one folder before the Duress Password takes effect, and Lumio's
 * decoy holds no pairing: a folder with no META record is no paired wallet (see [app.lumio.pair.PairedWallets.list]), so Lumio opens empty.
 */
internal fun populateDecoy(session: VaultSession) {
    session.createWallet()
}

/**
 * Writes the records of a new Decoy Vault: its transaction, display and prefer-RPC settings are the defaults, as in a new vault. Until this write,
 * each record holds the random bytes of a spare, so a setup that a kill stops before it reads as damaged after a promotion, never as never saved
 * (#3572, #3586).
 */
internal fun fillDecoyRecords(session: VaultSession) {
    TransactionSettingsStore.write(session, TransactionSettings())
    DisplaySettingsStore.write(session, DisplaySettings())
    PreferRpcStore.write(session, false)
}
