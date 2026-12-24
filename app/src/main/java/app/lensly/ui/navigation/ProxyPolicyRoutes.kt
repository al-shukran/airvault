package app.lensly.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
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
import androidx.navigation.NavHostController
import app.lensly.app.SettingsStore
import app.lensly.app.VaultGate
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.vault.VaultException
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.flow.checkAppPassword
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.settings.ProxyPolicyScreen
import app.lensly.ui.settings.ProxyPolicyStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The proxy policy, in the hidden graph, from Settings. The owner picks how a whitelisted proxy is handled and continues. The App
 * Password is then checked through the vault's own check, so a running Failure Delay refuses the change and a wrong password counts
 * as a failure. The policy is saved only when the password is right, and the owner returns to Settings. A wrong password clears the
 * field and shows nothing, as at the gate, and a try made during a Failure Delay shows the remaining wait. The step and the running check are held by [ProxyPolicyWork], so a rotation keeps them and
 * still routes the outcome (#3608).
 */
@Composable
internal fun ProxyPolicyRoute(navController: NavHostController, gate: VaultGate) {
    val work = viewModel { ProxyPolicyWork() }
    // An outcome that leaves is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed. Each
    // exit leaves this screen, so it is routed once. It is routed before the session is read: the erase closes the session, and the screen
    // then leaves as after any erase, not for the gate.
    val exit = work.exit
    LaunchedEffect(exit) {
        when (exit) {
            PolicyOutcome.Saved -> navController.popBackStack()
            PolicyOutcome.Unavailable -> navController.openHidden(HiddenRoute.UNAVAILABLE)
            PolicyOutcome.Erased -> leaveHidden(navController, gate)
            PolicyOutcome.Rejected, PolicyOutcome.Delayed, PolicyOutcome.Cancelled, null -> Unit
        }
    }
    if (exit == null) rememberOpenSession(navController, gate) ?: return
    val step = work.step
    val password = remember { PasswordBuffer() }
    var saved by remember { mutableStateOf<ProxyPolicy?>(null) }
    var selected by remember { mutableStateOf<ProxyPolicy?>(null) }
    var length by remember { mutableIntStateOf(0) }
    val shown = selected ?: saved
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    val awaitingPassword = (step as? ProxyPolicyStep.Password)?.busy == false
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made (#3701).
    LaunchedEffect(awaitingPassword) { if (awaitingPassword) triesLeft = gate.triesBeforeErase() }

    LaunchedEffect(Unit) {
        saved = readProxyPolicy(gate)
    }
    DisposableEffect(Unit) {
        onDispose { password.clear() }
    }

    fun backToChoose() {
        password.clear()
        length = 0
        work.step = ProxyPolicyStep.Choose
    }

    // Back leaves the App Password step only when no check is running, and otherwise returns to the choice.
    BackHandler {
        when (val current = step) {
            ProxyPolicyStep.Choose -> navController.popBackStack()
            is ProxyPolicyStep.Password -> if (!current.busy) backToChoose()
        }
    }

    ProxyPolicyScreen(
        step = step,
        saved = saved,
        selected = selected,
        passwordLength = length,
        onSelect = { choice -> selected = choice },
        onContinue = {
            val choice = shown
            if (choice != null && saved != null && choice != saved) {
                work.step = ProxyPolicyStep.Password(choice, busy = false)
            }
        },
        onKey = { c ->
            val awaiting = (step as? ProxyPolicyStep.Password)?.busy == false
            if (awaiting && password.append(c)) length = password.length
        },
        onBackspace = {
            if ((step as? ProxyPolicyStep.Password)?.busy == false) {
                password.backspace()
                length = password.length
            }
        },
        onSubmit = submit@{
            val current = step as? ProxyPolicyStep.Password ?: return@submit
            if (current.busy || password.isEmpty()) return@submit
            val entered = password.toCharArray()
            password.clear()
            length = 0
            work.save(gate, entered, current)
        },
        onBack = {
            when (val current = step) {
                ProxyPolicyStep.Choose -> navController.popBackStack()
                is ProxyPolicyStep.Password -> if (!current.busy) backToChoose()
            }
        },
        warning = triesLeft?.let(::eraseWarning),
        waitMs = rememberDelayLeft((step as? ProxyPolicyStep.Password)?.delayed == true) { gate.waitRemainingMs() },
    )
}

/**
 * The step of [ProxyPolicyRoute] and its running check. It is a view model of the screen's back stack entry, so a configuration change
 * (rotation) recreates the screen on the same step with the check still running, and the screen routes the outcome when it ends (#3608).
 */
internal class ProxyPolicyWork : ViewModel() {
    var step by mutableStateOf<ProxyPolicyStep>(ProxyPolicyStep.Choose)

    /** An outcome that leaves the screen. The screen routes it. */
    var exit by mutableStateOf<PolicyOutcome?>(null)
        private set

    /** Saves [step]'s policy behind [password], which the vault zeroes. A wrong password returns to the step, as at the gate. */
    fun save(gate: VaultGate, password: CharArray, step: ProxyPolicyStep.Password) {
        val asked = step.copy(busy = false, refused = false, cancelled = false, delayed = false)
        this.step = asked.copy(busy = true)
        viewModelScope.launch {
            when (val outcome = savePolicy(gate, password, step.policy)) {
                PolicyOutcome.Rejected -> this@ProxyPolicyWork.step = asked.copy(refused = true)
                PolicyOutcome.Delayed -> this@ProxyPolicyWork.step = asked.copy(delayed = true)
                PolicyOutcome.Cancelled -> this@ProxyPolicyWork.step = asked.copy(cancelled = true)
                else -> exit = outcome
            }
        }
    }
}

/** What a save of the policy found. */
internal enum class PolicyOutcome {
    /** The App Password was right, and the policy is saved. */
    Saved,

    /** The App Password was wrong. Nothing was saved. */
    Rejected,

    /** A Failure Delay is running, so the password was not judged and no try was counted. Nothing was saved. */
    Delayed,

    /** The device check was cancelled or failed. Nothing was saved, the vault stays open, and the try stays counted. */
    Cancelled,

    /** The vault cannot be read or written. Nothing was saved. */
    Unavailable,

    /** The App Password was the last wrong try the Failure Limits allow, so the vault erased itself. Nothing was saved, and the app leaves. */
    Erased,
}

/**
 * Checks the App Password, then saves [policy] in the open vault's settings, as the Bulk Cap is saved. NonCancellable, so a check
 * that has started runs to its result. The vault zeroes [password] on every path.
 */
internal suspend fun savePolicy(gate: VaultGate, password: CharArray, policy: ProxyPolicy): PolicyOutcome =
    withContext(NonCancellable) {
        when (checkAppPassword(gate, password)) {
            PasswordCheck.Rejected -> PolicyOutcome.Rejected
            PasswordCheck.Delayed -> PolicyOutcome.Delayed
            PasswordCheck.Cancelled -> PolicyOutcome.Cancelled
            PasswordCheck.Erased -> PolicyOutcome.Erased
            PasswordCheck.Unavailable -> PolicyOutcome.Unavailable
            PasswordCheck.Accepted -> {
                val session = gate.openSession() ?: return@withContext PolicyOutcome.Unavailable
                try {
                    withContext(Dispatchers.IO) {
                        SettingsStore(session).let { store -> store.save(store.load().copy(proxyPolicy = policy)) }
                    }
                    PolicyOutcome.Saved
                } catch (e: VaultException) {
                    PolicyOutcome.Unavailable
                } catch (e: IllegalStateException) {
                    // The session was closed by a lock while the policy was saved.
                    PolicyOutcome.Unavailable
                }
            }
        }
    }

/** The policy in force, or null when the vault cannot be read. Settings shows it, and the choice starts from it. */
internal suspend fun readProxyPolicy(gate: VaultGate): ProxyPolicy? = withContext(Dispatchers.IO) {
    val session = gate.openSession() ?: return@withContext null
    try {
        SettingsStore(session).load().proxyPolicy
    } catch (e: IllegalStateException) {
        null
    }
}
