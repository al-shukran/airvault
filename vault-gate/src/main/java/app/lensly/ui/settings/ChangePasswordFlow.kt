package app.lensly.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lensly.app.VaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.PasswordForm
import app.lensly.core.vault.PasswordPolicy
import app.lensly.core.vault.PolicyReason
import app.lensly.core.vault.PolicyResult
import app.lensly.core.vault.VaultAuthRequiredException
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultException
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.flow.checkAppPassword
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.PolicyError
import app.lensly.ui.navigation.rememberDelayLeft
import app.lensly.ui.navigation.toPolicyError
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a step of a password change found. Each app shows its own screen for the outcomes it leaves to the caller. */
sealed interface ChangeOutcome {
    /** The current password opened the vault. The session that proved it has been closed again. */
    data object Verified : ChangeOutcome

    /** The current password was wrong. */
    data object Rejected : ChangeOutcome

    /** A Failure Delay is running, so the current password was not judged and no try was counted. */
    data object Delayed : ChangeOutcome

    /** The device check of the current password was cancelled or failed. The vault stays open, and the try stays counted. */
    data object Cancelled : ChangeOutcome

    /** The device check that writing the new password needs was declined. Nothing changed, the vault stays open, and no try is counted. */
    data object WriteDeclined : ChangeOutcome

    /** The new password is in place, and the old one no longer opens the vault. */
    data object Changed : ChangeOutcome

    /** The policy refused the new password. Nothing changed. */
    data class Refused(val reason: PolicyReason) : ChangeOutcome

    /** The Duress Password is the App Password. Nothing changed. */
    data object SameAsApp : ChangeOutcome

    /** The vault was locked before the change could run. Nothing changed. */
    data object Locked : ChangeOutcome

    /** The vault cannot be read or re-wrapped. Nothing changed. */
    data object Unavailable : ChangeOutcome

    /** The change could not be undone, or the current password was the last allowed wrong try, so the vault erased itself. Its wallets are gone. */
    data object Erased : ChangeOutcome
}

/**
 * Change the App Password of the open vault: the vault re-wraps its key under [password], with the key of the open session. NonCancellable,
 * so a change that has started runs to its commit or to its failure. No record is re-encrypted, and an interrupted change leaves one
 * password working. The vault zeroes [password] on every path.
 */
suspend fun changeAppPassword(gate: VaultGate, password: CharArray): ChangeOutcome =
    withContext(NonCancellable) {
        val session = gate.openSession()
        if (session == null) {
            password.fill('\u0000')
            return@withContext ChangeOutcome.Locked
        }
        try {
            when (val result = gate.vault.rekey(session, password)) {
                CreateResult.Created -> ChangeOutcome.Changed
                is CreateResult.PolicyRejected -> ChangeOutcome.Refused(result.reason)
                CreateResult.DeviceUnsupported, CreateResult.BackupAllowed -> ChangeOutcome.Unavailable
            }
        } catch (e: VaultAuthRequiredException) {
            ChangeOutcome.WriteDeclined
        } catch (e: VaultDeviceLockedException) {
            // The phone locked while the new password was written. Nothing changed, so the screen leaves as for a lock (#4350).
            ChangeOutcome.Locked
        } catch (e: VaultException) {
            ChangeOutcome.Unavailable
        } catch (e: IllegalStateException) {
            // The session was closed by a lock while the change ran.
            ChangeOutcome.Locked
        }
    }

/**
 * Change a password of the open vault in three steps: the current password, then the new one twice. The current password goes through the
 * vault's unlock, so the Failure Delay applies, and a wrong one clears the field and shows nothing, as the gate does. The new password must
 * pass [PasswordPolicy]. [change] makes the change once the new password is confirmed: [changeAppPassword] for the App Password, or the app's
 * own change such as the Duress Password. [onLeave] is Back and Done; Back and the lock icon do nothing while the check or the change runs. [onLocked] runs when the vault was locked before the change could run,
 * [onUnavailable] when the vault cannot be checked or changed, and [onErased] when the change or the current-password check erased the vault.
 * The app decides where each of them goes. With [eraseWarning], the current-password step shows the tries left before the erase in the app's
 * words, read each time that password is asked, once the next wrong try can erase the vault (#3701). A change whose device check is declined
 * stays on the last step and says so; typing the new password again tries once more (#4341).
 */
