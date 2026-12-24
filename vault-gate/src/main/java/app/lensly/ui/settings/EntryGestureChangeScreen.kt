package app.lensly.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lensly.app.EntryGestureHolder
import app.lensly.app.VaultGate
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.flow.EntryGestureChangeFlow
import app.lensly.ui.flow.EntryGestureChangePorts
import app.lensly.ui.flow.EntryGestureOutcome
import app.lensly.ui.flow.EntryGestureStep
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.navigation.rememberDelayLeft
import app.lensly.ui.wallet.PasswordStep
import kotlinx.coroutines.launch

/** A change of the gesture has two steps: the App Password, then the practice. */
private const val GESTURE_STEP_COUNT = 2

/**
 * The change to [target]: the App Password, then the practice of [target]. Only a practice that works saves it, and the saved gesture
 * then shows in the choice. A wrong password says nothing, as at the gate. [onSaved] runs once the gesture is saved, [onUnavailable]
 * when the vault cannot be checked, and [onErased] when the check erased the vault. The app keeps its own navigation: it decides where
 * [onBack] and the three outcomes go. The flow and its running check or save are held by [EntryGestureWork] in the screen's back stack entry,
 * so a rotation recreates the screen on the same step and still routes the outcome (#3608). With [eraseWarning], the password step shows the tries
 * left before the erase in the app's words, read each time the password is asked, once the next wrong try can erase the vault (#3657).
 */
@Composable
fun EntryGestureChangeScreen(
    gate: VaultGate,
    gestures: EntryGestureHolder,
    target: EntryGesture,
    onSaved: () -> Unit,
    onUnavailable: () -> Unit,
    onErased: () -> Unit,
    onBack: () -> Unit,
    eraseWarning: ((Int) -> String)? = null,
) {
    val work = viewModel { EntryGestureWork(EntryGestureChangeFlow(target, EntryGestureChangePorts(gate, gestures))) }
    val flow = work.flow
    val password = remember { PasswordBuffer() }
    val step by flow.state.collectAsState()
    var length by remember { mutableIntStateOf(0) }
    val awaitingPassword = (step as? EntryGestureStep.Password)?.busy == false
    // Back and the lock icon do not leave while the check or the save runs, or before its outcome is routed: the outcome is read only here,
    // so leaving would drop it, the erase by the last allowed wrong try included. The step is read at the press, not from the last composition (#3627).
    val running = {
        when (val now = flow.state.value) {
            is EntryGestureStep.Password -> now.busy
            is EntryGestureStep.Practice -> now.busy
            is EntryGestureStep.Ended -> true
        }
    }
    val back: () -> Unit = { if (!running()) onBack() }
    BackHandler(onBack = back)
    val vaultLock = LocalVaultLock.current
    val lock: (() -> Unit)? = remember(vaultLock, flow) { vaultLock?.let { leave -> { if (!running()) leave() } } }

    var triesLeft by remember { mutableStateOf<Int?>(null) }
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made.
    LaunchedEffect(awaitingPassword) { if (awaitingPassword && eraseWarning != null) triesLeft = gate.triesBeforeErase() }

    DisposableEffect(flow) {
        onDispose { password.clear() }
    }
    LaunchedEffect(step) {
        when ((step as? EntryGestureStep.Ended)?.outcome) {
            EntryGestureOutcome.SAVED -> onSaved()
            EntryGestureOutcome.UNAVAILABLE -> onUnavailable()
            EntryGestureOutcome.ERASED -> onErased()
            null -> Unit
        }
    }

    CompositionLocalProvider(LocalVaultLock provides lock) {
        when (val current = step) {
            is EntryGestureStep.Password -> PasswordStep(
                busy = current.busy,
                refused = current.refused,
                cancelled = current.cancelled,
                waitMs = rememberDelayLeft(current.delayed) { gate.waitRemainingMs() },
                length = length,
                onKey = { c ->
                    if (awaitingPassword && password.append(c)) length = password.length
                },
                onBackspace = {
                    if (awaitingPassword) {
                        password.backspace()
                        length = password.length
                    }
                },
                onSubmit = submit@{
                    if (!awaitingPassword || password.isEmpty()) return@submit
                    val entered = password.toCharArray()
                    password.clear()
                    length = 0
                    work.submitPassword(entered)
                },
                onBack = back,
                modifier = Modifier,
                title = "Hidden Entry Gesture",
                prompt = "Enter your Application Password to change the gesture.",
                stepCount = GESTURE_STEP_COUNT,
                warning = triesLeft?.let { eraseWarning?.invoke(it) },
            )
            is EntryGestureStep.Practice -> EntryGesturePracticeStep(
                gesture = target,
                onPerformed = work::practiced,
                onBack = back,
            )
            is EntryGestureStep.Ended -> Unit
        }
    }
}

/**
 * Holds the [EntryGestureChangeFlow] of one visit to the change and runs its work on the view model scope, which is cancelled only when the
 * screen is left. A configuration change (rotation) recreates the screen around the same flow, so its outcome is still routed (#3608).
 */
internal class EntryGestureWork(val flow: EntryGestureChangeFlow) : ViewModel() {
    /** [password] is zeroed by the flow. */
    fun submitPassword(password: CharArray) {
        viewModelScope.launch { flow.submitPassword(password) }
    }

    fun practiced() {
        viewModelScope.launch { flow.practiced() }
    }
}
