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
import app.lensly.app.VaultGate
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.VaultAuthRequiredException
import app.lensly.core.vault.VaultException
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.settings.FailureCapChoice
import app.lensly.ui.settings.FailureCapScreen
import app.lensly.ui.settings.FailureCapStep
import app.lensly.ui.settings.FailureLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The wrong password lockout, in the hidden graph, from Settings: the longest wait and the erase count. The owner picks both and
 * continues. The App Password is then checked through the vault's own check, so a running delay refuses the change and a wrong
 * password counts as a failure. Both are saved only when the password is right, and the owner returns to Settings. A wrong password
 * clears the field and shows nothing, as at the gate, and a try made during a Failure Delay shows the remaining wait. The try that erases the vault leaves
 * the hidden area, as after any wipe. The step and the running check are held by [FailureCapWork], so a rotation keeps them and still
 * routes the outcome (#3608).
 */
@Composable
internal fun FailureCapRoute(navController: NavHostController, gate: VaultGate) {
    val work = viewModel { FailureCapWork() }
    // An outcome that leaves is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed. Each
    // exit leaves this screen, so it is routed once. It is routed before the session is read: an erase may close the session, and the screen
    // then leaves as after any erase, not for the gate.
    val exit = work.exit
    LaunchedEffect(exit) {
        when (exit) {
            FailureCapOutcome.Saved -> navController.popBackStack()
            FailureCapOutcome.Erased -> leaveHidden(navController, gate)
            FailureCapOutcome.Unavailable -> navController.openHidden(HiddenRoute.UNAVAILABLE)
            FailureCapOutcome.Rejected, FailureCapOutcome.Delayed, FailureCapOutcome.Cancelled, null -> Unit
        }
    }
    if (exit == null) rememberOpenSession(navController, gate) ?: return
    val step = work.step
    val password = remember { PasswordBuffer() }
    var saved by remember { mutableStateOf<FailureCapChoice?>(null) }
    var selected by remember { mutableStateOf<FailureCapChoice?>(null) }
    var savedErase by remember { mutableStateOf<Int?>(null) }
    var selectedErase by remember { mutableStateOf<Int?>(null) }
    var length by remember { mutableIntStateOf(0) }
    val shown = selected ?: saved
    val shownErase = selectedErase ?: savedErase
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    val awaitingPassword = (step as? FailureCapStep.Password)?.busy == false

    LaunchedEffect(Unit) {
        saved = readFailureCap(gate)
        savedErase = readEraseAfter(gate)
    }
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made.
    LaunchedEffect(awaitingPassword) { if (awaitingPassword) triesLeft = gate.triesBeforeErase() }
    DisposableEffect(Unit) {
        onDispose { password.clear() }
    }

    fun backToChoose() {
        password.clear()
        length = 0
        work.step = FailureCapStep.Choose
    }

    // Back leaves the App Password step only when no check is running, and otherwise returns to the choice.
    BackHandler {
        when (val current = step) {
            FailureCapStep.Choose -> navController.popBackStack()
            is FailureCapStep.Password -> if (!current.busy) backToChoose()
        }
    }

    FailureCapScreen(
        step = step,
        saved = saved,
        selected = selected,
        savedErase = savedErase,
        selectedErase = selectedErase,
        passwordLength = length,
        onSelect = { choice -> selected = choice },
        onSelectErase = { erase -> selectedErase = erase },
        onContinue = {
            val choice = shown
            val erase = shownErase
            if (choice != null && erase != null && saved != null && savedErase != null && (choice != saved || erase != savedErase)) {
                work.step = FailureCapStep.Password(choice, erase, busy = false)
            }
        },
        onKey = { c ->
            val awaiting = (step as? FailureCapStep.Password)?.busy == false
            if (awaiting && password.append(c)) length = password.length
        },
        onBackspace = {
            if ((step as? FailureCapStep.Password)?.busy == false) {
                password.backspace()
                length = password.length
            }
        },
        onSubmit = submit@{
            val current = step as? FailureCapStep.Password ?: return@submit
            if (current.busy || password.isEmpty()) return@submit
            val entered = password.toCharArray()
            password.clear()
            length = 0
            work.save(gate, entered, current)
        },
        onBack = {
            when (val current = step) {
                FailureCapStep.Choose -> navController.popBackStack()
                is FailureCapStep.Password -> if (!current.busy) backToChoose()
            }
        },
        warning = triesLeft?.let(::eraseWarning),
        waitMs = rememberDelayLeft((step as? FailureCapStep.Password)?.delayed == true) { gate.waitRemainingMs() },
    )
}

/**
 * The step of [FailureCapRoute] and its running check. It is a view model of the screen's back stack entry, so a configuration change
 * (rotation) recreates the screen on the same step with the check still running, and the screen routes the outcome when it ends (#3608).
 */
internal class FailureCapWork : ViewModel() {
    var step by mutableStateOf<FailureCapStep>(FailureCapStep.Choose)

    /** An outcome that leaves the screen. The screen routes it. */
    var exit by mutableStateOf<FailureCapOutcome?>(null)
        private set

    /** Saves [password]'s [step] choice. The vault zeroes [password]. A wrong password returns to the step, as at the gate. */
    fun save(gate: VaultGate, password: CharArray, step: FailureCapStep.Password) {
        val asked = step.copy(busy = false, refused = false, cancelled = false, delayed = false)
        this.step = asked.copy(busy = true)
        viewModelScope.launch {
            when (val outcome = saveFailureLimits(gate, password, step.choice.capMs, step.eraseAfter)) {
                FailureCapOutcome.Rejected -> this@FailureCapWork.step = asked.copy(refused = true)
                FailureCapOutcome.Delayed -> this@FailureCapWork.step = asked.copy(delayed = true)
                FailureCapOutcome.Cancelled -> this@FailureCapWork.step = asked.copy(cancelled = true)
                else -> exit = outcome
            }
        }
    }
}

/** What a save of the limits found. */
internal enum class FailureCapOutcome {
    /** The App Password was right, and the limits are saved. */
    Saved,

    /** The App Password was wrong. Nothing was saved. */
    Rejected,

    /** A Failure Delay is running, so the password was not judged and no try was counted. Nothing was saved. */
    Delayed,

    /** The device check was cancelled or failed. Nothing was saved, the vault stays open, and the try stays counted. */
    Cancelled,

    /** The wrong try was the last one allowed, so the vault was erased. */
    Erased,

    /** The vault cannot be read or written. Nothing was saved. */
    Unavailable,
}

/**
 * Checks the App Password and saves the cap and the erase count in one vault call. NonCancellable, so a check that has started runs
 * to its result, and the vault zeroes [password] on every path.
 */
internal suspend fun saveFailureLimits(gate: VaultGate, password: CharArray, capMs: Long?, eraseAfter: Int): FailureCapOutcome =
    withContext(NonCancellable) {
        // Read before the check, as checkAppPassword reads it: a wrong password starts a new delay.
        val delayed = gate.waitRemainingMs() > 0
        try {
            when (gate.saveFailureLimits(password, capMs, eraseAfter)) {
                FailureCapResult.Saved -> FailureCapOutcome.Saved
                FailureCapResult.Rejected -> if (delayed) FailureCapOutcome.Delayed else FailureCapOutcome.Rejected
                FailureCapResult.Erased -> FailureCapOutcome.Erased
            }
        } catch (e: VaultAuthRequiredException) {
            FailureCapOutcome.Cancelled
        } catch (e: VaultException) {
            FailureCapOutcome.Unavailable
        }
    }

/** The cap in force as a choice. A vault that cannot be read shows Default, and nothing is saved from that reading. */
internal suspend fun readFailureCap(gate: VaultGate): FailureCapChoice =
    try {
        FailureCapChoice.of(gate.failureDelayCapMs())
    } catch (e: VaultException) {
        FailureCapChoice.DEFAULT
    }

/** The erase count in force, read as [readFailureCap] reads the cap. A vault that cannot be read shows the default. */
internal suspend fun readEraseAfter(gate: VaultGate): Int =
    try {
        gate.failureEraseAfter()
    } catch (e: VaultException) {
        FailureLimits.DEFAULT_WIPE_AFTER
    }