@Composable
fun ChangePasswordFlow(
    gate: VaultGate,
    copy: ChangeCopy,
    change: suspend (CharArray) -> ChangeOutcome,
    onLeave: () -> Unit,
    onLocked: () -> Unit,
    onUnavailable: () -> Unit,
    onErased: () -> Unit,
    eraseWarning: ((Int) -> String)? = null,
) {
    // The step, the running check or change and its outcome live in the screen's back stack entry, so a rotation keeps them (#3596).
    val work = viewModel { ChangePasswordWork() }
    val buffer = remember { PasswordBuffer() }
    var length by remember { mutableIntStateOf(0) }

    // Back and the lock icon do not leave while the check or the change runs: only this flow reads its outcome, so leaving would drop it
    // (#3590, #3595). busy is read at the press, not from the last composition, so a press in the frame the work starts is held too.
    val back: () -> Unit = { if (!work.busy) onLeave() }
    BackHandler(onBack = back)
    val vaultLock = LocalVaultLock.current
    val lock: (() -> Unit)? = remember(vaultLock) { vaultLock?.let { leave -> { if (!work.busy) leave() } } }
    DisposableEffect(Unit) {
        onDispose { buffer.clear() }
    }
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    val awaitingCurrent = work.step == ChangeStep.Current && !work.busy
    // The tries left are read each time the current password is asked, so the warning counts the wrong tries just made.
    LaunchedEffect(awaitingCurrent) { if (awaitingCurrent && eraseWarning != null) triesLeft = gate.triesBeforeErase() }
    // An outcome that leaves is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed.
    val exit = work.exit
    LaunchedEffect(exit) {
        when (exit) {
            null -> return@LaunchedEffect
            ChangeOutcome.Locked -> onLocked()
            ChangeOutcome.Erased -> onErased()
            else -> onUnavailable()
        }
        work.routed()
    }

    fun clearEntry() {
        buffer.clear()
        length = 0
    }

    CompositionLocalProvider(LocalVaultLock provides lock) {
        ChangePasswordScreen(
            state = ChangePasswordState(
                step = work.step,
                length = length,
                error = work.error,
                busy = work.busy,
                changed = work.changed,
                eraseWarning = triesLeft?.let { eraseWarning?.invoke(it) },
                cancelled = work.cancelled,
                waitMs = rememberDelayLeft(work.delayed) { gate.waitRemainingMs() },
                writeDeclined = work.writeDeclined,
            ),
            onKey = { c ->
                if (!work.busy && !work.changed && buffer.append(c)) {
                    length = buffer.length
                    work.error = null
                }
            },
            onBackspace = {
                if (!work.busy && !work.changed) {
                    buffer.backspace()
                    length = buffer.length
                    work.error = null
                }
            },
            onSubmit = submit@{
                if (work.busy || work.changed || buffer.isEmpty()) return@submit
                when (work.step) {
                    ChangeStep.Current -> {
                        val current = buffer.toCharArray()
                        clearEntry()
                        work.verify(gate, current)
                    }
                    ChangeStep.New -> {
                        val entered = buffer.toCharArray()
                        clearEntry()
                        when (val policy = PasswordPolicy.check(entered)) {
                            is PolicyResult.Refused -> {
                                entered.fill('\u0000')
                                work.error = policy.reason.toPolicyError()
                            }
                            PolicyResult.Accepted -> {
                                work.first?.fill('\u0000')
                                work.first = entered
                                work.step = ChangeStep.Confirm
                            }
                        }
                    }
                    ChangeStep.Confirm -> {
                        val second = buffer.toCharArray()
                        val expected = work.first
                        val matches = expected != null && PasswordForm.sameText(expected, second)
                        second.fill('\u0000')
                        clearEntry()
                        work.writeDeclined = false
                        if (expected == null || !matches) {
                            work.error = PolicyError.Mismatch
                        } else {
                            // The vault zeroes the array it is given, so the change gets a copy.
                            work.change(change, expected.copyOf())
                        }
                    }
                }
            },
            onBack = back,
            onDone = onLeave,
            copy = copy,
        )
    }
}

