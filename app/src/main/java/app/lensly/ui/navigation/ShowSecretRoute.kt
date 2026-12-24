package app.lensly.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.app.WalletStore
import app.lensly.core.vault.RealClock
import app.lensly.ui.flow.ClearReason
import app.lensly.ui.flow.RevealFlow
import app.lensly.ui.flow.RevealStep
import app.lensly.ui.flow.VaultRevealPorts
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.wallet.ShowSecretScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How often the countdown on the Show Secret screen is updated. */
private const val COUNTDOWN_TICK_MS = 1_000L

/** Spoken when the countdown ends and the secret hides, so a screen reader user knows it is gone. */
private const val SECRET_HIDDEN_ANNOUNCEMENT = "Secret hidden"

/**
 * Show Secret, in the hidden graph. The owner enters the App Password again through the gate's unlock, reads a warning,
 * and then sees the secret one page at a time. The secret is cleared when the countdown ends, when the owner leaves, when
 * the app leaves the foreground, and when this screen goes away. Lock still takes the owner to the camera. The flow and its running check or
 * read are held by [ShowSecretWork] in the screen's back stack entry, so a rotation still shows or routes their outcome (#3608).
 */
@Composable
internal fun ShowSecretRoute(navController: NavHostController, gate: VaultGate, walletId: String) {
    val work = viewModel { ShowSecretWork { RevealFlow(VaultRevealPorts(gate, walletId)) { RealClock.elapsedMillis() } } }
    val flow = work.flow
    val step by flow.state.collectAsState()
    // An erase closes the session, so the screen leaves as after any erase, not for the gate: its step is routed below, before any session is
    // read again.
    if ((step as? RevealStep.Cleared)?.reason != ClearReason.ERASED) rememberOpenSession(navController, gate) ?: return
    val password = remember { PasswordBuffer() }
    var length by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalActivity.current
    val view = LocalView.current
    val awaitingPassword = (step as? RevealStep.Password)?.busy == false
    var triesLeft by remember { mutableStateOf<Int?>(null) }

    BackHandler { flow.leave(ClearReason.DONE) }
    DisposableEffect(lifecycleOwner, work) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                password.clear()
                // A rotation stops the activity too. It clears only what the App Password opened, so a running check or read still ends
                // on the recreated screen.
                if (activity?.isChangingConfigurations == true) work.clearShown() else work.flow.leave(ClearReason.LOCKED)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            password.clear()
            // What the App Password opened goes with the screen. Any other step ends when the screen is left, which clears the view model.
            work.clearShown()
        }
    }
    LaunchedEffect(flow) {
        while (true) {
            delay(COUNTDOWN_TICK_MS)
            flow.tick()
        }
    }
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made.
    LaunchedEffect(awaitingPassword) { if (awaitingPassword) triesLeft = gate.triesBeforeErase() }
    // A lock has its own navigation, so LOCKED does nothing here.
    LaunchedEffect(step) {
        when ((step as? RevealStep.Cleared)?.reason) {
            // The screen leaves at the timeout, so the expiry is spoken before the route pops back.
            ClearReason.TIMEOUT -> {
                view.announceForAccessibility(SECRET_HIDDEN_ANNOUNCEMENT)
                navController.popBackStack()
            }
            ClearReason.DONE -> navController.popBackStack()
            ClearReason.VAULT_CLOSED -> navController.openHidden(HiddenRoute.GATE)
            ClearReason.UNAVAILABLE -> navController.openHidden(HiddenRoute.UNAVAILABLE)
            ClearReason.UNREADABLE -> navController.openHidden(HiddenRoute.UNREADABLE_WALLET)
            ClearReason.ERASED -> leaveHidden(navController, gate)
            ClearReason.LOCKED, null -> Unit
        }
    }

    ShowSecretScreen(
        step = step,
        passwordLength = length,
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
        onShow = work::show,
        onMove = { delta -> flow.move(delta) },
        onSelect = { part -> flow.select(part) },
        onDone = { flow.leave(ClearReason.DONE) },
        // The last page's Done. The wallet counts as backed up only when every part of the secret has been shown to its last
        // page in this session, so a passphrase-first pass or the words alone leave the flag as it was.
        onFinish = {
            val backedUp = flow.everyPartShown
            work.finish { if (backedUp) markBackedUp(gate, walletId) }
        },
        warning = triesLeft?.let(::eraseWarning),
        waitMs = rememberDelayLeft((step as? RevealStep.Password)?.delayed == true) { gate.waitRemainingMs() },
    )
}

/**
 * The [RevealFlow] of one visit to Show Secret, and its running check, read and finish. It is a view model of the screen's back stack entry,
 * so a configuration change (rotation) recreates the screen with the same flow, and a check or read that was running still shows or routes its
 * outcome (#3608). The warning and a secret on screen are still cleared by a rotation, and the recreated screen then asks for the App Password
 * again. Leaving the screen clears the view model, which ends the flow, so no secret outlives the visit.
 */
internal class ShowSecretWork(private val newFlow: () -> RevealFlow) : ViewModel() {
    var flow by mutableStateOf(newFlow())
        private set

    // The read that SHOW started, while it runs on the warning.
    private var read: Job? = null

    /** [password] is zeroed by the flow. */
    fun submitPassword(password: CharArray) {
        val current = flow
        viewModelScope.launch { current.submitPassword(password) }
    }

    fun show() {
        val current = flow
        read = viewModelScope.launch { current.show() }
    }

    /** Runs [record], then leaves with [ClearReason.DONE]. A rotation while [record] runs replaces the flow, so the flow on screen then leaves. */
    fun finish(record: suspend () -> Unit) {
        viewModelScope.launch {
            record()
            flow.leave(ClearReason.DONE)
        }
    }

    /**
     * Clears what the App Password opened, the warning or a secret on screen, and starts the visit again from the App Password. A running
     * check, or the read that SHOW started, goes on.
     */
    fun clearShown() {
        val step = flow.state.value
        val opened = step is RevealStep.Revealed || (step == RevealStep.Warning && read?.isActive != true)
        if (!opened) return
        flow.leave(ClearReason.LOCKED)
        flow = newFlow()
    }

    override fun onCleared() {
        flow.leave(ClearReason.LOCKED)
    }
}

/**
 * Records that wallet [walletId]'s seed phrase is backed up. A write that fails leaves the flag as it was, so Home asks again. The vault
 * closing mid-write is such a failure, and the screen leaves all the same.
 */
private suspend fun markBackedUp(gate: VaultGate, walletId: String) {
    val session = gate.openSession() ?: return
    try {
        withContext(Dispatchers.IO) { WalletStore(session).markSeedBackedUp(walletId) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The flag stays off, and Home asks for the backup again.
    }
}