/**
 * The state and the running work of [ChangePasswordFlow]. It is a view model of the screen's back stack entry, so a configuration change
 * (rotation) recreates the screen with the same step, the check or change still running, and its outcome shown or routed when it ends
 * (#3596). The work runs to its end on the view model scope, which is cancelled only when the screen is left.
 */
internal class ChangePasswordWork : ViewModel() {
    var step by mutableStateOf(ChangeStep.Current)
    var error by mutableStateOf<PolicyError?>(null)

    /** The check or the change runs, or an outcome in [exit] waits to be routed. Back and the lock icon wait for it. */
    var busy by mutableStateOf(false)
        private set
    var changed by mutableStateOf(false)
        private set

    /** The device check of the last try of the current password was cancelled or failed. False again once the next try starts. */
    var cancelled by mutableStateOf(false)
        private set

    /** The last try of the current password was made during a Failure Delay. False again once the next try starts. */
    var delayed by mutableStateOf(false)
        private set

    /** The device check of the last change was declined. False again once the Confirm step is sent again. */
    var writeDeclined by mutableStateOf(false)

    /** An outcome that leaves the flow: [ChangeOutcome.Locked], [ChangeOutcome.Erased] or Unavailable. The screen routes it. */
    var exit by mutableStateOf<ChangeOutcome?>(null)
        private set

    /** The screen routed [exit]. */
    fun routed() {
        exit = null
        busy = false
    }

    /** The first new password, held from the New step until the change ends. A declined change keeps it for the next try. Zeroed when the screen is left. */
    var first: CharArray? = null

    /** Checks [current], which [verifyCurrent] zeroes. */
    fun verify(gate: VaultGate, current: CharArray) {
        busy = true
        cancelled = false
        delayed = false
        viewModelScope.launch {
            when (val outcome = verifyCurrent(gate, current)) {
                ChangeOutcome.Verified -> {
                    step = ChangeStep.New
                    busy = false
                }
                // A wrong password is silent, as it is at the gate.
                ChangeOutcome.Rejected -> busy = false
                ChangeOutcome.Delayed -> {
                    delayed = true
                    busy = false
                }
                ChangeOutcome.Cancelled -> {
                    cancelled = true
                    busy = false
                }
                else -> exit = outcome
            }
        }
    }

    /** Makes the change with [next], which [change] zeroes. */
    fun change(change: suspend (CharArray) -> ChangeOutcome, next: CharArray) {
        busy = true
        viewModelScope.launch {
            val outcome = change(next)
            if (outcome != ChangeOutcome.WriteDeclined) clearFirst()
            when (outcome) {
                ChangeOutcome.Changed -> {
                    changed = true
                    busy = false
                }
                is ChangeOutcome.Refused -> {
                    step = ChangeStep.New
                    error = outcome.reason.toPolicyError()
                    busy = false
                }
                ChangeOutcome.SameAsApp -> {
                    step = ChangeStep.New
                    error = PolicyError.SameAsApp
                    busy = false
                }
                ChangeOutcome.WriteDeclined -> {
                    writeDeclined = true
                    busy = false
                }
                else -> exit = outcome
            }
        }
    }

    private fun clearFirst() {
        first?.fill('\u0000')
        first = null
    }

    override fun onCleared() = clearFirst()
}

/**
 * Checks the current password through the gate's unlock path. The session it opens only proves the password, so it is
 * closed at once. NonCancellable, so an opened session is always closed, even if the screen left while it was checked.
 */
private suspend fun verifyCurrent(gate: VaultGate, password: CharArray): ChangeOutcome =
    when (checkAppPassword(gate, password)) {
        PasswordCheck.Accepted -> ChangeOutcome.Verified
        PasswordCheck.Rejected -> ChangeOutcome.Rejected
        PasswordCheck.Delayed -> ChangeOutcome.Delayed
        PasswordCheck.Cancelled -> ChangeOutcome.Cancelled
        PasswordCheck.Unavailable -> ChangeOutcome.Unavailable
        PasswordCheck.Erased -> ChangeOutcome.Erased
    }
